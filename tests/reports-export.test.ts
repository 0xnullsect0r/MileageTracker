import { beforeAll, describe, expect, it, vi } from "vitest";
import { categories, entries, vehicles } from "../src/db/schema";

const h = vi.hoisted(() => ({ db: null as unknown }));

vi.mock("@/db", async () => {
  const { testDb } = await import("./support/pglite-db");
  const { db } = await testDb();
  h.db = db;
  return { db, sql: null, schema: await import("../src/db/schema") };
});
vi.mock("@/lib/auth", () => ({ getSessionUser: async () => ({ id: "u", role: "USER" }) }));

const route = await import("../src/app/(app)/reports/export/route");
type Db = typeof import("../src/db").db;
const db = () => h.db as Db;

let car: string;
let truck: string;

beforeAll(async () => {
  car = (await db().insert(vehicles).values({ name: "Marshal", sortOrder: 0 }).returning())[0]!.id;
  truck = (await db().insert(vehicles).values({ name: "Farm Truck", sortOrder: 1 }).returning())[0]!.id;
  const trip = (await db().insert(categories).values({ code: "B", name: "Business", kind: "TRIP", isBusiness: true }).returning())[0]!.id;
  await db().insert(entries).values([
    { vehicleId: car, categoryId: trip, occurredOn: "2025-06-01", readingTicks: 1_000_000, description: "June car" },
    { vehicleId: car, categoryId: trip, occurredOn: "2025-07-10", readingTicks: 1_010_000, description: "July car" },
    { vehicleId: truck, categoryId: trip, occurredOn: "2025-07-20", readingTicks: 5_000_000, description: "July truck" },
    { vehicleId: car, categoryId: trip, occurredOn: "2024-03-03", readingTicks: 900_000, description: "Last year" },
  ]);
});

async function get(query: string) {
  const res = await route.GET(new Request(`http://logbook.test/reports/export?${query}`));
  const text = (await res.text()).replace(/^﻿/, "");
  return { res, lines: text.split("\r\n"), filename: /filename="([^"]+)"/.exec(res.headers.get("content-disposition") ?? "")?.[1] };
}

describe("/reports/export", () => {
  it("keeps year and vehicle behaving as before", async () => {
    const { lines, filename } = await get(`year=2025&vehicle=${car}`);
    expect(filename).toBe("marshal-2025.csv");
    expect(lines[0]!.startsWith("Date,Reading")).toBe(true);
    expect(lines.slice(1).map((l) => l.split(",")[0])).toEqual(["2025-06-01", "2025-07-10"]);
  });

  it("falls back to the first vehicle when none is named", async () => {
    const { filename } = await get("year=2024");
    expect(filename).toBe("marshal-2024.csv");
  });

  it("exports an explicit month range", async () => {
    const { lines, filename } = await get(`from=2025-07-01&to=2025-07-31&vehicle=${car}`);
    expect(filename).toBe("marshal-2025-07-01_2025-07-31.csv");
    expect(lines).toHaveLength(2);
    expect(lines[1]).toContain("July car");
  });

  it("exports every vehicle with a leading Vehicle column, in date order", async () => {
    const { lines, filename } = await get("year=2025&vehicle=all");
    expect(filename).toBe("all-vehicles-2025.csv");
    expect(lines[0]!.startsWith("Vehicle,Date,Reading")).toBe(true);
    expect(lines.slice(1).map((l) => l.split(",").slice(0, 2).join(","))).toEqual([
      "Marshal,2025-06-01",
      "Marshal,2025-07-10",
      "Farm Truck,2025-07-20",
    ]);
  });

  it("names last month's file after the month", async () => {
    const { res, filename } = await get(`range=last-month&vehicle=${car}`);
    expect(res.status).toBe(200);
    expect(filename).toMatch(/^marshal-\d{4}-\d{2}\.csv$/);
  });
});
