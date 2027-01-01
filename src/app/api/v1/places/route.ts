import { apiError, json, withApiUser } from "@/lib/api";
import { placesChangedSince } from "@/lib/places";

export const dynamic = "force-dynamic";

/**
 * Places changed after `since` (tombstones included: `deletedAt` set) plus
 * `serverTime` to send as the next `since`. Without `since`: every live place.
 */
export const GET = withApiUser(async (req) => {
  const sinceRaw = new URL(req.url).searchParams.get("since");
  let since: Date | null = null;
  if (sinceRaw) {
    since = new Date(sinceRaw);
    if (Number.isNaN(since.getTime())) return apiError(400, "since: not an ISO 8601 time.");
  }
  return json(await placesChangedSince(since));
});
