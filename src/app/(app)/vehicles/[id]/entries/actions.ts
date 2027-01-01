"use server";

import { revalidatePath } from "next/cache";
import { redirect } from "next/navigation";
import { requireUser } from "@/lib/auth";
import { restoreDeletedEntry, softDeleteEntry, writeEntry } from "@/lib/entries";

export interface EntryState {
  error?: string;
}

const text = (f: FormData, k: string) => String(f.get(k) ?? "").trim();

/** Create or, with an `id`, update an entry — with its parts, receipts and the reminders it took care of. */
export async function saveEntry(_prev: EntryState, form: FormData): Promise<EntryState> {
  const user = await requireUser();
  const vehicleId = text(form, "vehicleId");
  const id = text(form, "id") || null;

  // Parts arrive as parallel lists; a row with no name is an empty repeater slot.
  const numbers = form.getAll("partNumber").map(String);
  const qtys = form.getAll("partQty").map(String);
  const unitCosts = form.getAll("partCost").map(String);
  const parts = form.getAll("partName").map((name, i) => ({
    name: String(name),
    partNumber: numbers[i] ?? null,
    qty: qtys[i] ?? null,
    unitCost: unitCosts[i] ?? null,
  }));

  const result = await writeEntry(
    {
      vehicleId,
      categoryId: text(form, "categoryId"),
      occurredOn: text(form, "occurredOn"),
      reading: text(form, "reading"),
      description: text(form, "description"),
      vendor: text(form, "vendor"),
      notes: text(form, "notes"),
      fuelQty: text(form, "fuelQty"),
      pricePerUnit: text(form, "pricePerUnit"),
      cost: text(form, "cost"),
      isPartialFill: form.get("isPartialFill") === "on",
      odometerReset: form.get("odometerReset") === "on",
      parts,
      reminderIds: form.getAll("reminderId").map(String),
      // The box only renders on a phone's estimated reading; unticking it clears the flag.
      ...(form.has("readingEstimatedShown") && { readingEstimated: form.get("readingEstimated") === "on" }),
    },
    id ? { kind: "id", id } : { kind: "new" },
    user.id,
  );
  if (!result.ok) return { error: result.error };
  const entryId = result.entryId;

  const file = form.get("file");
  if (file instanceof File && file.size > 0) {
    const { saveUpload } = await import("@/lib/uploads");
    const saved = await saveUpload(file, { entryId });
    if ("error" in saved) {
      revalidatePath("/", "layout");
      return { error: `The entry was saved, but not the file: ${saved.error}` };
    }
  }

  revalidatePath("/", "layout");
  redirect(`/vehicles/${vehicleId}/entries`);
}

/** A soft delete: the log hides it, and the banner offers it back. */
export async function deleteEntry(form: FormData): Promise<void> {
  await requireUser();
  const id = text(form, "id");
  const vehicleId = text(form, "vehicleId");
  await softDeleteEntry(id, vehicleId);
  revalidatePath("/", "layout");
  redirect(`/vehicles/${vehicleId}/entries?deleted=${id}`);
}

export async function restoreEntry(form: FormData): Promise<void> {
  await requireUser();
  const id = text(form, "id");
  const vehicleId = text(form, "vehicleId");
  await restoreDeletedEntry(id, vehicleId);
  revalidatePath("/", "layout");
  redirect(`/vehicles/${vehicleId}/entries`);
}

export async function removeEntryAttachment(form: FormData): Promise<void> {
  await requireUser();
  const { removeAttachment } = await import("@/lib/uploads");
  await removeAttachment(text(form, "attachmentId"));
  revalidatePath("/", "layout");
}
