import { describe, expect, it } from "vitest";
import { sourceLabel, tripTimes } from "../src/lib/trip-text";

describe("trip text", () => {
  it("shows start and end, and the day when a trip runs past midnight", () => {
    const at = (h: number, m: number, d = 30) => new Date(2026, 11, d, h, m);
    expect(tripTimes(at(8, 2), at(8, 41))).toBe("08:02–08:41");
    expect(tripTimes(at(23, 50), at(0, 20, 31))).toBe("23:50–Dec 31 00:20");
    expect(tripTimes(null, null)).toBeNull();
  });

  it("names the phone and where the distance came from", () => {
    expect(sourceLabel("android", "GPS")).toBe("Phone · GPS");
    expect(sourceLabel("android", "CAR")).toBe("Phone · car");
    expect(sourceLabel(null, null)).toBeNull();
  });
});
