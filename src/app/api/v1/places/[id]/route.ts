import { revalidatePath } from "next/cache";
import { z } from "zod";
import { apiError, json, readJson, withApiUser } from "@/lib/api";
import { findPlace, softDeletePlace, toApiPlace, upsertPlace } from "@/lib/places";

export const dynamic = "force-dynamic";

type Ctx = { params: Promise<{ id: string }> };

const Body = z.object({
  name: z.string().trim().min(1).max(60),
  lat: z.number().min(-90).max(90),
  lng: z.number().min(-180).max(180),
  /** Null (or omitted) means the device's global default radius. */
  radiusM: z.number().int().min(25).max(2000).nullable().default(null),
});

async function idOf(ctx: Ctx): Promise<string | null> {
  const { id } = await ctx.params;
  return z.uuid().safeParse(id).success ? id.toLowerCase() : null;
}

/** Idempotent upsert by the device's id. Last write wins. */
export const PUT = withApiUser<Ctx>(async (req, user, ctx) => {
  const id = await idOf(ctx);
  if (!id) return apiError(400, "id: not a uuid.");
  const body = await readJson(req, Body);
  if ("response" in body) return body.response;
  const place = await upsertPlace(id, body.data, user.id);
  revalidatePath("/account");
  return json({ place: toApiPlace(place) });
});

/** Soft delete. Repeating it is fine (204 again); an unknown id is 404. */
export const DELETE = withApiUser<Ctx>(async (_req, _user, ctx) => {
  const id = await idOf(ctx);
  if (!id) return apiError(400, "id: not a uuid.");
  const existing = await findPlace(id);
  if (!existing) return apiError(404, "No such place.");
  if (!existing.deletedAt) {
    await softDeletePlace(id);
    revalidatePath("/account");
  }
  return new Response(null, { status: 204 });
});
