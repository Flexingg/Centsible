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

async function start(mode: 'write' | 'read_only' | 'off', role: Role = 'owner') {
  const store = new HouseholdStore(':memory:');
  const member = store.createMember({ displayName: 'Assistant', role, budgetIds: ['mine'] });
  const mcp = mode === 'off' ? undefined : { mode, member: 'Assistant', token };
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
    if (path.startsWith('/v1/auth/') || path.startsWith('/v1/setup')) continue;
    for (const [method, value] of Object.entries(methods as Record<string, { operationId?: string }>)) {
      if (value.operationId) expected.set(method.toUpperCase() + ' ' + path.replace(/\{(\w+)\}/g, ':$1'), value.operationId);
    }
  }
  expect(operations).toEqual(expected);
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
