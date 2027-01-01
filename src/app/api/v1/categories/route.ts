import { asc, eq } from "drizzle-orm";
import { db } from "@/db";
import { categories } from "@/db/schema";
import { json, withApiUser } from "@/lib/api";

export const dynamic = "force-dynamic";

/** Every category not archived: global ones (vehicleId null) and per-vehicle ones. */
export const GET = withApiUser(async () => {
  const rows = await db.select().from(categories).where(eq(categories.isArchived, false)).orderBy(asc(categories.sortOrder));
  return json({
    categories: rows.map((c) => ({
      id: c.id,
      vehicleId: c.vehicleId,
      code: c.code,
      name: c.name,
      kind: c.kind,
      isBusiness: c.isBusiness,
      color: c.color,
      sortOrder: c.sortOrder,
      updatedAt: c.updatedAt.toISOString(),
    })),
  });
});
