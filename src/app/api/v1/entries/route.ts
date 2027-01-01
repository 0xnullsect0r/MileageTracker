import { z } from "zod";
import { apiError, json, withApiUser } from "@/lib/api";
import { entriesChangedSince } from "@/lib/entries";

export const dynamic = "force-dynamic";

/**
 * Entries changed after `since` (tombstones included: `deletedAt` set) plus
 * `serverTime` to send as the next `since`. Without `since`: every live entry.
 */
export const GET = withApiUser(async (req) => {
  const url = new URL(req.url);
  const sinceRaw = url.searchParams.get("since");
  const vehicleId = url.searchParams.get("vehicleId") || undefined;
  let since: Date | null = null;
  if (sinceRaw) {
    since = new Date(sinceRaw);
    if (Number.isNaN(since.getTime())) return apiError(400, "since: not an ISO 8601 time.");
  }
  if (vehicleId && !z.uuid().safeParse(vehicleId).success) return apiError(400, "vehicleId: not a uuid.");
  return json(await entriesChangedSince(since, vehicleId));
});
