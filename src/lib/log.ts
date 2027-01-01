/**
 * One-line JSON logs to stdout/stderr, which `docker compose logs` shows
 * as-is and any log shipper can parse without a pattern.
 *
 * No PII: never log emails, passwords, tokens or entry descriptions. A user
 * id is fine. Safe to import from the proxy (no Node-only APIs).
 */

export type Level = "debug" | "info" | "warn" | "error";

export interface LogFields {
  msg: string;
  userId?: string;
  path?: string;
  method?: string;
  durationMs?: number;
  outcome?: "ok" | "error";
  error?: string;
  [k: string]: unknown;
}

export function log(level: Level, fields: LogFields): void {
  if (level === "debug" && process.env.LOG_LEVEL !== "debug") return;
  const line = JSON.stringify({ level, ts: new Date().toISOString(), ...fields });
  if (level === "error") console.error(line);
  else if (level === "warn") console.warn(line);
  else console.log(line);
}

export function errorMessage(e: unknown): string {
  return e instanceof Error ? e.message : String(e);
}

/** Time a unit of work and log its outcome; rethrows on failure. */
export async function withLog<T>(fields: LogFields, fn: () => Promise<T>): Promise<T> {
  const started = Date.now();
  try {
    const result = await fn();
    log("info", { ...fields, outcome: "ok", durationMs: Date.now() - started });
    return result;
  } catch (e) {
    log("error", { ...fields, outcome: "error", durationMs: Date.now() - started, error: errorMessage(e) });
    throw e;
  }
}
