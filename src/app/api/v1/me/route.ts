import { json, withApiUser } from "@/lib/api";

export const dynamic = "force-dynamic";

export const GET = withApiUser(async (_req, user) =>
  json({ id: user.id, email: user.email, name: user.name, role: user.role, largeText: user.largeText }),
);
