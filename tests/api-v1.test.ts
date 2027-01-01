import { randomUUID } from "node:crypto";
import { count, eq } from "drizzle-orm";
import { beforeAll, describe, expect, it, vi } from "vitest";
import { categories, entries, users, vehicles } from "../src/db/schema";

const h = vi.hoisted(() => ({ db: null as unknown }));

vi.mock("@/db", async () => {
  const { testDb } = await import("./support/pglite-db");
  const { db } = await testDb();
  h.db = db;
  return { db, sql: null, schema: await import("../src/db/schema") };
});
vi.mock("next/cache", () => ({ revalidatePath: () => {} }));

const { hashPassword, revokeUserSessions } = await import("../src/lib/auth");
const tokenRoute = await import("../src/app/api/v1/auth/token/route");
const meRoute = await import("../src/app/api/v1/me/route");
const vehiclesRoute = await import("../src/app/api/v1/vehicles/route");
const categoriesRoute = await import("../src/app/api/v1/categories/route");
const entriesRoute = await import("../src/app/api/v1/entries/route");
const entryRoute = await import("../src/app/api/v1/entries/[clientId]/route");
const { writeEntry } = await import("../src/lib/entries");

type Db = typeof import("../src/db").db;
const db = () => h.db as Db;

const BASE = "http://logbook.test/api/v1";
const PASSWORD = "correct horse battery";
let userId: string;
let vehicleId: string;
let tripCat: string;

function req(path: string, init: { method?: string; token?: string | null; body?: unknown } = {}): Request {
  const headers: Record<string, string> = { "content-type": "application/json", "x-real-ip": "10.0.0.1" };
  if (init.token) headers.authorization = `Bearer ${init.token}`;
  return new Request(`${BASE}${path}`, {
    method: init.method ?? "GET",
    headers,
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  });
}
const ctx = (clientId: string) => ({ params: Promise.resolve({ clientId }) });
const noCtx = undefined as never;

async function signIn(deviceName = "Pixel 9"): Promise<string> {
  const res = await tokenRoute.POST(req("/auth/token", { method: "POST", body: { email: "ari@example.com", password: PASSWORD, deviceName } }));
  expect(res.status).toBe(201);
  return ((await res.json()) as { token: string }).token;
}

const trip = (over: Record<string, unknown> = {}) => ({
  vehicleId,
  categoryId: tripCat,
  occurredOn: "2026-12-30",
  readingTicks: 7_844_100,
  startReadingTicks: 7_842_000,
  startedAt: "2026-12-30T08:00:00.000Z",
  endedAt: "2026-12-30T08:40:00.000Z",
  distanceSource: "GPS",
  gpsMeters: 33_796,
  readingEstimated: true,
  description: "To the depot",
  ...over,
});

async function put(token: string, clientId: string, body: unknown) {
  const res = await entryRoute.PUT(req(`/entries/${clientId}`, { method: "PUT", token, body }), ctx(clientId));
  return { status: res.status, body: (await res.json()) as { entry: Record<string, unknown>; error?: string; code?: string } };
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

beforeAll(async () => {
  userId = (
    await db()
      .insert(users)
      .values({ email: "ari@example.com", name: "Ari", passwordHash: await hashPassword(PASSWORD), role: "ADMIN" })
      .returning()
  )[0]!.id;
  vehicleId = (await db().insert(vehicles).values({ name: "Marshal" }).returning())[0]!.id;
  tripCat = (await db().insert(categories).values({ code: "P", name: "Personal", kind: "TRIP" }).returning())[0]!.id;
  // A starting reading so the first trip has a distance.
  await db().insert(entries).values({ vehicleId, categoryId: tripCat, occurredOn: "2026-12-01", readingTicks: 7_842_000 });
});

describe("token auth", () => {
  it("refuses a wrong password and missing or unknown tokens", async () => {
    const bad = await tokenRoute.POST(req("/auth/token", { method: "POST", body: { email: "ari@example.com", password: "nope", deviceName: "x" } }));
    expect(bad.status).toBe(401);
    expect((await meRoute.GET(req("/me"), noCtx)).status).toBe(401);
    expect((await meRoute.GET(req("/me", { token: "lb_notarealtoken" }), noCtx)).status).toBe(401);
  });

  it("issues a token that reads /me, vehicles and categories, and stores only its hash", async () => {
    const token = await signIn();
    const me = await meRoute.GET(req("/me", { token }), noCtx);
    expect(me.status).toBe(200);
    expect(await me.json()).toMatchObject({ email: "ari@example.com", largeText: false });

    const vs = (await (await vehiclesRoute.GET(req("/vehicles", { token }), noCtx)).json()) as { vehicles: { id: string; latestReadingTicks: number }[] };
    expect(vs.vehicles).toEqual([expect.objectContaining({ id: vehicleId, latestReadingTicks: 7_842_000, distanceUnit: "MI" })]);
    const cs = (await (await categoriesRoute.GET(req("/categories", { token }), noCtx)).json()) as { categories: unknown[] };
    expect(cs.categories).toHaveLength(1);

    const stored = await db().query.apiTokens.findMany();
    expect(stored.some((t) => t.tokenHash === token)).toBe(false);
    expect(stored.find((t) => t.name === "Pixel 9")?.lastUsedAt).not.toBeNull();
  });

  it("DELETE revokes the calling token only", async () => {
    const a = await signIn("a");
    const b = await signIn("b");
    expect((await tokenRoute.DELETE(req("/auth/token", { method: "DELETE", token: a }), noCtx)).status).toBe(204);
    expect((await meRoute.GET(req("/me", { token: a }), noCtx)).status).toBe(401);
    expect((await meRoute.GET(req("/me", { token: b }), noCtx)).status).toBe(200);
  });

  it("a password change (revokeUserSessions) signs every device out", async () => {
    const t = await signIn("c");
    await revokeUserSessions(userId);
    expect((await meRoute.GET(req("/me", { token: t }), noCtx)).status).toBe(401);
  });
});

describe("PUT /entries/{clientId}", () => {
  it("is idempotent: the same clientId twice gives one row", async () => {
    const token = await signIn();
    const clientId = randomUUID();
    const first = await put(token, clientId, trip());
    const again = await put(token, clientId, trip());
    expect(first.status).toBe(200);
    expect(again.status).toBe(200);
    expect(again.body.entry.id).toBe(first.body.entry.id);

    const [n] = await db().select({ n: count() }).from(entries).where(eq(entries.clientId, clientId));
    expect(n!.n).toBe(1);
    expect(first.body.entry).toMatchObject({
      clientId,
      distanceSource: "GPS",
      readingEstimated: true,
      source: "android",
      startedAt: "2026-12-30T08:00:00.000Z",
      distanceTicks: 2_100,
    });
  });

  it("rejects a malformed body", async () => {
    const token = await signIn();
    const r = await put(token, randomUUID(), trip({ distanceSource: "PSYCHIC" }));
    expect(r.status).toBe(400);
  });

  it("returns 409 with the server copy when the web edited after baseUpdatedAt", async () => {
    const token = await signIn();
    const clientId = randomUUID();
    const created = await put(token, clientId, trip({ occurredOn: "2026-12-31", readingTicks: 7_850_000 }));
    const base = created.body.entry.updatedAt as string;

    await sleep(5);
    // The web form saving the same row.
    const webEdit = await writeEntry(
      { vehicleId, categoryId: tripCat, occurredOn: "2026-12-31", reading: "78,500", description: "Fixed on the web" },
      { kind: "id", id: created.body.entry.id as string },
      userId,
    );
    expect(webEdit.ok).toBe(true);

    const stale = await put(token, clientId, trip({ occurredOn: "2026-12-31", readingTicks: 7_850_000, description: "Phone copy", baseUpdatedAt: base }));
    expect(stale.status).toBe(409);
    expect(stale.body.code).toBe("conflict");
    expect(stale.body.entry.description).toBe("Fixed on the web");

    // With the server copy as its base, the phone may write again.
    const fresh = await put(token, clientId, trip({ occurredOn: "2026-12-31", readingTicks: 7_850_000, description: "Phone again", baseUpdatedAt: stale.body.entry.updatedAt }));
    expect(fresh.status).toBe(200);
    expect(fresh.body.entry.description).toBe("Phone again");
  });
});

describe("GET /entries?since=", () => {
  it("returns changes since, with tombstones, and a serverTime", async () => {
    const token = await signIn();
    const keep = randomUUID();
    const gone = randomUUID();
    await put(token, keep, trip({ occurredOn: "2026-11-02", readingTicks: null }));
    await put(token, gone, trip({ occurredOn: "2026-11-03", readingTicks: null }));
    await sleep(5);
    const since = new Date().toISOString();
    await sleep(5);

    const del = await entryRoute.DELETE(req(`/entries/${gone}`, { method: "DELETE", token }), ctx(gone));
    expect(del.status).toBe(204);
    // Repeating the delete is harmless.
    expect((await entryRoute.DELETE(req(`/entries/${gone}`, { method: "DELETE", token }), ctx(gone))).status).toBe(204);
    expect((await entryRoute.DELETE(req(`/entries/${randomUUID()}`, { method: "DELETE", token }), ctx(randomUUID()))).status).toBe(404);

    const res = await entriesRoute.GET(req(`/entries?since=${encodeURIComponent(since)}&vehicleId=${vehicleId}`, { token }), noCtx);
    expect(res.status).toBe(200);
    const body = (await res.json()) as { entries: { clientId: string; deletedAt: string | null }[]; serverTime: string };
    expect(body.entries.map((e) => e.clientId)).toEqual([gone]);
    expect(body.entries[0]!.deletedAt).not.toBeNull();
    expect(new Date(body.serverTime).getTime()).toBeLessThanOrEqual(Date.now());

    // A first sync (no since) has every live entry and no tombstones; web rows get their id as clientId.
    const all = (await (await entriesRoute.GET(req("/entries", { token }), noCtx)).json()) as { entries: { id: string; clientId: string; deletedAt: string | null }[] };
    expect(all.entries.some((e) => e.clientId === gone)).toBe(false);
    expect(all.entries.some((e) => e.clientId === keep)).toBe(true);
    expect(all.entries.every((e) => e.deletedAt === null && e.clientId)).toBe(true);
  });

  it("rejects a bad since", async () => {
    const token = await signIn();
    expect((await entriesRoute.GET(req("/entries?since=yesterday", { token }), noCtx)).status).toBe(400);
  });
});
