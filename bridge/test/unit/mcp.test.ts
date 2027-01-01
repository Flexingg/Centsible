import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { Client } from '@modelcontextprotocol/sdk/client/index.js';
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js';
import { afterEach, expect, it } from 'vitest';
import { parse } from 'yaml';
import { HouseholdStore, type Role } from '../../src/auth/store.js';
import { buildServer, type Deps } from '../../src/http/server.js';
import { operations } from '../../src/http/mcp-operations.js';

const token = 'a'.repeat(64);
const headers = { authorization: 'Bearer ' + token };
const cleanup: (() => Promise<void>)[] = [];
afterEach(async () => {
  while (cleanup.length) await cleanup.pop()!();
});

async function start(mode: 'write' | 'read_only' | 'off', role: Role = 'owner', redirectUri?: string) {
  const store = new HouseholdStore(':memory:');
  const member = store.createMember({ displayName: 'Assistant', role, budgetIds: ['mine'] });
  const mcp = mode === 'off' ? undefined : { mode, member: 'Assistant', token, redirectUri };
  const app = await buildServer({
    config: { mcp, trustProxy: false, publicUrl: 'https://example.org', cfAccess: { clientId: 'client', clientSecret: 'private-value' } }, store,
    ops: { accounts: async () => [{ name: 'Cash' }] },
    reports: { spending: async (_: string, start: string, end: string) => ({ start, end }) },
  } as unknown as Deps, { logger: false });
  cleanup.push(async () => { await app.close(); store.close(); });
  const address = await app.listen({ host: '127.0.0.1', port: 0 });
  const client = new Client({ name: 'test', version: '1' });
  if (mcp) {
    await client.connect(new StreamableHTTPClientTransport(new URL('/mcp', address), { requestInit: { headers } }));
    cleanup.push(() => client.close());
  }
  return { app, client, member, store };
}

it('registers only when enabled and isolates the bearer from REST', async () => {
  const off = await start('off');
  expect(off.app.hasRoute({ method: 'POST', url: '/mcp' })).toBe(false);
  const { app } = await start('read_only');
  expect((await app.inject({ method: 'POST', url: '/mcp' })).statusCode).toBe(401);
  expect((await app.inject({ method: 'POST', url: '/mcp', headers: { ...headers, origin: 'https://example.org' } })).statusCode).toBe(403);
  expect((await app.inject({ url: '/v1/me', headers })).statusCode).toBe(401);
});

it('covers the authenticated OpenAPI contract and persists a change through the real routes', async () => {
  const { client } = await start('write');
  const { paths } = parse(readFileSync('../contract/openapi.yaml', 'utf8'));
  const expected = new Map();
  for (const [path, methods] of Object.entries(paths)) {
    // Shared jar writes always require the explicit phone confirmation.
    if (path === '/v1/budgets/{budgetId}/months/{month}/shared-jar') continue;
    if (path.startsWith('/v1/auth/') || path.startsWith('/v1/setup')) continue;
    for (const [method, value] of Object.entries(methods as Record<string, { operationId?: string }>)) {
      if (value.operationId) expected.set(method.toUpperCase() + ' ' + path.replace(/\{(\w+)\}/g, ':$1'), value.operationId);
    }
  }
  expect(operations).toEqual(expected);
  expect(operations.has("POST /v1/budgets/:budgetId/months/:month/shared-jar")).toBe(false);
  const { tools } = await client.listTools();
  expect(tools.map(tool => tool.name).sort()).toEqual([...expected.values()].sort());
  const body = { order: ['cash'], hidden: [] };
  const result = await client.callTool({ name: 'setHomeLayout', arguments: { body } });
  expect(result.isError).toBeFalsy();
  expect((await client.callTool({ name: 'getHomeLayout' })).content).toEqual([{ type: 'text', text: JSON.stringify(body) }]);
  expect((await client.callTool({ name: 'setHomeLayout', arguments: { body: {} } })).isError).toBe(true);
});

it.each([['read_only', 'owner'], ['write', 'viewer']] as const)('blocks hidden writes in %s for %s', async (mode, role) => {
  const { client } = await start(mode, role);
  const { tools } = await client.listTools();
  expect(tools.every(tool => tool.annotations?.readOnlyHint)).toBe(true);
  expect((await client.callTool({ name: 'setHomeLayout', arguments: { body: { order: [], hidden: [] } } })).isError).toBe(true);
});

it('honors live budget grants, validates paths and forwards query parameters', async () => {
  const { client, store, member } = await start('write', 'member');
  const params = { budgetId: 'mine' };
  const query = { start: '2026-01', end: '2026-02' };
  expect((await client.callTool({ name: 'spendingReport', arguments: { params, query } })).content)
    .toEqual([{ type: 'text', text: JSON.stringify(query) }]);
  expect((await client.callTool({ name: 'createMember', arguments: { body: { role: 'owner', displayName: 'Other' } } })).isError).toBe(true);
  store.setMemberBudgets(member.id, []);
  for (const budgetId of ['mine', '../me', '%2e%2e']) {
    expect((await client.callTool({ name: 'listAccounts', arguments: { params: { budgetId } } })).isError).toBe(true);
  }
});

it('keeps Cloudflare credentials out of invites and rejects disabled members', async () => {
  const { client, member, store, app } = await start('write');
  const invite = await client.callTool({ name: 'createPairingCode', arguments: { params: { memberId: member.id } } });
  expect(invite.isError).toBeFalsy();
  expect(JSON.stringify(invite.content)).toContain('expiresAt');
  expect(JSON.stringify(invite.content)).not.toContain('private-value');
  store.db.prepare('UPDATE members SET disabled = 1 WHERE id = ?').run(member.id);
  expect((await app.inject({ method: 'POST', url: '/mcp', headers })).statusCode).toBe(403);
});

it('links Gemini with consent, single-use PKCE codes and MCP-only tokens', async () => {
  const redirect_uri = 'https://oauth-redirect.googleusercontent.com/r/example';
  const sibling_uri = 'https://oauth-redirect.googleusercontent.com/a/example';
  const gemini_uris = [
    'https://oauth-redirect-sandbox.googleusercontent.com/r/example',
    'https://oauth-redirect-test.googleusercontent.com/r/example',
    redirect_uri,
    'https://oauth-redirect-sandbox.googleusercontent.com/a/example',
    'https://oauth-redirect-test.googleusercontent.com/a/example',
    sibling_uri,
  ];
  const { app, member, store } = await start('read_only', 'viewer', redirect_uri);
  const probe = await app.inject({ method: 'POST', url: '/mcp' });
  expect(probe.headers['www-authenticate']).toContain('https://example.org/.well-known/oauth-protected-resource/mcp');
  expect((await app.inject('/.well-known/oauth-protected-resource/mcp')).json().resource).toBe('https://example.org/mcp');
  expect((await app.inject('/.well-known/oauth-authorization-server')).json().registration_endpoint).toBe('https://example.org/oauth/register');
  const register = (uris: string[], method = 'client_secret_post') => app.inject({ method: 'POST', url: '/oauth/register', payload: {
    redirect_uris: uris, token_endpoint_auth_method: method,
  } });
  expect((await register([...gemini_uris, redirect_uri + 'x'])).statusCode).toBe(400);
  const regRes = await register(gemini_uris);
  expect(regRes.statusCode).toBe(201);
  const regBody = regRes.json();
  expect(regBody.redirect_uris).toEqual(gemini_uris);
  const { client_id, client_secret } = regBody;
  const code_verifier = 'x'.repeat(64);
  const form = { 'content-type': 'application/x-www-form-urlencoded' };
  const authorizeCode = async (cid: string, uri: string) => {
    const query = new URLSearchParams({
      client_id: cid, redirect_uri: uri, response_type: 'code', state: 'a&b', code_challenge_method: 'S256',
      code_challenge: createHash('sha256').update(code_verifier).digest('base64url'),
    });
    const url = '/oauth/authorize?' + query;
    const page = await app.inject(url);
    expect(page.headers['referrer-policy']).toBe('same-origin');
    const csrf = page.body.match(/name="csrf" value="([^"]+)"/)![1]!;
    const allow = (secret: string) => app.inject({
      method: 'POST', url, headers: { ...form, cookie: '__Host-centsible=' + csrf, origin: 'https://example.org' },
      payload: new URLSearchParams({ action: 'allow', secret, csrf }).toString(),
    });
    return { allow };
  };
  const { allow } = await authorizeCode(client_id, sibling_uri);
  expect((await allow('wrong')).statusCode).toBe(400);
  const allowedRes = await allow(`  ${token}\n`);
  expect(allowedRes.headers['referrer-policy']).toBe('no-referrer');
  const callback = new URL(String(allowedRes.headers.location));
  expect(callback.searchParams.get('state')).toBe('a&b');
  const exchange = (params: Record<string, string>) => app.inject({
    method: 'POST', url: '/oauth/token', headers: form,
    payload: new URLSearchParams({ client_id, client_secret, ...params }).toString(),
  });
  const grant = { grant_type: 'authorization_code', code: callback.searchParams.get('code')!, code_verifier, redirect_uri: sibling_uri };
  expect((await exchange({ ...grant, redirect_uri })).statusCode).toBe(400);
  expect((await exchange({ ...grant, code_verifier: 'y'.repeat(64) })).statusCode).toBe(400);
  const { access_token, refresh_token } = (await exchange(grant)).json();
  expect((await exchange(grant)).statusCode).toBe(400);
  const get = (url: string, value: string) => app.inject({ method: 'GET', url, headers: { authorization: 'Bearer ' + value } });
  expect((await get('/mcp', access_token)).statusCode).toBe(405);
  expect((await get('/v1/me', access_token)).statusCode).toBe(401);
  expect((await get('/mcp', refresh_token)).statusCode).toBe(401);
  // Confidential clients keep the same refresh token (Google Connected Apps Persistent Linking).
  const refresh = { grant_type: 'refresh_token', refresh_token };
  const ref1 = await exchange(refresh);
  expect(ref1.statusCode).toBe(200);
  expect(ref1.json().refresh_token).toBe(refresh_token);
  const ref2 = await exchange(refresh);
  expect(ref2.statusCode).toBe(200);
  expect(ref2.json().refresh_token).toBe(refresh_token);
  // Public clients still rotate refresh tokens.
  const pubClient = (await register([redirect_uri], 'none')).json();
  const pubAuth = await authorizeCode(pubClient.client_id, redirect_uri);
  const pubCode = new URL(String((await pubAuth.allow(token)).headers.location)).searchParams.get('code')!;
  const pubExchange = (params: Record<string, string>) => app.inject({
    method: 'POST', url: '/oauth/token', headers: form,
    payload: new URLSearchParams({ client_id: pubClient.client_id, ...params }).toString(),
  });
  const pubTokens = (await pubExchange({ grant_type: 'authorization_code', code: pubCode, code_verifier, redirect_uri })).json();
  const pubRef1 = await pubExchange({ grant_type: 'refresh_token', refresh_token: pubTokens.refresh_token });
  expect(pubRef1.statusCode).toBe(200);
  expect(pubRef1.json().refresh_token).not.toBe(pubTokens.refresh_token);
  expect((await pubExchange({ grant_type: 'refresh_token', refresh_token: pubTokens.refresh_token })).statusCode).toBe(400);
  store.db.prepare('UPDATE members SET disabled = 1 WHERE id = ?').run(member.id);
  expect((await get('/mcp', access_token)).statusCode).toBe(403);
});
