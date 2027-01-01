import "server-only";
import { NextResponse } from "next/server";
import { z } from "zod";
import { AuthError, requireApiUser, type ApiUser } from "@/lib/auth";

/** JSON helpers for /api/v1. Errors are always `{ error: string }`. */

export function json(body: unknown, status = 200): NextResponse {
  return NextResponse.json(body, { status, headers: { "cache-control": "no-store" } });
}

export function apiError(status: number, error: string, extra?: Record<string, unknown>): NextResponse {
  return json({ error, ...extra }, status);
}

/** Wrap a handler with bearer auth and uniform error handling. */
export function withApiUser<C>(
  handler: (req: Request, user: ApiUser, ctx: C) => Promise<Response>,
): (req: Request, ctx: C) => Promise<Response> {
  return async (req, ctx) => {
    let user: ApiUser;
    try {
      user = await requireApiUser(req);
    } catch (e) {
      if (e instanceof AuthError) return apiError(401, e.message);
      throw e;
    }
    if (user.mustChangePassword) return apiError(403, "Set a new password on the web first.", { code: "must_change_password" });
    return handler(req, user, ctx);
  };
}

export async function readJson<T extends z.ZodType>(req: Request, schema: T): Promise<{ data: z.infer<T> } | { response: NextResponse }> {
  let raw: unknown;
  try {
    raw = await req.json();
  } catch {
    return { response: apiError(400, "The body must be JSON.") };
  }
  const parsed = schema.safeParse(raw);
  if (!parsed.success) {
    const first = parsed.error.issues[0];
    return { response: apiError(400, first ? `${first.path.join(".") || "body"}: ${first.message}` : "Invalid body.") };
  }
  return { data: parsed.data };
}
