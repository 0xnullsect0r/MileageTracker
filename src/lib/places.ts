import "server-only";
import { asc, eq, gt, isNull } from "drizzle-orm";
import { db } from "@/db";
import { places, type Place } from "@/db/schema";
import { SYNC_OVERLAP_MS } from "@/lib/entries";

/** Saved places ("Home", "School"), synced from devices. Shared by every user, like vehicles. */

export interface ApiPlace {
  id: string;
  name: string;
  lat: number;
  lng: number;
  radiusM: number | null;
  createdBy: string | null;
  createdAt: string;
  updatedAt: string;
  deletedAt: string | null;
}

export function toApiPlace(p: Place): ApiPlace {
  return {
    id: p.id,
    name: p.name,
    lat: p.lat,
    lng: p.lng,
    radiusM: p.radiusM,
    createdBy: p.createdBy,
    createdAt: p.createdAt.toISOString(),
    updatedAt: p.updatedAt.toISOString(),
    deletedAt: p.deletedAt?.toISOString() ?? null,
  };
}

export interface PlaceInput {
  name: string;
  lat: number;
  lng: number;
  radiusM: number | null;
}

export async function findPlace(id: string): Promise<Place | null> {
  const rows = await db.select().from(places).where(eq(places.id, id)).limit(1);
  return rows[0] ?? null;
}

/** Idempotent upsert by the device's id. A PUT is the whole copy, so it also brings a deleted place back. */
export async function upsertPlace(id: string, input: PlaceInput, userId: string): Promise<Place> {
  const now = new Date();
  const values = { name: input.name, lat: input.lat, lng: input.lng, radiusM: input.radiusM };
  const [row] = await db
    .insert(places)
    .values({ id, ...values, createdBy: userId, createdAt: now, updatedAt: now })
    .onConflictDoUpdate({ target: places.id, set: { ...values, deletedAt: null, updatedAt: now } })
    .returning();
  return row!;
}

/** Soft delete; bumps updatedAt so devices see the tombstone. Entries keep their place ids. */
export async function softDeletePlace(id: string): Promise<void> {
  const now = new Date();
  await db.update(places).set({ deletedAt: now, updatedAt: now }).where(eq(places.id, id));
}

/** Same conventions as entriesChangedSince: tombstones after `since`, live rows only on a first sync. */
export async function placesChangedSince(since: Date | null): Promise<{ places: ApiPlace[]; serverTime: string }> {
  const serverTime = new Date(Date.now() - SYNC_OVERLAP_MS);
  const rows = await db
    .select()
    .from(places)
    .where(since ? gt(places.updatedAt, since) : isNull(places.deletedAt))
    .orderBy(asc(places.updatedAt));
  return { places: rows.map(toApiPlace), serverTime: serverTime.toISOString() };
}

/** Live places for the account page, by name. */
export async function listPlaces(): Promise<Place[]> {
  return db.select().from(places).where(isNull(places.deletedAt)).orderBy(asc(places.name));
}
