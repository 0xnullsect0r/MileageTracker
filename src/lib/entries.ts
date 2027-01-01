import "server-only";
import { and, asc, eq, gt, inArray, isNull, or } from "drizzle-orm";
import { db } from "@/db";
import { entries, entryParts, serviceReminders, type Entry } from "@/db/schema";
import { fillGroups } from "@/lib/derive";
import { getVehicle, latestReadingTicks, loadLog, unitsOf } from "@/lib/data";
import { completeReminderIn } from "@/lib/reminders";
import { ReadingParseError, parseReading } from "@/lib/units";

/**
 * Saving an entry, shared by the web form's Server Action and the phone API,
 * so both get the same validation, the two-of-three fuel maths, parts and
 * reminder completion.
 */

export const DISTANCE_SOURCES = ["CAR", "GPS", "MANUAL"] as const;
export type DistanceSource = (typeof DISTANCE_SOURCES)[number];

export interface PartInput {
  name: string;
  partNumber?: string | null;
  qty?: string | number | null;
  unitCost?: string | number | null;
}

export interface EntryInput {
  vehicleId: string;
  categoryId: string;
  occurredOn: string;
  /** A reading as typed, in the vehicle's units ("78,441.2", "1204:30"). */
  reading?: string | null;
  /** Or the reading already in ticks (the phone works in ticks). Wins over `reading`. */
  readingTicks?: number | null;
  description?: string | null;
  vendor?: string | null;
  notes?: string | null;
  fuelQty?: string | number | null;
  pricePerUnit?: string | number | null;
  cost?: string | number | null;
  isPartialFill?: boolean;
  odometerReset?: boolean;
  parts?: PartInput[];
  reminderIds?: string[];
  /* Trip fields, from a device. Undefined leaves a stored value alone on update. */
  startedAt?: Date | null;
  endedAt?: Date | null;
  startReadingTicks?: number | null;
  distanceSource?: DistanceSource | null;
  gpsMeters?: number | null;
  readingEstimated?: boolean;
  source?: string | null;
  /* Trip end points and the saved places they matched. Undefined leaves them alone. */
  startLat?: number | null;
  startLng?: number | null;
  endLat?: number | null;
  endLng?: number | null;
  startPlaceId?: string | null;
  endPlaceId?: string | null;
}

export type EntryResult = { ok: true; entryId: string } | { ok: false; error: string; status: number };

function numeric(raw: string | number | null | undefined): string | null {
  if (raw === null || raw === undefined) return null;
  if (typeof raw === "number") return Number.isFinite(raw) ? String(raw) : null;
  const s = raw.trim();
  if (s === "") return null;
  const n = Number(s.replace(/[$,\s]/g, ""));
  return Number.isFinite(n) ? String(n) : null;
}

const blank = (s: string | null | undefined) => (s ?? "").trim() || null;

type Target = { kind: "new" } | { kind: "id"; id: string } | { kind: "client"; clientId: string; createdBy: string };

/**
 * Validate and write one entry. `target` says whether this is a new row, an
 * update by server id (the web form), or an upsert by device clientId.
 */
export async function writeEntry(input: EntryInput, target: Target, userId: string): Promise<EntryResult> {
  const vehicle = await getVehicle(input.vehicleId);
  if (!vehicle) return { ok: false, error: "Vehicle not found.", status: 404 };
  const units = unitsOf(vehicle);
  const { vehicleId, occurredOn, categoryId } = input;

  if (!/^\d{4}-\d{2}-\d{2}$/.test(occurredOn)) return { ok: false, error: "Pick a date.", status: 400 };
  if (!categoryId) return { ok: false, error: "Choose a category.", status: 400 };

  let readingTicks: number | null = null;
  if (input.readingTicks !== undefined && input.readingTicks !== null) {
    readingTicks = input.readingTicks;
  } else if (input.reading && input.reading.trim() !== "") {
    try {
      readingTicks = parseReading(input.reading.trim(), units);
    } catch (e) {
      return { ok: false, error: e instanceof ReadingParseError ? e.message : "That reading is not valid.", status: 400 };
    }
  }

  let qty = numeric(input.fuelQty);
  let price = numeric(input.pricePerUnit);
  let cost = numeric(input.cost);
  // Any two of the three determine the third.
  if (qty && price && !cost) cost = (Number(qty) * Number(price)).toFixed(2);
  else if (qty && cost && !price) price = (Number(cost) / Number(qty)).toFixed(4);
  else if (price && cost && !qty) qty = (Number(cost) / Number(price)).toFixed(3);

  const parts = (input.parts ?? [])
    .map((p, i) => ({
      name: p.name.trim(),
      partNumber: blank(p.partNumber),
      qty: numeric(p.qty),
      unitCost: numeric(p.unitCost),
      sortOrder: i,
    }))
    .filter((p) => p.name !== "");
  const partsTotal = parts.reduce((a, p) => a + (p.unitCost ? Number(p.unitCost) * (p.qty ? Number(p.qty) : 1) : 0), 0);
  if (!cost && partsTotal > 0) cost = partsTotal.toFixed(2);

  const reminderIds = (input.reminderIds ?? []).filter(Boolean);

  const values = {
    vehicleId,
    categoryId,
    occurredOn,
    readingTicks,
    description: blank(input.description),
    vendor: blank(input.vendor),
    notes: blank(input.notes),
    fuelQty: qty,
    fuelPricePerUnit: price,
    cost,
    isPartialFill: input.isPartialFill ?? false,
    odometerReset: input.odometerReset ?? false,
    // Trip fields: only the ones the caller sent, so a web edit keeps a phone's trip times.
    ...(input.startedAt !== undefined && { startedAt: input.startedAt }),
    ...(input.endedAt !== undefined && { endedAt: input.endedAt }),
    ...(input.startReadingTicks !== undefined && { startReadingTicks: input.startReadingTicks }),
    ...(input.distanceSource !== undefined && { distanceSource: input.distanceSource }),
    ...(input.gpsMeters !== undefined && { gpsMeters: input.gpsMeters }),
    ...(input.readingEstimated !== undefined && { readingEstimated: input.readingEstimated }),
    ...(input.source !== undefined && { source: input.source }),
    ...(input.startLat !== undefined && { startLat: input.startLat }),
    ...(input.startLng !== undefined && { startLng: input.startLng }),
    ...(input.endLat !== undefined && { endLat: input.endLat }),
    ...(input.endLng !== undefined && { endLng: input.endLng }),
    ...(input.startPlaceId !== undefined && { startPlaceId: input.startPlaceId }),
    ...(input.endPlaceId !== undefined && { endPlaceId: input.endPlaceId }),
  };

  const fallbackTicks = readingTicks ?? (await latestReadingTicks(vehicleId));

  const entryId = await db.transaction(async (tx) => {
    let entryId: string;
    const now = new Date();
    if (target.kind === "id") {
      const updated = await tx
        .update(entries)
        .set({ ...values, needsReview: false, reviewReason: null, updatedAt: now })
        .where(and(eq(entries.id, target.id), eq(entries.vehicleId, vehicleId)))
        .returning({ id: entries.id });
      if (updated.length === 0) return null;
      entryId = target.id;
      await tx.delete(entryParts).where(eq(entryParts.entryId, entryId));
    } else if (target.kind === "client") {
      const existing = await findByClientId(target.clientId, tx);
      if (existing) {
        // A PUT is the device's whole copy: it also brings a deleted row back.
        await tx
          .update(entries)
          .set({ ...values, deletedAt: null, updatedAt: now })
          .where(eq(entries.id, existing.id));
        entryId = existing.id;
        await tx.delete(entryParts).where(eq(entryParts.entryId, entryId));
      } else {
        entryId = (
          await tx
            .insert(entries)
            .values({ ...values, clientId: target.clientId, createdBy: target.createdBy, updatedAt: now })
            .returning({ id: entries.id })
        )[0]!.id;
      }
    } else {
      entryId = (await tx.insert(entries).values({ ...values, createdBy: userId, updatedAt: now }).returning({ id: entries.id }))[0]!.id;
    }
    if (parts.length) await tx.insert(entryParts).values(parts.map((p) => ({ ...p, entryId })));

    if (reminderIds.length) {
      const rs = await tx
        .select()
        .from(serviceReminders)
        .where(and(inArray(serviceReminders.id, reminderIds), eq(serviceReminders.vehicleId, vehicleId), eq(serviceReminders.isDone, false)));
      for (const r of rs) {
        await completeReminderIn(tx, r, { on: occurredOn, ticks: fallbackTicks, entryId, userId });
      }
    }
    return entryId;
  });

  if (!entryId) return { ok: false, error: "Entry not found.", status: 404 };
  return { ok: true, entryId };
}

type Db = Pick<typeof db, "select">;

/**
 * A device's id for an entry. Entries made on the web have no clientId; the
 * API hands those out with their server id as the clientId, so it resolves
 * here too.
 */
export async function findByClientId(clientId: string, q: Db = db): Promise<Entry | null> {
  const rows = await q
    .select()
    .from(entries)
    .where(or(eq(entries.clientId, clientId), and(isNull(entries.clientId), eq(entries.id, clientId))))
    .limit(1);
  return rows[0] ?? null;
}

/** Soft delete. Bumps updatedAt so devices see the tombstone. */
export async function softDeleteEntry(id: string, vehicleId?: string): Promise<void> {
  const now = new Date();
  await db
    .update(entries)
    .set({ deletedAt: now, updatedAt: now })
    .where(vehicleId ? and(eq(entries.id, id), eq(entries.vehicleId, vehicleId)) : eq(entries.id, id));
}

export async function restoreDeletedEntry(id: string, vehicleId: string): Promise<void> {
  await db
    .update(entries)
    .set({ deletedAt: null, updatedAt: new Date() })
    .where(and(eq(entries.id, id), eq(entries.vehicleId, vehicleId)));
}

/* ------------------------------------------------------------- the wire */

export interface ApiEntry {
  id: string;
  clientId: string;
  vehicleId: string;
  categoryId: string | null;
  occurredOn: string;
  readingTicks: number | null;
  description: string | null;
  vendor: string | null;
  notes: string | null;
  fuelQty: string | null;
  pricePerUnit: string | null;
  cost: string | null;
  isPartialFill: boolean;
  odometerReset: boolean;
  startedAt: string | null;
  endedAt: string | null;
  startReadingTicks: number | null;
  distanceSource: string | null;
  gpsMeters: number | null;
  readingEstimated: boolean;
  source: string | null;
  startLat: number | null;
  startLng: number | null;
  endLat: number | null;
  endLng: number | null;
  startPlaceId: string | null;
  endPlaceId: string | null;
  needsReview: boolean;
  createdAt: string;
  updatedAt: string;
  deletedAt: string | null;
  /** Ticks since the previous reading in the vehicle's chain; null if it breaks or the row is deleted. */
  distanceTicks: number | null;
  /** On a full tank: ticks per fuel unit over the fill group. Null otherwise. */
  economyTicksPerUnit: number | null;
}

interface Derived {
  distanceTicks: number | null;
  economyTicksPerUnit: number | null;
}

export function toApiEntry(e: Entry, d?: Derived): ApiEntry {
  return {
    id: e.id,
    clientId: e.clientId ?? e.id,
    vehicleId: e.vehicleId,
    categoryId: e.categoryId,
    occurredOn: e.occurredOn,
    readingTicks: e.readingTicks,
    description: e.description,
    vendor: e.vendor,
    notes: e.notes,
    fuelQty: e.fuelQty,
    pricePerUnit: e.fuelPricePerUnit,
    cost: e.cost,
    isPartialFill: e.isPartialFill,
    odometerReset: e.odometerReset,
    startedAt: e.startedAt?.toISOString() ?? null,
    endedAt: e.endedAt?.toISOString() ?? null,
    startReadingTicks: e.startReadingTicks,
    distanceSource: e.distanceSource,
    gpsMeters: e.gpsMeters,
    readingEstimated: e.readingEstimated,
    source: e.source,
    startLat: e.startLat,
    startLng: e.startLng,
    endLat: e.endLat,
    endLng: e.endLng,
    startPlaceId: e.startPlaceId,
    endPlaceId: e.endPlaceId,
    needsReview: e.needsReview,
    createdAt: e.createdAt.toISOString(),
    updatedAt: e.updatedAt.toISOString(),
    deletedAt: e.deletedAt?.toISOString() ?? null,
    distanceTicks: d?.distanceTicks ?? null,
    economyTicksPerUnit: d?.economyTicksPerUnit ?? null,
  };
}

/** Distance and, for closing fills, economy — from the same chain the web log uses. */
async function derivedFor(vehicleIds: string[]): Promise<Map<string, Derived>> {
  const out = new Map<string, Derived>();
  for (const vid of new Set(vehicleIds)) {
    const log = await loadLog(vid);
    for (const d of log) out.set(d.id, { distanceTicks: d.distanceTicks, economyTicksPerUnit: null });
    for (const g of fillGroups(log)) {
      const closing = out.get(g.closedBy.id);
      if (closing && g.economyTicksPerUnit !== null) closing.economyTicksPerUnit = g.economyTicksPerUnit;
    }
  }
  return out;
}

export async function apiEntriesFor(rows: Entry[]): Promise<ApiEntry[]> {
  const live = rows.filter((r) => !r.deletedAt);
  const derived = live.length ? await derivedFor(live.map((r) => r.vehicleId)) : new Map<string, Derived>();
  return rows.map((r) => toApiEntry(r, derived.get(r.id)));
}

/**
 * Entries changed after `since`, deleted ones included as tombstones.
 * `serverTime` is taken before the read and set a few seconds back, so a
 * write committing during the read is picked up next time; the overlap can
 * return a row twice across syncs, which an upsert by id absorbs.
 */
export async function entriesChangedSince(since: Date | null, vehicleId?: string): Promise<{ entries: ApiEntry[]; serverTime: string }> {
  const serverTime = new Date(Date.now() - SYNC_OVERLAP_MS);
  const where = and(
    since ? gt(entries.updatedAt, since) : undefined,
    vehicleId ? eq(entries.vehicleId, vehicleId) : undefined,
    // A first sync has no use for rows that are already gone.
    since ? undefined : isNull(entries.deletedAt),
  );
  const rows = await db.select().from(entries).where(where).orderBy(asc(entries.updatedAt));
  return { entries: await apiEntriesFor(rows), serverTime: serverTime.toISOString() };
}

export const SYNC_OVERLAP_MS = 5_000;
