import { revalidatePath } from "next/cache";
import { z } from "zod";
import { apiError, json, readJson, withApiUser } from "@/lib/api";
import { DISTANCE_SOURCES, apiEntriesFor, findByClientId, softDeleteEntry, writeEntry } from "@/lib/entries";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ clientId: string }> };

const money = z.union([z.number(), z.string()]).nullable().default(null);
const ticks = z.number().int().nonnegative().nullable().default(null);
const lat = z.number().min(-90).max(90).nullable().default(null);
const lng = z.number().min(-180).max(180).nullable().default(null);
const time = z.iso.datetime({ offset: true }).nullable().default(null);

/** The device's whole copy of an entry: omitted trip fields are stored as empty. */
const Body = z.object({
  vehicleId: z.uuid(),
  categoryId: z.uuid(),
  occurredOn: z.iso.date(),
  readingTicks: ticks,
  reading: z.string().nullable().optional(),
  description: z.string().max(2000).nullable().default(null),
  vendor: z.string().max(500).nullable().default(null),
  notes: z.string().max(10000).nullable().default(null),
  fuelQty: money,
  pricePerUnit: money,
  cost: money,
  isPartialFill: z.boolean().default(false),
  odometerReset: z.boolean().default(false),
  reminderIds: z.array(z.uuid()).default([]),
  startedAt: time,
  endedAt: time,
  startReadingTicks: ticks,
  distanceSource: z.enum(DISTANCE_SOURCES).nullable().default(null),
  gpsMeters: z.number().int().nonnegative().nullable().default(null),
  readingEstimated: z.boolean().default(false),
  source: z.string().max(40).default("android"),
  startLat: lat,
  startLng: lng,
  endLat: lat,
  endLng: lng,
  startPlaceId: z.uuid().nullable().default(null),
  endPlaceId: z.uuid().nullable().default(null),
  /** The server's updatedAt the device last saw. Omit on a first upload. */
  baseUpdatedAt: time,
});

const pgCode = (e: unknown): string | undefined => {
  for (let c: unknown = e; c && typeof c === "object"; c = (c as { cause?: unknown }).cause) {
    const code = (c as { code?: unknown }).code;
    if (typeof code === "string") return code;
  }
  return undefined;
};

async function clientIdOf(ctx: Ctx): Promise<string | null> {
  const { clientId } = await ctx.params;
  return z.uuid().safeParse(clientId).success ? clientId.toLowerCase() : null;
}

/**
 * Idempotent upsert by the device's clientId. Last write wins, except when
 * the server copy changed after the device's baseUpdatedAt (edited on the
 * web): then 409 with the server copy, which the device keeps.
 */
export const PUT = withApiUser<Ctx>(async (req, user, ctx) => {
  const clientId = await clientIdOf(ctx);
  if (!clientId) return apiError(400, "clientId: not a uuid.");
  const body = await readJson(req, Body);
  if ("response" in body) return body.response;
  const b = body.data;

  const existing = await findByClientId(clientId);
  if (existing && b.baseUpdatedAt && existing.updatedAt.getTime() > new Date(b.baseUpdatedAt).getTime()) {
    const [entry] = await apiEntriesFor([existing]);
    return apiError(409, "Edited on the web since your copy.", { code: "conflict", entry });
  }

  const input = {
    ...b,
    startedAt: b.startedAt ? new Date(b.startedAt) : null,
    startPlaceId: b.startPlaceId?.toLowerCase() ?? null,
    endPlaceId: b.endPlaceId?.toLowerCase() ?? null,
    endedAt: b.endedAt ? new Date(b.endedAt) : null,
  };
  const target = { kind: "client" as const, clientId, createdBy: user.id };

  let result;
  try {
    result = await writeEntry(input, target, user.id);
  } catch (e) {
    const code = pgCode(e);
    // Two retries of the same first upload racing: the loser updates instead.
    if (code === "23505") result = await writeEntry(input, target, user.id);
    else if (code === "23503") return apiError(400, "categoryId, reminderIds or a place id: not found.");
    else throw e;
  }
  if (!result.ok) return apiError(result.status, result.error);

  const stored = await findByClientId(clientId);
  const [entry] = await apiEntriesFor([stored!]);
  revalidatePath("/", "layout");
  return json({ entry });
});

/** Soft delete. Repeating it is fine (204 again); an unknown clientId is 404. */
export const DELETE = withApiUser<Ctx>(async (_req, _user, ctx) => {
  const clientId = await clientIdOf(ctx);
  if (!clientId) return apiError(400, "clientId: not a uuid.");
  const existing = await findByClientId(clientId);
  if (!existing) return apiError(404, "No such entry.");
  if (!existing.deletedAt) {
    await softDeleteEntry(existing.id);
    revalidatePath("/", "layout");
  }
  return new Response(null, { status: 204 });
});
