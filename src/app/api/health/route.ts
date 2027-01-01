import { sql } from "@/db";
import { errorMessage, log } from "@/lib/log";

export const dynamic = "force-dynamic";

const PARSER_URL = process.env.PARSER_URL ?? "http://parser:8000";

interface Health {
  status: "ok" | "degraded";
  db: "ok" | "unreachable";
  dbLatencyMs?: number;
  uptimeSeconds: number;
  migrations?: { applied: number; latestAt: string | null } | "unknown";
  parser?: "ok" | "unreachable";
}

/**
 * Compose healthcheck. Reports the database too — a running Next.js
 * process that cannot reach Postgres is not actually healthy, so that is a
 * 503. `status` and `db` are what the healthcheck and monitors read.
 *
 * `?deep=1` adds the migration state and the parser sidecar. A parser that
 * is down marks the report degraded but stays 200: only imports need it,
 * and the container healthcheck (which never passes deep) must not restart
 * the app over it.
 */
export async function GET(req: Request) {
  const deep = new URL(req.url).searchParams.get("deep") === "1";
  const state: Health = { status: "ok", db: "ok", uptimeSeconds: Math.round(process.uptime()) };

  const started = performance.now();
  try {
    await sql`select 1`;
    state.dbLatencyMs = Math.round(performance.now() - started);
  } catch (e) {
    state.status = "degraded";
    state.db = "unreachable";
    log("error", { msg: "health: database unreachable", error: errorMessage(e) });
  }

  if (deep) {
    if (state.db === "ok") {
      try {
        const rows = await sql<{ applied: number; latest: string | null }[]>`
          select count(*)::int as applied, max(created_at)::text as latest
          from drizzle.__drizzle_migrations
        `;
        const latest = rows[0]?.latest;
        state.migrations = {
          applied: rows[0]?.applied ?? 0,
          latestAt: latest ? new Date(Number(latest)).toISOString() : null,
        };
      } catch {
        state.migrations = "unknown";
      }
    }
    try {
      const r = await fetch(`${PARSER_URL.replace(/\/+$/, "")}/health`, { signal: AbortSignal.timeout(2000) });
      state.parser = r.ok ? "ok" : "unreachable";
    } catch {
      state.parser = "unreachable";
    }
    if (state.parser === "unreachable") state.status = "degraded";
  }

  return Response.json(state, { status: state.db === "ok" ? 200 : 503 });
}
