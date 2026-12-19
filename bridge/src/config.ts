import { mkdirSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { readSavedActualPassword } from './setup.js';

export type BridgeConfig = {
  mcp?: { mode: 'read_only' | 'write'; member: string; token: string; redirectUri?: string };
  port: number;
  host: string;
  dataDir: string;
  /** Actual's own data folder, mounted read-only (optional): lets history import use the SimpleFIN connection made in Actual. */
  actualDataDir?: string;
  /** Public URL the phone uses (your Cloudflare hostname). Embedded in pairing QR codes. */
  publicUrl: string;
  trustProxy: boolean;
  actual: {
    serverUrl: string;
    password?: string;
    sessionToken?: string;
    /** E2E encryption passwords keyed by budget sync id. */
    budgetPasswords: Record<string, string>;
  };
  /** Optional fixed first-run setup code; otherwise one is generated and logged. */
  setupCode?: string;
  /** Optional Cloudflare Access service token, handed to devices inside the pairing QR. */
  cfAccess?: { clientId: string; clientSecret: string };
  /** Reads re-sync with the Actual server when the last sync is older than this. */
  syncMaxAgeMs: number;
  accessTokenTtlSec: number;
  refreshTokenTtlSec: number;
  logLevel: string;
  /** The optional updater container (Watchtower's HTTP API) that one-tap updates go through. */
  updater?: { url: string; token: string };
  /** Where releases (bridge image tags and the app's APK) are published. */
  releasesRepo?: string;
  /** Plaid's API (tests point this at a stand-in; otherwise the environment chosen in the app decides). */
  plaidApiUrl?: string;
  /** Who installs updates: Docker (Watchtower or by hand) or Home Assistant (the Centsible app there). */
  managedBy?: 'docker' | 'home-assistant';
};

function required(env: NodeJS.ProcessEnv, key: string): string {
  const v = env[key];
  if (!v) throw new Error(`Missing required env var ${key}`);
  return v;
}

function parseBudgetPasswords(raw: string | undefined): Record<string, string> {
  if (!raw) return {};
  // Format: "<syncId>=<password>,<syncId>=<password>"
  return Object.fromEntries(
    raw
      .split(',')
      .map((pair) => pair.split('='))
      .filter((kv): kv is [string, string] => kv.length === 2 && !!kv[0] && !!kv[1]),
  );
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): BridgeConfig {
  const dataDir = resolve(env.BRIDGE_DATA_DIR ?? './data');
  mkdirSync(join(dataDir, 'actual'), { recursive: true });

  // Optional: without either, the owner enters the Actual password in the app during setup.
  const password = env.ACTUAL_PASSWORD || readSavedActualPassword(dataDir);
  const sessionToken = env.ACTUAL_SESSION_TOKEN;

  const cfId = env.CF_ACCESS_CLIENT_ID;
  const cfSecret = env.CF_ACCESS_CLIENT_SECRET;

  const mode = env.BRIDGE_MCP_MODE || 'off';
  let mcp: BridgeConfig['mcp'];
  if (mode !== 'off') {
    const member = required(env, 'BRIDGE_MCP_MEMBER').trim();
    const token = required(env, 'BRIDGE_MCP_TOKEN');
    if ((mode !== 'read_only' && mode !== 'write') || !member || !/^[A-Za-z0-9._~-]{32,256}$/.test(token)) {
      throw new Error('Invalid MCP configuration. Check mode, member and token (32–256 URL-safe characters).');
    }
    const redirectUri = env.BRIDGE_MCP_REDIRECT_URI?.trim() || undefined;
    if (redirectUri) {
      const issuer = required(env, 'BRIDGE_PUBLIC_URL').replace(/\/+$/, '');
      if (!issuer.startsWith('https://') || new URL(issuer).origin !== issuer ||
          !redirectUri.startsWith('https://') || redirectUri.includes('#') ||
          new URL(redirectUri).href !== redirectUri || new URL(redirectUri).username || new URL(redirectUri).password) {
        throw new Error('MCP OAuth requires an HTTPS public origin and an exact HTTPS redirect URI');
      }
    }
    mcp = { mode, member, token, redirectUri };
  }

  return {
    mcp,
    port: Number(env.BRIDGE_PORT ?? 8787),
    host: env.BRIDGE_HOST ?? '0.0.0.0',
    dataDir,
    actualDataDir: env.ACTUAL_DATA_DIR ? resolve(env.ACTUAL_DATA_DIR) : undefined,
    publicUrl: required(env, 'BRIDGE_PUBLIC_URL').replace(/\/+$/, ''),
    trustProxy: env.BRIDGE_TRUST_PROXY === 'true',
    actual: {
      serverUrl: required(env, 'ACTUAL_SERVER_URL').replace(/\/+$/, ''),
      password,
      sessionToken,
      budgetPasswords: parseBudgetPasswords(env.ACTUAL_BUDGET_PASSWORDS),
    },
    setupCode: env.BRIDGE_SETUP_CODE || undefined,
    cfAccess: cfId && cfSecret ? { clientId: cfId, clientSecret: cfSecret } : undefined,
    syncMaxAgeMs: Number(env.BRIDGE_SYNC_MAX_AGE_MS ?? 5000),
    accessTokenTtlSec: Number(env.BRIDGE_ACCESS_TTL_SEC ?? 3600),
    refreshTokenTtlSec: Number(env.BRIDGE_REFRESH_TTL_SEC ?? 90 * 24 * 3600),
    logLevel: env.LOG_LEVEL ?? 'info',
    updater: env.UPDATER_URL && env.UPDATER_TOKEN ? { url: env.UPDATER_URL, token: env.UPDATER_TOKEN } : undefined,
    releasesRepo: env.BRIDGE_RELEASES_REPO || 'Flexingg/Centsible',
    plaidApiUrl: env.PLAID_API_URL || undefined,
    managedBy: env.BRIDGE_MANAGED_BY === 'home-assistant' ? 'home-assistant' : 'docker',
  };
}
