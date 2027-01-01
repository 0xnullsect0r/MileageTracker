import { json, withApiUser } from "@/lib/api";
import { latestReadingTicks, listVehicles } from "@/lib/data";

export const dynamic = "force-dynamic";

/** Active vehicles, with what a device needs to read and write readings. */
export const GET = withApiUser(async () => {
  const vs = await listVehicles();
  const out = await Promise.all(
    vs.map(async (v) => ({
      id: v.id,
      name: v.name,
      year: v.year,
      make: v.make,
      model: v.model,
      plate: v.plate,
      color: v.color,
      meterType: v.meterType,
      distanceUnit: v.distanceUnit,
      readingPrecision: v.readingPrecision,
      fuelUnit: v.fuelUnit,
      fuelType: v.fuelType,
      tankCapacity: v.tankCapacity,
      sortOrder: v.sortOrder,
      latestReadingTicks: await latestReadingTicks(v.id),
      updatedAt: v.updatedAt.toISOString(),
    })),
  );
  return json({ vehicles: out });
});
