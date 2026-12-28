import { defineConfig } from "vitest/config";
import path from "node:path";

export default defineConfig({
  resolve: { alias: { "@": path.resolve(__dirname) } },
  test: {
    include: ["**/*.test.ts"],
    exclude: ["node_modules/**", ".next/**"],
    // Inlined so that a test's mock of next/headers also applies inside the SDK.
    server: { deps: { inline: ["@auth0/nextjs-auth0"] } },
  },
});
