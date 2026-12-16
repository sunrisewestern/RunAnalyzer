# Run Analyzer MCP server

Your own small server that lets AI assistants (Claude, Claude Duet, Meta Muse, Gemini, ChatGPT, Cursor…)
read your Run Analyzer data over the [Model Context Protocol](https://modelcontextprotocol.io).
It runs on **your own free Cloudflare account**: your data goes from the app to your server and
nowhere else.

```
Run Analyzer app ──(upload with every sync)──▶ your Worker + D1 database ◀──(MCP, read-only)── AI assistant
```

## What the assistant can read

| Tool | What it returns |
|---|---|
| `list_runs` | Runs, newest first: date, distance, time, pace, heart rate, cadence, your notes |
| `get_run` | Every stored field of one run (running dynamics, training effect, notes) |
| `weekly_summary` | Weekly totals: runs, km, hours, average pace and heart rate |
| `recovery` | Sleep score and minutes, energy score, resting heart rate per day |
| `training_plan` | Planned workouts from a few days ago to some days ahead |

The tools are read-only. No assistant can change or delete anything.

## 1. Deploy (about 2 minutes, free)

[![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/sunrisewestern/RunAnalyzer/tree/main/mcp-server)

1. Click the button and sign in to Cloudflare (or create a free account).
2. Keep the suggested names. Cloudflare creates the Worker, its D1 database and a KV namespace
   (for assistant sign-ins) in your account.
3. Set the access token: in the Cloudflare dashboard open **Workers & Pages → run-analyzer-mcp →
   Settings → Variables and Secrets → Add**, type **Secret**, name `ACCESS_TOKEN`, and a long random
   value of letters and digits only (at least 16 characters; `openssl rand -hex 32` or a password
   manager's generator). If the deploy page already asked for `ACCESS_TOKEN`, this is done.
   Keep a copy in your password manager: Cloudflare can't show it to you again.
4. Note your address, e.g. `https://run-analyzer-mcp.<your-subdomain>.workers.dev`.

Or from a terminal:

```bash
cd mcp-server && npm install && npx wrangler deploy
```

```bash
npx wrangler secret put ACCESS_TOKEN
```

The free plan allows 100,000 requests a day; one runner uses a few dozen.

## 2. Connect the app

Run Analyzer → **Settings → Data & Integrations → AI Assistant Server (MCP)**: enter the address
and the token, then **Save**. The app uploads right away and then with every automatic sync
(only new or changed runs). Runs you erase in the app are removed from the server too.

## 3. Connect your AI assistant

Use the address ending in `/mcp` (the app shows it with a Copy button). Assistants that let you
add a request header use the token directly; the others sign in (below), and you approve them by
entering the token on your server's own sign-in page.

- **Claude / Claude Duet:** claude.ai → **Settings → Connectors → Add custom connector**. Paste the
  `/mcp` address and add the request header `Authorization` with the value `Bearer <your token>`.
  Duet uses the connectors on your Claude account.
- **Meta Muse:** send Muse a message such as *"Build a custom integration for my MCP server at
  https://…/mcp, test every tool, and save it as a skill."* When it asks for a key, enter
  `Bearer <your token>` for the `Authorization` header in its secure credential prompt (not in the chat).
- **Gemini app** (gemini.google.com and the phone app): on gemini.google.com open **Settings →
  Connected Apps → Custom apps → Add a custom app**, paste the `/mcp` address and click **Next**.
  Your server's sign-in page opens: check that it names the app you are adding, enter your token
  and click **Allow**. Custom apps need a personal Google account in the US and Gemini Apps
  history turned on. Type `@` in a chat to pick the app.
- **Gemini CLI:**
  ```bash
  gemini mcp add -s user --transport http --header "Authorization: Bearer <your token>" run-analyzer https://run-analyzer-mcp.<you>.workers.dev/mcp
  ```
- **Claude Code:**
  ```bash
  claude mcp add --transport http run-analyzer https://run-analyzer-mcp.<you>.workers.dev/mcp --header "Authorization: Bearer <your token>"
  ```
- **Any other assistant** that supports remote MCP servers with OAuth: give it the `/mcp` address
  and approve it on the sign-in page. A sign-in lasts 30 days from the assistant's last use.

## Trying it locally

```bash
cp .dev.vars.example .dev.vars   # then put a token in it
npm install && npx wrangler dev
```

The app accepts `http://10.0.2.2:8787` from the Android emulator for local testing.

## Privacy

- Your data sits in a D1 database in your own Cloudflare account. Delete the Worker and the
  database there to remove it all.
- Anyone with the token can read your data: keep it secret, and replace it (new secret, then
  enter it in the app and your assistants) if it leaks. Replacing it also ends every assistant
  sign-in; those assistants ask you to sign in again.
- The sign-in page only approves assistants: their access is read-only and can't upload or delete.
  Strangers can open it, but without your token they get nowhere, and daily limits stop them from
  using up your free plan.
- An assistant reads the data through its own company's servers, under that company's terms.
