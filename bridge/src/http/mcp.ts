import { registerOAuth } from './mcp-oauth.js';
import { AsyncLocalStorage } from 'node:async_hooks';
import { createHash, timingSafeEqual } from 'node:crypto';
import { Server } from '@modelcontextprotocol/sdk/server/index.js';
import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js';
import { CallToolRequestSchema, ListToolsRequestSchema, type Tool, type CallToolResult } from '@modelcontextprotocol/sdk/types.js';
import type { FastifyInstance, FastifyReply, FastifyRequest, RouteOptions } from 'fastify';
import { z } from 'zod';
import type { HouseholdStore, Member } from '../auth/store.js';
import type { BridgeConfig } from '../config.js';
import { ApiError } from '../errors.js';
import { operations } from './mcp-operations.js';

type Config = NonNullable<BridgeConfig['mcp']>;
type Auth = NonNullable<FastifyRequest['auth']>;

// Only in-process injection can supply this identity. Bind it to the exact
// Fastify route so an ID matching a static path cannot select another handler.
export const internalMcpRequest = new AsyncLocalStorage<{ route: string; auth: Auth }>();

const ownerOnly = new Set([
  'createBudget', 'connectSimpleFin', 'resetSimpleFin', 'setBankSyncSchedule',
  'cancelBackfill', 'configurePlaid', 'resetPlaid', 'removePlaidItem', 'startBackfill',
]);
const refreshQuery = { type: 'object', properties: { refresh: { type: 'boolean' } } };
const argsSchema = z.object({
  params: z.record(z.string(), z.string()).optional(),
  query: z.record(z.string(), z.union([z.string(), z.number(), z.boolean()])).optional(),
  body: z.record(z.string(), z.unknown()).optional(),
  idempotencyKey: z.string().regex(/^[\w.-]{8,128}$/).optional(),
}).strict();

function operation(route: RouteOptions, name: string) {
  const method = route.method as 'GET' | 'POST' | 'PATCH' | 'PUT' | 'DELETE';
  const path = route.url;
  const owner = ownerOnly.has(name) || path.startsWith('/v1/household/') || path.startsWith('/v1/server/');
  // Bank discovery can trigger external requests. Backups contain the entire household.
  const readOnly = method === 'GET' && !['downloadBackupFile', 'listPlaidAccounts', 'listSimpleFinAccounts'].includes(name);
  const keys = [...path.matchAll(/:(\w+)/g)].map(match => match[1]!);
  const properties: Record<string, object> = {};
  const required: string[] = [];
  if (keys.length) {
    properties.params = {
      type: 'object', required: keys, additionalProperties: false,
      properties: Object.fromEntries(keys.map(key => [key, { type: 'string', minLength: 1 }])),
    };
    required.push('params');
  }
  const query = route.schema?.querystring as { required?: string[] } | undefined;
  if (query) {
    properties.query = query;
    if (query.required?.length) required.push('query');
  } else if (['serverStatus', 'listPlaidAccounts', 'listSimpleFinAccounts'].includes(name)) {
    properties.query = refreshQuery;
  }
  if (route.schema?.body) {
    properties.body = route.schema.body;
    required.push('body');
  }
  if (name === 'moveMoney') {
    properties.idempotencyKey = { type: 'string', description: 'Unique per transfer, reuse on retry. 8–128 letters, digits, dots, underscores or dashes.' };
    required.push('idempotencyKey');
  }
  const tool: Tool = {
    name,
    description: `Centsible: ${name.replace(/[A-Z]/g, c => ' ' + c.toLowerCase())}. ${method} ${path}. Amounts in cents, outflows negative. Dates YYYY-MM-DD, months YYYY-MM.`,
    inputSchema: { type: 'object', properties, required, additionalProperties: false },
    annotations: { readOnlyHint: readOnly, destructiveHint: !readOnly },
  };
  return { method, path, keys, owner, readOnly, tool };
}

type Operation = ReturnType<typeof operation>;

function permitted(op: Operation, mode: Config['mode'], member: Member) {
  if (op.owner && member.role !== 'owner') return false;
  return op.readOnly || (mode === 'write' && member.role !== 'viewer');
}

function failure(text: string): CallToolResult {
  return { isError: true, content: [{ type: 'text', text }] };
}

async function execute(app: FastifyInstance, op: Operation, auth: Auth, input: unknown): Promise<CallToolResult> {
  const parsed = argsSchema.safeParse(input);
  if (!parsed.success) return failure('Invalid arguments. Check the tool schema.');
  const args = parsed.data;
  const { required, properties } = op.tool.inputSchema;
  if (required?.some(key => !Object.hasOwn(args, key)) || Object.keys(args).some(key => !Object.hasOwn(properties!, key))) {
    return failure('Missing or unexpected arguments. Check the tool schema.');
  }
  if (Object.keys(args.params ?? {}).length !== op.keys.length) return failure('Invalid path parameters.');
  for (const key of op.keys) {
    const value = args.params?.[key];
    if (!value || value === '.' || value === '..' || /[/\\%?#\x00-\x1f]/.test(value)) return failure('Invalid path parameter.');
  }
  const url = op.path.replace(/:(\w+)/g, (_, key: string) => encodeURIComponent(args.params![key] ?? ''));
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(args.query ?? {})) query.set(key, String(value));
  const context = { route: `${op.method} ${op.path}`, auth };
  // Await inside run: Fastify's injection is lazy and must start within the auth context.
  const result = await internalMcpRequest.run(context, async () => await app.inject({
    method: op.method, url, query: query.toString(),
    headers: args.idempotencyKey ? { 'idempotency-key': args.idempotencyKey } : {},
    payload: args.body,
  }));
  if (result.statusCode >= 400) return failure(result.body);
  if (op.tool.name === 'createPairingCode') {
    // Pairing URIs also contain the household's Cloudflare service credentials.
    const { code, expiresAt } = result.json();
    return { content: [{ type: 'text', text: JSON.stringify({ code, expiresAt }) }] };
  }
  if (op.tool.name === 'downloadBackupFile') {
    return { content: [{ type: 'resource', resource: {
      uri: 'centsible://backup/' + encodeURIComponent(args.params!.file!),
      mimeType: String(result.headers['content-type']), blob: result.rawPayload.toString('base64'),
    } }] };
  }
  return { content: [{ type: 'text', text: result.body || '{"ok":true}' }] };
}

function digest(value: string) {
  return createHash('sha256').update(value).digest();
}

export function registerMcp(app: FastifyInstance, config: Config, store: HouseholdStore, issuer: string) {
  const oauth = config.redirectUri ? registerOAuth(app, store, config, issuer, config.redirectUri) : null;
  const catalog = new Map<string, Operation>();
  app.addHook('onRoute', route => {
    const name = operations.get(`${route.method} ${route.url}`);
    if (name) catalog.set(name, operation(route, name));
  });

  const expected = digest('Bearer ' + config.token);
  const createdAt = new Date().toISOString();
  async function authenticate(req: FastifyRequest, reply: FastifyReply) {
    if (req.headers.origin) throw ApiError.forbidden('Use a server-side MCP client');
    const header = req.headers.authorization ?? '';
    const member = store.findMemberByName(config.member);
    if (!timingSafeEqual(expected, digest(header)) && !oauth?.valid(header, member)) {
      if (oauth) reply.header('WWW-Authenticate', oauth.challenge);
      throw ApiError.unauthorized();
    }
    if (!member || member.disabled) throw ApiError.forbidden('MCP household member unavailable');
    req.auth = { member, device: {
      id: 'mcp:' + member.id, memberId: member.id, name: 'MCP', platform: 'other', createdAt, lastSeenAt: null,
    } };
  }

  app.post('/mcp', { onRequest: authenticate, bodyLimit: 18 * 1024 * 1024 }, async (req, reply) => {
    const auth = req.auth!;
    const server = new Server({ name: 'centsible', version: '1.0.0' }, { capabilities: { tools: {} } });
    server.setRequestHandler(ListToolsRequestSchema, async () => ({
      tools: [...catalog.values()].filter(op => permitted(op, config.mode, auth.member)).map(op => op.tool),
    }));
    server.setRequestHandler(CallToolRequestSchema, async ({ params }) => {
      const op = catalog.get(params.name);
      if (!op || !permitted(op, config.mode, auth.member)) return failure('Tool unavailable for this member or MCP mode.');
      return execute(app, op, auth, params.arguments ?? {});
    });
    const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
    try {
      await server.connect(transport);
      const headers = new Headers();
      for (const key of ['accept', 'content-type', 'mcp-protocol-version']) {
        const value = req.headers[key];
        if (typeof value === 'string') headers.set(key, value);
      }
      const request = new Request('http://localhost/mcp', { method: 'POST', headers });
      const response = await transport.handleRequest(request, { parsedBody: req.body });
      reply.status(response.status);
      response.headers.forEach((value, key) => reply.header(key, value));
      return reply.send(await response.text());
    } finally {
      await server.close();
    }
  });
  for (const method of ['GET', 'DELETE'] as const) {
    app.route({ method, url: '/mcp', onRequest: authenticate, handler: async (_, reply) => reply.header('Allow', 'POST').code(405).send() });
  }
}
