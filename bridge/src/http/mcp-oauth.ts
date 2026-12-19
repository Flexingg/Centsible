import { createHash, createHmac, randomBytes, timingSafeEqual } from 'node:crypto';
import type { FastifyInstance, FastifyReply } from 'fastify';
import type { HouseholdStore, Member } from '../auth/store.js';
import type { BridgeConfig } from '../config.js';

const metadata = '/.well-known/oauth-authorization-server';
const protectedResource = '/.well-known/oauth-protected-resource';
const authorize = '/oauth/authorize';
const token = '/oauth/token';
const register = '/oauth/register';
export const oauthPaths = new Set([metadata, protectedResource, protectedResource + '/mcp', authorize, token, register]);

const random = () => randomBytes(32).toString('base64url');
const hash = (s: string) => createHash('sha256').update(s).digest('base64url');
const equal = (a: string, b: string) => timingSafeEqual(Buffer.from(hash(a)), Buffer.from(hash(b)));
const error = (reply: FastifyReply, error = 'invalid_request') => reply.code(400).send({ error });
const escapeHtml = (s: string) => s.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');

type Fields = Record<string, string>;
function fields(data: unknown): Fields | null {
  if (!data || typeof data !== 'object' || Array.isArray(data)) return null;
  if (Object.values(data).some(v => typeof v !== 'string')) return null;
  return Object.assign(Object.create(null), data);
}

const googleRedirectHosts = [
  'oauth-redirect.googleusercontent.com',
  'oauth-redirect-sandbox.googleusercontent.com',
  'oauth-redirect-test.googleusercontent.com',
];

function allowedRedirects(redirect: string): Set<string> {
  const allowed = new Set([redirect]);
  const url = new URL(redirect);
  const match = /^\/[ra]\/([^/]+)$/.exec(url.pathname);
  if (googleRedirectHosts.includes(url.hostname) && match && !url.search) {
    for (const host of googleRedirectHosts) {
      for (const prefix of ['r', 'a']) {
        allowed.add(`https://${host}/${prefix}/${match[1]}`);
      }
    }
  }
  return allowed;
}

export function registerOAuth(app: FastifyInstance, store: HouseholdStore,
  config: NonNullable<BridgeConfig['mcp']>, issuer: string, redirect: string) {
  const resource = issuer + '/mcp';
  const allowed = allowedRedirects(redirect);
  const member = () => store.findMemberByName(config.member);
  const binding = (m: Member) => hash(JSON.stringify([config.token, resource, redirect, config.mode, m.id, m.role]));
  const db = store.db;
  db.exec(`CREATE TABLE IF NOT EXISTS mcp_grants (
    digest TEXT PRIMARY KEY, kind TEXT NOT NULL, client TEXT NOT NULL,
    binding TEXT NOT NULL, challenge TEXT NOT NULL, expires INTEGER NOT NULL
  )`);
  const insert = db.prepare('INSERT INTO mcp_grants VALUES (?, ?, ?, ?, ?, ?)');
  const prune = db.prepare('DELETE FROM mcp_grants WHERE expires <= ?');
  const lookup = db.prepare('SELECT challenge FROM mcp_grants WHERE digest=? AND kind=? AND client=? AND binding=? AND expires>?');
  const remove = db.prepare('DELETE FROM mcp_grants WHERE digest=?');
  const extend = db.prepare('UPDATE mcp_grants SET expires=? WHERE digest=?');
  function issue(kind: string, client: string, subject: string, seconds: number, challenge = '') {
    const value = random();
    prune.run(Date.now());
    insert.run(hash(value), kind, client, subject, challenge, Date.now() + seconds * 1000);
    return value;
  }

  // Stateless registration for the operator-pinned callback (plus Google's sibling
  // web/app/sandbox/test hosts for the same connector). Registration alone confers no
  // access. Each confidential client receives its own secret.
  const methods = ['client_secret_basic', 'client_secret_post', 'none'];
  function clientSecret(id: string) {
    return createHmac('sha256', config.token).update(JSON.stringify(['client', resource, redirect, id])).digest('base64url');
  }
  function clientMethod(id: string) {
    const [method, nonce, signature] = id.split('.');
    if (!method || !methods.includes(method) || !nonce || !signature || id.split('.').length !== 3) return;
    if (equal(signature, clientSecret('registration:' + method + '.' + nonce))) return method;
  }

  app.get(metadata, async () => ({
    issuer, authorization_endpoint: issuer + authorize, token_endpoint: issuer + token,
    registration_endpoint: issuer + register, token_endpoint_auth_methods_supported: methods,
    grant_types_supported: ['authorization_code', 'refresh_token'], response_types_supported: ['code'],
    code_challenge_methods_supported: ['S256'], scopes_supported: ['mcp'],
  }));
  for (const path of [protectedResource, protectedResource + '/mcp']) {
    app.get(path, async () => ({ resource, authorization_servers: [issuer], scopes_supported: ['mcp'], bearer_methods_supported: ['header'] }));
  }
  app.post(register, { bodyLimit: 16384 }, async (req, reply) => {
    const data = req.body as Record<string, unknown> | null;
    const uris = data?.redirect_uris;
    if (!Array.isArray(uris) || !uris.length || uris.length > 16 ||
        uris.some(u => typeof u !== 'string' || !allowed.has(u))) return error(reply, 'invalid_redirect_uri');
    const method = data?.token_endpoint_auth_method ?? 'client_secret_basic';
    if (typeof method !== 'string' || !methods.includes(method)) return error(reply, 'invalid_client_metadata');
    const prefix = method + '.' + random();
    const id = prefix + '.' + clientSecret('registration:' + prefix);
    return reply.code(201).send({
      client_id: id, redirect_uris: [...new Set(uris as string[])], token_endpoint_auth_method: method,
      grant_types: ['authorization_code', 'refresh_token'], response_types: ['code'],
      ...(method === 'none' ? {} : { client_secret: clientSecret(id), client_secret_expires_at: 0 }),
    });
  });

  // Scope form parsing to OAuth so REST routes keep their original content types.
  app.register(async router => {
    router.addContentTypeParser('application/x-www-form-urlencoded', { parseAs: 'string' }, (_, body, done) => {
      const params = new URLSearchParams(String(body));
      const values = Object.fromEntries(params);
      done(null, Object.keys(values).length === params.size ? values : null);
    });
    router.route({
      method: ['GET', 'POST'], url: authorize, bodyLimit: 8192,
      handler: async (req, reply) => {
        const q = fields(req.query);
        const m = member();
        if (!m || m.disabled) {
          req.log.warn({ reason: !m ? 'member_missing' : 'member_disabled' }, 'mcp oauth authorize rejected');
          return error(reply);
        }
        if (!q || !clientMethod(q.client_id ?? '') || !q.redirect_uri || !allowed.has(q.redirect_uri) ||
            q.response_type !== 'code' || q.code_challenge_method !== 'S256' ||
            !/^[\w-]{43}$/.test(q.code_challenge ?? '') ||
            (q.resource !== undefined && q.resource !== resource)) {
          req.log.warn({ reason: 'invalid_params' }, 'mcp oauth authorize rejected');
          return error(reply);
        }
        if (q.scope && q.scope !== 'mcp') return error(reply, 'invalid_scope');
        const target = new URL(q.redirect_uri);
        if (q.state !== undefined) target.searchParams.set('state', q.state);
        if (req.method === 'GET') {
          const csrf = random();
          reply.header('Referrer-Policy', 'same-origin');
          reply.header('Set-Cookie', '__Host-centsible=' + csrf + '; Secure; HttpOnly; SameSite=Lax; Path=/; Max-Age=300');
          reply.header('Content-Security-Policy', "default-src 'none'; frame-ancestors 'none'; base-uri 'none'");
          return reply.type('text/html; charset=utf-8').send(`<!doctype html><meta name="viewport" content="width=device-width">
            <title>Connect Centsible</title><h1>Connect Centsible to Gemini?</h1>
            <p>Gemini can access financial data as ${escapeHtml(m.displayName)} (${m.role}).
            ${config.mode === 'write' ? 'Changes are enabled up to this role, including administration for owners.' : 'Read-only access.'}</p>
            <p>Callback: ${escapeHtml(q.redirect_uri)}</p>
            <form method="post"><input type="hidden" name="csrf" value="${csrf}">
            <label>Centsible MCP bearer token <input type="password" name="secret" autocomplete="off" required></label>
            <button name="action" value="allow">Allow</button>
            <button name="action" value="deny" formnovalidate>Cancel</button></form>`);
        }
        reply.header('Referrer-Policy', 'no-referrer');
        const form = fields(req.body);
        if (req.headers.origin !== issuer || !form?.csrf ||
            !req.headers.cookie?.split(/;\s*/).includes('__Host-centsible=' + form.csrf)) {
          const reason = req.headers.origin !== issuer ? 'origin_mismatch' : !form?.csrf ? 'csrf_missing' : 'cookie_missing_or_mismatch';
          req.log.warn({ reason, origin: req.headers.origin }, 'mcp oauth authorize rejected');
          return error(reply);
        }
        if (form.action === 'deny') target.searchParams.set('error', 'access_denied');
        else {
          if (form.action !== 'allow' || !equal((form.secret ?? '').trim(), config.token)) {
            req.log.warn({ reason: form.action !== 'allow' ? 'invalid_action' : 'invalid_secret' }, 'mcp oauth authorize rejected');
            return error(reply, 'access_denied');
          }
          target.searchParams.set('code', issue('code', q.client_id!, binding(m), 120, q.code_challenge! + '\n' + q.redirect_uri));
        }
        reply.header('Set-Cookie', '__Host-centsible=; Secure; HttpOnly; SameSite=Lax; Path=/; Max-Age=0');
        return reply.redirect(target.href, 303);
      },
    });

    router.post(token, { bodyLimit: 16384 }, async (req, reply) => {
      const body = fields(req.body);
      if (!body || (body.resource !== undefined && body.resource !== resource)) return error(reply);
      if (body.scope && body.scope !== 'mcp') return error(reply, 'invalid_scope');
      const basic = req.headers.authorization;
      let id = body.client_id ?? '';
      let secret = body.client_secret;
      if (basic) {
        if (!/^Basic /i.test(basic) || secret !== undefined) return error(reply);
        const [user, password] = Buffer.from(basic.slice(6), 'base64').toString().split(':');
        if (!user || (id && user !== id)) return error(reply);
        id = user;
        secret = password;
      }
      const method = clientMethod(id);
      if (!method || (method === 'none' ? basic || secret !== undefined :
          !equal(secret ?? '', clientSecret(id)))) return error(reply, 'invalid_client');
      const code = body.grant_type === 'authorization_code';
      if (!code && body.grant_type !== 'refresh_token') return error(reply, 'unsupported_grant_type');
      const m = member();
      if (!m || m.disabled) return error(reply, 'invalid_grant');
      const subject = binding(m);
      const key = hash((code ? body.code : body.refresh_token) ?? '');
      const result = db.transaction(() => {
        const grant = lookup.get(key, code ? 'code' : 'refresh', id, subject, Date.now()) as { challenge: string } | undefined;
        if (!grant) return;
        if (code) {
          const [expectedChallenge, expectedRedirect] = grant.challenge.split('\n');
          if (body.redirect_uri !== expectedRedirect ||
              !/^[\w.~-]{43,128}$/.test(body.code_verifier ?? '') ||
              hash(body.code_verifier!) !== expectedChallenge) return;
          remove.run(key);
          return {
            access_token: issue('access', '', subject, 3600), token_type: 'Bearer', expires_in: 3600,
            refresh_token: issue('refresh', id, subject, 90 * 86400), scope: 'mcp',
          };
        }
        if (method === 'none') {
          remove.run(key);
          return {
            access_token: issue('access', '', subject, 3600), token_type: 'Bearer', expires_in: 3600,
            refresh_token: issue('refresh', id, subject, 90 * 86400), scope: 'mcp',
          };
        }
        extend.run(Date.now() + 90 * 86400 * 1000, key);
        return {
          access_token: issue('access', '', subject, 3600), token_type: 'Bearer', expires_in: 3600,
          refresh_token: body.refresh_token!, scope: 'mcp',
        };
      })();
      return result ?? error(reply, 'invalid_grant');
    });
  });

  return {
    challenge: 'Bearer resource_metadata="' + issuer + protectedResource + '/mcp", scope="mcp"',
    valid(header: string, m: Member | null) {
      return !!m && /^Bearer [\w-]{43}$/.test(header) &&
        !!lookup.get(hash(header.slice(7)), 'access', '', binding(m), Date.now());
    },
  };
}
