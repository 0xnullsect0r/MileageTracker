import { format } from "date-fns";

/**
 * How a phone-recorded trip is described on the web. Times are in the
 * server's timezone (TZ), like every other date the app shows.
 */
export function tripTimes(startedAt: Date | null, endedAt: Date | null): string | null {
  if (!startedAt && !endedAt) return null;
  const t = (d: Date) => format(d, "HH:mm");
  if (startedAt && endedAt) {
    const sameDay = format(startedAt, "yyyy-MM-dd") === format(endedAt, "yyyy-MM-dd");
    return `${t(startedAt)}–${sameDay ? t(endedAt) : format(endedAt, "MMM d HH:mm")}`;
  }
  return startedAt ? `from ${t(startedAt)}` : `until ${t(endedAt!)}`;
}

const DISTANCE_FROM: Record<string, string> = { CAR: "car", GPS: "GPS", MANUAL: "typed" };

/** "Phone · GPS": who recorded it, and where the distance came from. Null for web entries. */
export function sourceLabel(source: string | null, distanceSource: string | null): string | null {
  const from = source === "android" ? "Phone" : source ? source : null;
  const dist = distanceSource ? (DISTANCE_FROM[distanceSource] ?? distanceSource) : null;
  if (!from && !dist) return null;
  return [from, dist].filter(Boolean).join(" · ");
}
