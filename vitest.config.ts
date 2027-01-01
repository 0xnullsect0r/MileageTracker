import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    alias: {
      "@/": fileURLToPath(new URL("./src/", import.meta.url)),
      // Throws outside a React Server Component build; tests import server modules directly.
      "server-only": fileURLToPath(new URL("./tests/support/empty.ts", import.meta.url)),
    },
  },
  test: {
    exclude: ["**/node_modules/**", ".claude/**", "e2e/**"],
    // The API tests boot an in-process Postgres (PGlite) and run the migrations.
    testTimeout: 30_000,
    hookTimeout: 60_000,
  },
});
