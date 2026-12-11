/**
 * Run Analyzer MCP server: a Cloudflare Worker each user deploys to their own free account.
 *
 *   POST /api/sync   the app uploads run summaries, recovery days and the training plan
 *   GET  /api/status row counts (the app uses them to notice a fresh server)
 *   POST /mcp        Model Context Protocol (Streamable HTTP, JSON responses, stateless)
 *
 * Every route needs `Authorization: Bearer <ACCESS_TOKEN>`. Tools are read-only.
 */

export interface Env {
  DB: D1Database;
  ACCESS_TOKEN: string;
}

const SERVER_INFO = { name: "run-analyzer", version: "0.1.0" };
/** Newest first; an unknown version from the client gets the newest. */
const PROTOCOL_VERSIONS = ["2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"];

/** D1 allows at most 100 bound parameters per statement. */
const MAX_PARAMS = 100;

// ---- schema (created on first use, so deploying needs no migration step) ---- //

let schemaReady = false;

async function ensureSchema(db: D1Database): Promise<void> {
  if (schemaReady) return;
  await db.batch([
    db.prepare("CREATE TABLE IF NOT EXISTS runs (id TEXT PRIMARY KEY, start_ms INTEGER NOT NULL, local_date TEXT NOT NULL, data TEXT NOT NULL)"),
    db.prepare("CREATE INDEX IF NOT EXISTS runs_date ON runs(local_date)"),
    db.prepare("CREATE TABLE IF NOT EXISTS recovery (date TEXT PRIMARY KEY, data TEXT NOT NULL)"),
    db.prepare("CREATE TABLE IF NOT EXISTS plan (date TEXT NOT NULL, idx INTEGER NOT NULL, data TEXT NOT NULL, PRIMARY KEY (date, idx))"),
    // One random id per database: the app sends everything again when it changes (new or wiped database).
    db.prepare("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)"),
    db.prepare("INSERT OR IGNORE INTO meta (key, value) VALUES ('instance', ?)").bind(crypto.randomUUID()),
  ]);
  schemaReady = true;
}

/** Tables dropped while this instance was running: create them again on the next request. */
function noteSchemaError(error: unknown): void {
  if (String((error as Error)?.message).includes("no such table")) schemaReady = false;
}

// ---- auth ---- //

async function authorized(request: Request, env: Env): Promise<boolean> {
  const expected = (env.ACCESS_TOKEN ?? "").trim();
  if (expected.length < 16) return false; // refuse to run with no or a weak token
  const header = request.headers.get("Authorization") ?? "";
  const given = /^bearer\s+/i.test(header) ? header.replace(/^bearer\s+/i, "").trim() : "";
  // Compare digests so the comparison takes the same time whatever the input.
  const enc = new TextEncoder();
  const [a, b] = await Promise.all([
    crypto.subtle.digest("SHA-256", enc.encode(given)),
    crypto.subtle.digest("SHA-256", enc.encode(expected)),
  ]);
  const x = new Uint8Array(a), y = new Uint8Array(b);
  let diff = 0;
  for (let i = 0; i < x.length; i++) diff |= x[i] ^ y[i];
  return diff === 0;
}

// ---- upload from the app ---- //

interface RunRow { id: string; startEpochMs: number; localDate: string; [key: string]: unknown }
interface SyncBody {
  runs?: RunRow[];
  recovery?: { date: string; [key: string]: unknown }[];
  plan?: { from: string; to: string; workouts: { date: string; [key: string]: unknown }[] };
  /** Every run id the app still has; runs missing from it are deleted. */
  allRunIds?: string[];
}

/**
 * Limits per upload, so one request stays below D1's 50 queries per invocation on the free plan.
 * Worst case: schema 6 + runs 8 + recovery 4 + recovery prune 1 + plan 11 + run ids 1 + deletes 10 = 41.
 */
const MAX_RUNS = 200;
const MAX_RECOVERY = 200;
const MAX_PLAN = 300;
const MAX_DELETE_STATEMENTS = 10;

class BadRequest extends Error {}

const isDate = (value: unknown): value is string => typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value);

/** Multi-row INSERT OR REPLACE statements, as many rows per statement as the parameter limit allows. */
function insertMany(db: D1Database, table: string, columns: string[], rows: unknown[][]): D1PreparedStatement[] {
  const perStatement = Math.floor(MAX_PARAMS / columns.length);
  const placeholders = `(${columns.map(() => "?").join(", ")})`;
  const statements: D1PreparedStatement[] = [];
  for (let i = 0; i < rows.length; i += perStatement) {
    const chunk = rows.slice(i, i + perStatement);
    statements.push(
      db.prepare(`INSERT OR REPLACE INTO ${table} (${columns.join(", ")}) VALUES ${chunk.map(() => placeholders).join(", ")}`)
        .bind(...chunk.flat()),
    );
  }
  return statements;
}

async function handleSync(body: SyncBody, db: D1Database) {
  if (typeof body !== "object" || body === null) throw new BadRequest("Body must be a JSON object");
  if ((body.runs != null && !Array.isArray(body.runs)) || (body.recovery != null && !Array.isArray(body.recovery))) {
    throw new BadRequest("runs and recovery must be arrays");
  }
  const runs = (body.runs ?? []).filter((run) => typeof run?.id === "string" && typeof run.startEpochMs === "number" && isDate(run.localDate));
  const recovery = (body.recovery ?? []).filter((day) => isDate(day?.date));
  if (runs.length > MAX_RUNS || recovery.length > MAX_RECOVERY) throw new BadRequest(`At most ${MAX_RUNS} runs and ${MAX_RECOVERY} days per upload`);

  // Runs and recovery days: one transaction.
  const upserts = [
    ...insertMany(db, "runs", ["id", "start_ms", "local_date", "data"], runs.map((run) => [run.id, run.startEpochMs, run.localDate, JSON.stringify(run)])),
    ...insertMany(db, "recovery", ["date", "data"], recovery.map((day) => [day.date, JSON.stringify(day)])),
    // Keep a little over a year of recovery, as the app sends.
    db.prepare("DELETE FROM recovery WHERE date < ?").bind(isoDate(Date.now() - 400 * 86_400_000)),
  ];
  await db.batch(upserts);

  // The plan window is replaced in one transaction, so a reader never sees it half written.
  let planned = 0;
  if (body.plan) {
    const { from, to, workouts } = body.plan;
    if (!isDate(from) || !isDate(to) || !Array.isArray(workouts) || workouts.length > MAX_PLAN) throw new BadRequest("Invalid plan");
    const rows = workouts.filter((workout) => isDate(workout?.date)).map((workout, idx) => [workout.date, idx, JSON.stringify(workout)]);
    await db.batch([
      db.prepare("DELETE FROM plan WHERE (date >= ? AND date <= ?) OR date < ?").bind(from, to, isoDate(Date.now() - 60 * 86_400_000)),
      ...insertMany(db, "plan", ["date", "idx", "data"], rows),
    ]);
    planned = rows.length;
  }

  // Runs the app no longer has. A long list is finished by the next uploads.
  let deleted = 0;
  if (Array.isArray(body.allRunIds)) {
    const keep = new Set(body.allRunIds);
    const { results } = await db.prepare("SELECT id FROM runs").all<{ id: string }>();
    const gone = results.map((row) => row.id).filter((id) => !keep.has(id)).slice(0, MAX_DELETE_STATEMENTS * MAX_PARAMS);
    const deletes: D1PreparedStatement[] = [];
    for (let i = 0; i < gone.length; i += MAX_PARAMS) {
      const chunk = gone.slice(i, i + MAX_PARAMS);
      deletes.push(db.prepare(`DELETE FROM runs WHERE id IN (${chunk.map(() => "?").join(", ")})`).bind(...chunk));
    }
    if (deletes.length > 0) await db.batch(deletes);
    deleted = gone.length;
  }
  return { stored: runs.length, recovery: recovery.length, planned, deleted };
}

async function status(db: D1Database) {
  const row = await db.prepare(
    "SELECT (SELECT COUNT(*) FROM runs) AS runs, (SELECT COUNT(*) FROM recovery) AS recovery, " +
      "(SELECT COUNT(*) FROM plan) AS plan, (SELECT value FROM meta WHERE key = 'instance') AS instance",
  ).first<{ runs: number; recovery: number; plan: number; instance: string | null }>();
  if (row && !row.instance) {
    // The meta row was deleted: a new id, so the app sends everything again once.
    const instance = crypto.randomUUID();
    await db.prepare("INSERT OR REPLACE INTO meta (key, value) VALUES ('instance', ?)").bind(instance).run();
    return { ...row, instance };
  }
  return row ?? { runs: 0, recovery: 0, plan: 0, instance: "" };
}

// ---- MCP tools ---- //

const TOOLS = [
  {
    name: "list_runs",
    description: "List the athlete's runs, newest first: date, distance, duration, pace, heart rate, notes.",
    inputSchema: {
      type: "object",
      properties: {
        days: { type: "integer", description: "How many days back to look (default 30, max 730)." },
        limit: { type: "integer", description: "Most runs to return (default 50, max 200)." },
      },
    },
  },
  {
    name: "get_run",
    description: "Every stored field of one run, including running dynamics and the athlete's own notes.",
    inputSchema: { type: "object", properties: { id: { type: "string", description: "Run id from list_runs." } }, required: ["id"] },
  },
  {
    name: "weekly_summary",
    description: "Weekly running totals (Monday to Sunday): runs, km, time, average pace and heart rate.",
    inputSchema: { type: "object", properties: { weeks: { type: "integer", description: "Weeks back (default 8, max 104)." } } },
  },
  {
    name: "recovery",
    description: "Daily recovery markers: sleep score and minutes, energy score, resting heart rate.",
    inputSchema: { type: "object", properties: { days: { type: "integer", description: "Days back (default 14, max 365)." } } },
  },
  {
    name: "training_plan",
    description: "Planned workouts from the athlete's training plan, from a few days ago to some days ahead.",
    inputSchema: { type: "object", properties: { days_ahead: { type: "integer", description: "Days ahead (default 14, max 120)." } } },
  },
];

/** A whole number from 1 to [max]; anything else (missing, null, text) gives [fallback]. */
const clamp = (value: unknown, fallback: number, max: number) =>
  Math.min(Math.max(typeof value === "number" && Number.isFinite(value) ? Math.floor(value) : fallback, 1), max);

const isoDate = (ms: number) => new Date(ms).toISOString().slice(0, 10);

/** Whole seconds per km as 5'07. */
const pace = (secPerKm: number) => `${Math.floor(secPerKm / 60)}'${String(secPerKm % 60).padStart(2, "0")}`;

async function callTool(name: string, args: Record<string, unknown>, db: D1Database): Promise<unknown> {
  const now = Date.now();
  switch (name) {
    case "list_runs": {
      const since = now - clamp(args.days, 30, 730) * 86_400_000;
      const { results } = await db.prepare("SELECT data FROM runs WHERE start_ms >= ? ORDER BY start_ms DESC LIMIT ?")
        .bind(since, clamp(args.limit, 50, 200)).all<{ data: string }>();
      return results.map((row) => JSON.parse(row.data));
    }
    case "get_run": {
      const row = await db.prepare("SELECT data FROM runs WHERE id = ?").bind(String(args.id ?? "")).first<{ data: string }>();
      return row ? JSON.parse(row.data) : { error: "No run with that id." };
    }
    case "weekly_summary": {
      const weeks = clamp(args.weeks, 8, 104);
      // Whole weeks only: from the Monday [weeks - 1] weeks before this week's.
      const thisMonday = new Date(`${isoDate(now)}T00:00:00Z`);
      thisMonday.setUTCDate(thisMonday.getUTCDate() - ((thisMonday.getUTCDay() + 6) % 7));
      const byWeek = new Map<string, { runs: number; km: number; sec: number; hrSec: number; hrWeight: number }>();
      for (let i = 0; i < weeks; i++) {
        byWeek.set(isoDate(thisMonday.getTime() - i * 7 * 86_400_000), { runs: 0, km: 0, sec: 0, hrSec: 0, hrWeight: 0 });
      }
      const firstMonday = isoDate(thisMonday.getTime() - (weeks - 1) * 7 * 86_400_000);
      const { results } = await db.prepare("SELECT local_date, data FROM runs WHERE local_date >= ?")
        .bind(firstMonday).all<{ local_date: string; data: string }>();
      for (const row of results) {
        const run = JSON.parse(row.data);
        const day = new Date(`${row.local_date}T00:00:00Z`);
        if (Number.isNaN(day.getTime())) continue;
        day.setUTCDate(day.getUTCDate() - ((day.getUTCDay() + 6) % 7)); // back to Monday
        const week = byWeek.get(isoDate(day.getTime()));
        if (!week) continue; // a run dated after this week (time-zone edge)
        week.runs++;
        week.km += Number(run.distanceKm ?? 0);
        week.sec += Number(run.durationSec ?? 0);
        if (run.avgHr) { week.hrSec += Number(run.avgHr) * Number(run.durationSec ?? 0); week.hrWeight += Number(run.durationSec ?? 0); }
      }
      // Newest first; weeks without runs stay in, as rest weeks.
      return [...byWeek.entries()].map(([weekStart, w]) => ({
        weekStart,
        runs: w.runs,
        km: Math.round(w.km * 10) / 10,
        hours: Math.round((w.sec / 3600) * 10) / 10,
        avgPacePerKm: w.km > 0 ? pace(Math.round(w.sec / w.km)) : null,
        avgHr: w.hrWeight > 0 ? Math.round(w.hrSec / w.hrWeight) : null,
      }));
    }
    case "recovery": {
      const { results } = await db.prepare("SELECT data FROM recovery WHERE date >= ? ORDER BY date DESC")
        .bind(isoDate(now - clamp(args.days, 14, 365) * 86_400_000)).all<{ data: string }>();
      return results.map((row) => JSON.parse(row.data));
    }
    case "training_plan": {
      const { results } = await db.prepare("SELECT data FROM plan WHERE date >= ? AND date <= ? ORDER BY date, idx")
        .bind(isoDate(now - 3 * 86_400_000), isoDate(now + clamp(args.days_ahead, 14, 120) * 86_400_000)).all<{ data: string }>();
      return results.map((row) => JSON.parse(row.data));
    }
    default:
      throw new RpcError(-32602, `Unknown tool: ${name}`);
  }
}

// ---- MCP JSON-RPC over Streamable HTTP (plain JSON responses, no sessions) ---- //

class RpcError extends Error {
  constructor(readonly code: number, message: string) { super(message); }
}

interface RpcRequest { jsonrpc: "2.0"; id?: string | number | null; method: string; params?: Record<string, unknown> }

const invalid = (id: unknown = null) => ({ jsonrpc: "2.0", id, error: { code: -32600, message: "Invalid Request" } });

async function handleRpc(raw: unknown, db: D1Database): Promise<object | null> {
  if (typeof raw !== "object" || raw === null || Array.isArray(raw)) return invalid();
  const message = raw as RpcRequest;
  const hasId = "id" in message;
  if (typeof message.method !== "string") {
    // A response from the client (to a server request we never send): accept and ignore it.
    if (hasId && ("result" in message || "error" in message)) return null;
    const id = typeof message.id === "string" || typeof message.id === "number" ? message.id : null;
    return invalid(id);
  }
  if (hasId && typeof message.id !== "string" && typeof message.id !== "number") return invalid();
  const isNotification = !hasId;
  try {
    let result: unknown;
    switch (message.method) {
      case "initialize":
        result = {
          protocolVersion: typeof message.params?.protocolVersion === "string" && PROTOCOL_VERSIONS.includes(message.params.protocolVersion)
            ? message.params.protocolVersion
            : PROTOCOL_VERSIONS[0],
          capabilities: { tools: { listChanged: false } },
          serverInfo: SERVER_INFO,
          instructions: "Read-only access to the athlete's runs, weekly totals, recovery and training plan from Run Analyzer.",
        };
        break;
      case "ping":
        result = {};
        break;
      case "tools/list":
        result = { tools: TOOLS };
        break;
      case "tools/call": {
        const name = String(message.params?.name ?? "");
        const rawArgs = message.params?.arguments ?? {};
        if (typeof rawArgs !== "object" || rawArgs === null || Array.isArray(rawArgs)) throw new RpcError(-32602, "arguments must be an object");
        const args = rawArgs as Record<string, unknown>;
        try {
          const data = await callTool(name, args, db);
          result = { content: [{ type: "text", text: JSON.stringify(data, null, 1) }] };
        } catch (e) {
          if (e instanceof RpcError) throw e;
          noteSchemaError(e);
          result = { content: [{ type: "text", text: `Tool failed: ${(e as Error).message}` }], isError: true };
        }
        break;
      }
      default:
        if (isNotification && message.method.startsWith("notifications/")) return null;
        throw new RpcError(-32601, `Method not found: ${message.method}`);
    }
    return isNotification ? null : { jsonrpc: "2.0", id: message.id, result };
  } catch (e) {
    if (isNotification) return null;
    const error = e instanceof RpcError ? { code: e.code, message: e.message } : { code: -32603, message: (e as Error).message };
    return { jsonrpc: "2.0", id: message.id, error };
  }
}

async function handleMcp(request: Request, db: D1Database): Promise<Response> {
  if (request.method !== "POST") {
    // No server-initiated stream: clients fall back to plain POST requests.
    return new Response("Method Not Allowed", { status: 405, headers: { Allow: "POST" } });
  }
  let payload: unknown;
  try {
    payload = await request.json();
  } catch {
    return Response.json({ jsonrpc: "2.0", id: null, error: { code: -32700, message: "Parse error" } }, { status: 400 });
  }
  if (Array.isArray(payload) && payload.length === 0) return Response.json(invalid(), { status: 400 });
  const messages = Array.isArray(payload) ? payload : [payload];
  const replies = (await Promise.all(messages.map((m) => handleRpc(m, db)))).filter((r) => r !== null);
  if (replies.length === 0) return new Response(null, { status: 202 });
  return Response.json(Array.isArray(payload) ? replies : replies[0]);
}

// ---- entry point ---- //

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const { pathname } = new URL(request.url);
    if (pathname === "/") return new Response("Run Analyzer MCP server. MCP endpoint: /mcp\n");
    if (!(await authorized(request, env))) {
      return Response.json({ error: "unauthorized" }, { status: 401, headers: { "WWW-Authenticate": "Bearer" } });
    }
    try {
      await ensureSchema(env.DB);
      return await route(request, pathname, env);
    } catch (e) {
      noteSchemaError(e);
      throw e;
    }
  },
} satisfies ExportedHandler<Env>;

async function route(request: Request, pathname: string, env: Env): Promise<Response> {
  if (pathname === "/mcp") return handleMcp(request, env.DB);
  if (pathname === "/api/status" && request.method === "GET") return Response.json(await status(env.DB));
  if (pathname === "/api/sync" && request.method === "POST") {
    try {
      return Response.json(await handleSync((await request.json()) as SyncBody, env.DB));
    } catch (e) {
      noteSchemaError(e);
      const clientError = e instanceof BadRequest || e instanceof SyntaxError;
      return Response.json({ error: (e as Error).message }, { status: clientError ? 400 : 500 });
    }
  }
  return new Response("Not Found", { status: 404 });
}
