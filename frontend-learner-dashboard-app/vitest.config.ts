import { defineConfig } from "vitest/config";
import path from "node:path";

export default defineConfig({
    // Build-time flags from vite.config.ts, at their non-store values.
    define: {
        __STORE_BUILD__: "false",
        __STORE_APP_ID__: '""',
    },
    resolve: {
        alias: {
            "@": path.resolve(__dirname, "src"),
        },
    },
    test: {
        environment: "node",
        // .test.tsx files set their own DOM environment (`// @vitest-environment jsdom`).
        include: ["src/**/*.test.ts", "src/**/*.test.tsx"],
    },
});
