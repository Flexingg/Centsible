# Centsible

Runs your Actual Budget server and the Centsible bridge (what the Android app talks to) together, on versions that are tested together. When a new Centsible release is out, Home Assistant offers it as an update, and Actual moves with it.

Everything lives in the app's data, so **Home Assistant's backups include your budget, the household (members and paired phones) and the Plaid keys**. Keep backups encrypted (Home Assistant's default) since they hold financial data.

## First install

1. **Configuration** tab: set **Public address** to the https address the phones will use, e.g. `https://budget-api.example.com`. If that address is behind Cloudflare Access, also fill in the service token.
2. Start the app and open the **Log** tab. It shows a one-time **setup code**.
3. In the Centsible app, choose **Set up a new bridge**, enter the public address and the setup code, and pick Actual's password (a new Actual server asks you to choose one).

## Reaching it from your phones

The app listens on port **8787**. Point your Cloudflare tunnel's public hostname at it:

- With the **Cloudflared** app in Home Assistant: add the hostname, with the service set to `http://<hostname>:8787`. The hostname is on this app's **Info** tab (it looks like `abcd1234-centsible`).
- With a tunnel managed in the Cloudflare dashboard: set the hostname's service the same way, or to `http://<your Home Assistant's address>:8787`.

Actual's own web app is on port 5006 inside the app. It's off by default; turn it on under **Network** to use it on your network, or give your tunnel a second hostname pointing at `http://<hostname>:5006`.

## Gemini Connected Apps

1. Set up a dedicated household member, MCP bearer token and permissions as in steps 1–3 below. Start with a Viewer and read_only. Use a random token even if you only use OAuth.
2. In Gemini on the web, add a custom connected app. Enter your Centsible HTTPS address followed by `/mcp`. Under **Additional settings**, select **Copy redirect URI**.
3. Paste that exact value into **Gemini OAuth redirect URI** in Home Assistant’s Centsible configuration. The public address must be your HTTPS origin without a path. Save and restart.
4. Retry in Gemini with Client ID and Client secret blank. On your own Centsible domain, verify the member and permissions, enter the MCP bearer token and choose **Allow**. Never paste the token into Gemini. Try asking for a list of budgets.

If you use Cloudflare Access, Google must reach these exact paths without a Cloudflare service token or sign-in page. Keep the rest of the bridge protected, especially /v1. Exempt only these routes from the outer Access policy and caching:

- `/mcp` (still requires Centsible authentication)
- `/.well-known/oauth-protected-resource`, `/.well-known/oauth-protected-resource/mcp`, `/.well-known/oauth-authorization-server`
- `/oauth/register`, `/oauth/authorize`, `/oauth/token`

Check that the metadata URLs return JSON and an unauthenticated GET to /mcp returns 401 with a WWW-Authenticate header. Pasting Gemini's redirect URI automatically permits Google's sibling web/app/sandbox/test callback hosts for that exact connector. OAuth uses S256 PKCE and one-hour access tokens; confidential clients keep a sliding 90-day refresh token, while public clients rotate refresh tokens valid for 90 days after use. Rotate the MCP bearer token and restart to revoke existing credentials. Clearing the redirect URI disables OAuth while retaining CLI access.

## Gemini CLI and other MCP clients

The bridge serves Streamable HTTP at `/mcp` on the existing HTTPS address. Access starts **off**. One token acts as one household member. Anyone holding it can use that member's enabled tools, and results can include financial records sent to your model provider.

1. In Centsible, open **More → Settings → Household**. Create a member named **Gemini** and grant access to the intended budgets. Choose **Viewer** for reports or **Member** for budget edits.
2. In Home Assistant, open **Settings → Apps → Centsible → Configuration**. Set **MCP household member** to the exact display name. Generate a secret locally with `openssl rand -hex 32` and paste it into **MCP bearer token**.
3. Choose **MCP permissions**, save and restart Centsible. Use `read_only` to limit calls to reads. With `write`, Members can also change budgets, transactions and bank links. Viewers stay read-only. **Owner + write** grants every budget and administration, including invites, backup downloads, restores, deletes and server updates.
4. Set `CENTSIBLE_MCP_TOKEN` in the environment that launches Gemini CLI. Merge this entry into `~/.gemini/settings.json`, replacing the example hostname.

```json
{
  "mcpServers": {
    "centsible": {
      "httpUrl": "https://budget-api.example.com/mcp",
      "headers": { "Authorization": "Bearer ${CENTSIBLE_MCP_TOKEN}" },
      "trust": false
    }
  }
}
```

If the hostname uses Cloudflare Access, include `CF-Access-Client-Id` and `CF-Access-Client-Secret` in the same headers using environment variables. Keep client confirmations enabled. Run `gemini mcp list`, then ask Gemini to list budgets and show the current month. To revoke access, switch to `off` or replace the secret and restart. Budget grant changes take effect on the next request.

Tool names match the bridge's OpenAPI operation IDs. For example, call `listBudgets`, then `getBudgetMonth` with `{"params":{"budgetId":"…","month":"2026-01"}}`. Use `query` for filters and `body` for JSON payloads. Amounts are integer cents. Reuse the same transaction ID or `moveMoney` idempotency key when retrying the same request.

The tools cover signed-in bridge operations. Initial setup and device authentication stay with the app. Phone settings, offline queues, biometric prompts and interactive bank sign-in still require the device or provider UI. Imports need base64 data and backup downloads return binary MCP resources, subject to client size and format support.

## Moving from Docker Compose

Your old setup has two folders next to `docker-compose.yml`: `actual-data` and `bridge-data`.

1. On the old server: `docker compose down` (so nothing changes while you copy).
2. Install this app, but don't start it yet. Fill in **Public address** (same as `BRIDGE_PUBLIC_URL` in your `.env`) and the Cloudflare Access fields (the `CF_ACCESS_*` values).
3. Copy both folders into this app's config folder, inside a folder named `import`:
   `/addon_configs/<id>_centsible/import/actual-data` and `.../import/bridge-data`.
   The Studio Code Server, File editor or Samba apps can all reach `/addon_configs`.
4. Start the app. The log says `Imported actual-data` and `Imported bridge-data`; the originals are kept as `*.imported` (delete them once you're happy).
5. Move your tunnel hostnames to this app (above). Phones keep working: they're already paired with this household.

The import only runs while the app has no data of its own, so it can't overwrite a running household.

## Updates

**Settings → Apps → Centsible → Update** (or turn on auto-update). Check **Back up before updating**: the app stops for a moment during backups and updates. The Centsible app's **Settings → Server** shows when an update is available and points here.

## Options

| Option | What it does |
|---|---|
| Public address | The https address phones use. Goes into pairing QR codes. Required. |
| Cloudflare Access client ID / secret | The service token protecting the public address; phones get it when pairing. |
| Setup code | A fixed first-run code instead of a generated one. |
| Actual password | Usually empty: the app asks during setup and the bridge remembers it. |
| Encrypted budget passwords | Only for budgets with Actual's end-to-end encryption, by budget sync id. |
| Log level | How much the bridge logs. |
