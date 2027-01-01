import { randomUUID } from "node:crypto";
import { count, eq } from "drizzle-orm";
import { beforeAll, describe, expect, it, vi } from "vitest";
import { categories, entries, places, users, vehicles } from "../src/db/schema";

const h = vi.hoisted(() => ({ db: null as unknown }));

vi.mock("@/db", async () => {
  const { testDb } = await import("./support/pglite-db");
  const { db } = await testDb();
  h.db = db;
  return { db, sql: null, schema: await import("../src/db/schema") };
});
vi.mock("next/cache", () => ({ revalidatePath: () => {} }));

const { hashPassword } = await import("../src/lib/auth");
const tokenRoute = await import("../src/app/api/v1/auth/token/route");
const placesRoute = await import("../src/app/api/v1/places/route");
const placeRoute = await import("../src/app/api/v1/places/[id]/route");
const entriesRoute = await import("../src/app/api/v1/entries/route");
const entryRoute = await import("../src/app/api/v1/entries/[clientId]/route");
const { writeEntry } = await import("../src/lib/entries");

type Db = typeof import("../src/db").db;
const db = () => h.db as Db;

const BASE = "http://logbook.test/api/v1";
const PASSWORD = "correct horse battery";
let token: string;
let userId: string;
let vehicleId: string;
let tripCat: string;

function req(path: string, init: { method?: string; token?: string | null; body?: unknown } = {}): Request {
  const headers: Record<string, string> = { "content-type": "application/json", "x-real-ip": "10.0.0.2" };
  if (init.token !== null) headers.authorization = `Bearer ${init.token ?? token}`;
  return new Request(`${BASE}${path}`, {
    method: init.method ?? "GET",
    headers,
    body: init.body === undefined ? undefined : JSON.stringify(init.body),
  });
}
const noCtx = undefined as never;
const pctx = (id: string) => ({ params: Promise.resolve({ id }) });
const ectx = (clientId: string) => ({ params: Promise.resolve({ clientId }) });

type P = { id: string; name: string; lat: number; lng: number; radiusM: number | null; createdBy: string; updatedAt: string; deletedAt: string | null };

async function putPlace(id: string, body: unknown) {
  const res = await placeRoute.PUT(req(`/places/${id}`, { method: "PUT", body }), pctx(id));
  return { status: res.status, body: (await res.json()) as { place: P; error?: string } };
}
const delPlace = async (id: string) => (await placeRoute.DELETE(req(`/places/${id}`, { method: "DELETE" }), pctx(id))).status;
async function getPlaces(since?: string) {
  const res = await placesRoute.GET(req(since ? `/places?since=${encodeURIComponent(since)}` : "/places"), noCtx);
  return { status: res.status, body: (await res.json()) as { places: P[]; serverTime: string } };
}

const home = { name: "Home", lat: 47.6062095, lng: -122.3320708, radiusM: null };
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
  const res = await tokenRoute.POST(
    req("/auth/token", { method: "POST", token: null, body: { email: "ari@example.com", password: PASSWORD, deviceName: "Pixel 9" } }),
  );
  token = ((await res.json()) as { token: string }).token;
});

describe("places CRUD", () => {
  it("needs a token", async () => {
    expect((await placesRoute.GET(req("/places", { token: null }), noCtx)).status).toBe(401);
  });

  it("PUT creates, repeats idempotently, and updates", async () => {
    const id = randomUUID();
    const first = await putPlace(id, home);
    expect(first.status).toBe(200);
    expect(first.body.place).toMatchObject({ id, name: "Home", lat: home.lat, lng: home.lng, radiusM: null, createdBy: userId, deletedAt: null });

    expect((await putPlace(id, home)).status).toBe(200);
    const [n] = await db().select({ n: count() }).from(places).where(eq(places.id, id));
    expect(n!.n).toBe(1);

    await sleep(5);
    const moved = await putPlace(id, { name: "  Home (new)  ", lat: 47.6, lng: -122.3, radiusM: 300 });
    expect(moved.body.place).toMatchObject({ name: "Home (new)", lat: 47.6, lng: -122.3, radiusM: 300 });
    expect(new Date(moved.body.place.updatedAt).getTime()).toBeGreaterThan(new Date(first.body.place.updatedAt).getTime());
  });

  it("omitting radiusM means the default radius", async () => {
    const r = await putPlace(randomUUID(), { name: "Gym", lat: 1, lng: 2 });
    expect(r.status).toBe(200);
    expect(r.body.place.radiusM).toBeNull();
  });

  it.each([
    ["a blank name", { ...home, name: "   " }],
    ["a long name", { ...home, name: "x".repeat(61) }],
    ["a latitude out of range", { ...home, lat: 90.1 }],
    ["a longitude out of range", { ...home, lng: -180.5 }],
    ["a radius under 25 m", { ...home, radiusM: 24 }],
    ["a radius over 2000 m", { ...home, radiusM: 2001 }],
    ["a fractional radius", { ...home, radiusM: 150.5 }],
    ["string coordinates", { ...home, lat: "47.6" }],
  ])("rejects %s", async (_what, body) => {
    expect((await putPlace(randomUUID(), body)).status).toBe(400);
  });

  it("rejects a non-uuid id", async () => {
    expect((await putPlace("home", home)).status).toBe(400);
    expect(await delPlace("home")).toBe(400);
  });

  it("DELETE is soft and idempotent; unknown is 404; a PUT brings it back", async () => {
    const id = randomUUID();
    await putPlace(id, { ...home, name: "School" });
    expect(await delPlace(id)).toBe(204);
    expect(await delPlace(id)).toBe(204);
    expect(await delPlace(randomUUID())).toBe(404);
    const row = (await db().select().from(places).where(eq(places.id, id)))[0]!;
    expect(row.deletedAt).not.toBeNull();

    const back = await putPlace(id, { ...home, name: "School" });
    expect(back.body.place.deletedAt).toBeNull();
  });
});

describe("GET /places?since=", () => {
  it("returns changes since, with tombstones, and a serverTime", async () => {
    const keep = randomUUID();
    const gone = randomUUID();
    const edited = randomUUID();
    await putPlace(keep, { ...home, name: "Keep" });
    await putPlace(gone, { ...home, name: "Gone" });
    await putPlace(edited, { ...home, name: "Edited" });
    await sleep(5);
    const since = new Date().toISOString();
    await sleep(5);
    expect(await delPlace(gone)).toBe(204);
    await putPlace(edited, { ...home, name: "Edited again" });

    const changed = await getPlaces(since);
    expect(changed.status).toBe(200);
    expect(changed.body.places.map((p) => p.id)).toEqual([gone, edited]);
    expect(changed.body.places[0]!.deletedAt).not.toBeNull();
    expect(changed.body.places[1]!.name).toBe("Edited again");
    expect(new Date(changed.body.serverTime).getTime()).toBeLessThanOrEqual(Date.now());

    // A first sync: every live place, no tombstones.
    const all = await getPlaces();
    const ids = all.body.places.map((p) => p.id);
    expect(ids).toContain(keep);
    expect(ids).toContain(edited);
    expect(ids).not.toContain(gone);
    expect(all.body.places.every((p) => p.deletedAt === null)).toBe(true);
  });

  it("rejects a bad since", async () => {
    expect((await getPlaces("yesterday")).status).toBe(400);
  });
});

describe("entries carry trip coordinates and place ids", () => {
  const trip = (over: Record<string, unknown> = {}) => ({
    vehicleId,
    categoryId: tripCat,
    occurredOn: "2026-12-30",
    startedAt: "2026-12-30T08:00:00.000Z",
    endedAt: "2026-12-30T08:40:00.000Z",
    distanceSource: "GPS",
    gpsMeters: 6_800,
    ...over,
  });
  async function put(clientId: string, body: unknown) {
    const res = await entryRoute.PUT(req(`/entries/${clientId}`, { method: "PUT", body }), ectx(clientId));
    return { status: res.status, body: (await res.json()) as { entry: Record<string, unknown>; error?: string } };
  }

  it("round-trips through PUT and GET, and survives a web edit", async () => {
    const homeId = randomUUID();
    const schoolId = randomUUID();
    await putPlace(homeId, home);
    await putPlace(schoolId, { name: "School", lat: 47.65, lng: -122.3, radiusM: 200 });

    const clientId = randomUUID();
    const coords = { startLat: 47.6062095, startLng: -122.3320708, endLat: 47.6501, endLng: -122.3001, startPlaceId: homeId, endPlaceId: schoolId };
    const r = await put(clientId, trip({ ...coords, startPlaceId: homeId.toUpperCase() }));
    expect(r.status).toBe(200);
    expect(r.body.entry).toMatchObject(coords);

    const got = (await (await entriesRoute.GET(req(`/entries?vehicleId=${vehicleId}`), noCtx)).json()) as { entries: Record<string, unknown>[] };
    expect(got.entries.find((e) => e.clientId === clientId)).toMatchObject(coords);

    // The web form doesn't send coordinates; saving there keeps them.
    const web = await writeEntry({ vehicleId, categoryId: tripCat, occurredOn: "2026-12-30", description: "Edited" }, { kind: "id", id: r.body.entry.id as string }, userId);
    expect(web.ok).toBe(true);
    const row = (await db().select().from(entries).where(eq(entries.clientId, clientId)))[0]!;
    expect(row).toMatchObject(coords);
  });

  it("omitted fields are null; a soft-deleted place is still referenced", async () => {
    const plain = await put(randomUUID(), trip());
    expect(plain.body.entry).toMatchObject({ startLat: null, startLng: null, endLat: null, endLng: null, startPlaceId: null, endPlaceId: null });

    const gym = randomUUID();
    await putPlace(gym, { name: "Gym", lat: 1, lng: 1 });
    await delPlace(gym);
    const r = await put(randomUUID(), trip({ endPlaceId: gym, endLat: 1, endLng: 1 }));
    expect(r.status).toBe(200);
    expect(r.body.entry.endPlaceId).toBe(gym);
  });

  it("rejects an unknown place id and out-of-range coordinates", async () => {
    const unknown = await put(randomUUID(), trip({ startPlaceId: randomUUID() }));
    expect(unknown.status).toBe(400);
    expect(unknown.body.error).toMatch(/place/);
    expect((await put(randomUUID(), trip({ startLat: 91 }))).status).toBe(400);
    expect((await put(randomUUID(), trip({ endLng: 181 }))).status).toBe(400);
  });
});
