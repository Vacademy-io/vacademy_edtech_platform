// vite.config.ts
import react from "@vitejs/plugin-react"
import { defineConfig } from "vite"
import { VitePWA } from "vite-plugin-pwa"
import tsconfigPaths from "vite-tsconfig-paths"
import tailwindcss from "@tailwindcss/vite"

export default defineConfig({
  server: {
    port: 3020, // Change this to your desired port
  },
  plugins: [
    tailwindcss(),
    react(),
    VitePWA({
      registerType: "autoUpdate",
      workbox: {
        // Page loads always go to the network. A cached index.html opened the OLD app on the
        // first visit after every deploy (new code only on the next visit), so a learner who
        // scanned the QR saw the previous screens. Hashed JS/CSS stay precached.
        navigateFallback: null,
        globPatterns: ["**/*.{js,css,ico,png,svg,woff,woff2}"],
        cleanupOutdatedCaches: true,
      },
    }),
    tsconfigPaths(),
  ],
})