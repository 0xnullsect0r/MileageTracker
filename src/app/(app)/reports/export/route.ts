import { listVehicles, loadDocuments, loadLog, unitsOf } from "@/lib/data";
import { documentCostDay } from "@/lib/costs";
import { DOCUMENT_KIND_LABEL } from "@/lib/maintenance";
import { getSessionUser } from "@/lib/auth";
import { type Period, resolveRange } from "@/lib/reports";
import { formatReading, ticksToUnits } from "@/lib/units";

export const dynamic = "force-dynamic";

type Vehicle = Awaited<ReturnType<typeof listVehicles>>[number];

const HEADER = [
  "Date", "Reading", "Distance", "Category", "Business", "Description",
  "Vendor", "Price per unit", "Quantity", "Cost", "Needs review",
];

/**
 * Itemised CSV — the supporting schedule for the report.
 *
 * - `year` (default: current year) and `vehicle` (default: first vehicle)
 *   behave as they always have.
 * - `range=last-month` swaps the year for the previous calendar month.
 * - `from`/`to` (YYYY-MM-DD, inclusive) take precedence over both.
 * - `vehicle=all` exports every vehicle, with a leading Vehicle column so a
 *   tractor's hours are never read as a car's miles.
 */
export async function GET(req: Request) {
  if (!(await getSessionUser())) return new Response("Not signed in.", { status: 401 });

  const url = new URL(req.url);
  const p = url.searchParams;
  const period = resolveRange({ range: p.get("range"), year: p.get("year"), from: p.get("from"), to: p.get("to") });
  const vehicleId = p.get("vehicle");

  const all = await listVehicles();
  const everyVehicle = vehicleId === "all";
  const chosen = everyVehicle ? all : [all.find((v) => v.id === vehicleId) ?? all[0]].filter((v) => v !== undefined);
  if (chosen.length === 0) return new Response("No vehicle.", { status: 404 });

  const rows: string[][] = [];
  for (const vehicle of chosen) {
    for (const row of await vehicleRows(vehicle, period)) {
      rows.push(everyVehicle ? [vehicle.name, ...row] : row);
    }
  }
  const dateCol = everyVehicle ? 1 : 0;
  rows.sort((a, b) => a[dateCol]!.localeCompare(b[dateCol]!));

  const header = everyVehicle ? ["Vehicle", ...HEADER] : HEADER;
  const csv = [header, ...rows]
    .map((r) => r.map((cell) => escapeCsv(String(cell))).join(","))
    .join("\r\n");

  const name = everyVehicle ? "all-vehicles" : slug(chosen[0]!.name);
  return new Response(`\uFEFF${csv}`, {
    headers: {
      "content-type": "text/csv; charset=utf-8",
      "content-disposition": `attachment; filename="${name}-${period.suffix}.csv"`,
    },
  });
}

async function vehicleRows(vehicle: Vehicle, period: Period): Promise<string[][]> {
  const units = unitsOf(vehicle);
  const inPeriod = (day: string) => day >= period.from && day <= period.to;
  const log = (await loadLog(vehicle.id)).filter((e) => inPeriod(e.occurredOn));

  const body = log.map((e) => [
    e.occurredOn,
    e.readingTicks === null ? "" : formatReading(e.readingTicks, units, { grouped: false }),
    e.distanceTicks === null ? "" : String(ticksToUnits(e.distanceTicks, units)),
    e.category?.name ?? "",
    e.category?.isBusiness ? "yes" : "no",
    e.description ?? "",
    e.vendor ?? "",
    e.fuelPricePerUnit ?? "",
    e.fuelQty ?? "",
    e.cost ?? "",
    e.needsReview ? "yes" : "",
  ]);

  // Fees (registration, insurance…) from documents, on the day their period starts.
  const fees = (await loadDocuments(vehicle.id, true))
    .filter((d) => d.cost !== null)
    .map((d) => ({ d, day: documentCostDay({ startsOn: d.startsOn, expiresOn: d.expiresOn, createdOn: d.createdAt.toISOString().slice(0, 10), cost: null }) }))
    .filter(({ day }) => inPeriod(day))
    .map(({ d, day }) => [day, "", "", `Fee: ${DOCUMENT_KIND_LABEL[d.kind]}`, "no", d.title, d.provider ?? "", "", "", d.cost ?? "", ""]);

  return [...body, ...fees].map((r) => r.map(String));
}

/** Quote anything with a separator, quote or newline; double inner quotes. */
function escapeCsv(value: string): string {
  return /[",\r\n]/.test(value) ? `"${value.replace(/"/g, '""')}"` : value;
}

function slug(s: string): string {
  return s.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "") || "vehicle";
}
