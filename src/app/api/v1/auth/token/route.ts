import { eq } from "drizzle-orm";
import { z } from "zod";
import { db } from "@/db";
import { users } from "@/db/schema";
import { apiError, json, readJson, withApiUser } from "@/lib/api";
import {
  clearRateLimit,
  clientIp,
  createApiToken,
  normaliseEmail,
  rateLimit,
  revokeApiToken,
  verifyPassword,
} from "@/lib/auth";

export const dynamic = "force-dynamic";

const Body = z.object({
  email: z.string().min(1),
  password: z.string().min(1),
  deviceName: z.string().max(200).default("Device"),
});

/** Sign a device in: the same password check and rate limit as the login page. */
export async function POST(req: Request): Promise<Response> {
  const body = await readJson(req, Body);
  if ("response" in body) return body.response;
  const email = normaliseEmail(body.data.email);

  const ip = clientIp(req.headers);
  for (const key of [`ip:${ip}`, `user:${email}`]) {
    const { allowed, retryInSeconds } = rateLimit(key);
    if (!allowed) {
      return apiError(429, "Too many attempts.", { retryInSeconds });
    }
  }

  const found = await db.select().from(users).where(eq(users.email, email)).limit(1);
  const user = found[0];
  const ok = user ? await verifyPassword(user.passwordHash, body.data.password) : false;
  if (!user || !ok || !user.isActive) return apiError(401, "That email and password do not match.");
  if (user.mustChangePassword) {
    return apiError(403, "Set a new password on the web first.", { code: "must_change_password" });
  }

  clearRateLimit(`ip:${ip}`);
  clearRateLimit(`user:${email}`);
  await db.update(users).set({ lastLoginAt: new Date() }).where(eq(users.id, user.id));

  const { token } = await createApiToken(user.id, body.data.deviceName);
  return json(
    {
      token,
      user: { id: user.id, email: user.email, name: user.name, role: user.role, largeText: user.largeText },
    },
    201,
  );
}

/** Sign this device out: revokes the token it called with. */
export const DELETE = withApiUser(async (_req, user) => {
  await revokeApiToken(user.id, user.tokenId);
  return new Response(null, { status: 204 });
});
