import type { CapacitorConfig } from "@capacitor/cli";
import { readFileSync } from "fs";
import { join } from "path";

// Flavor is written to electron-flavor.json by the build script.
// Defaults to "ssdc" if the file doesn't exist. The flavors themselves are listed
// in src/flavors.ts; a store package writes its own appId / appName into the file
// and ships without that table (see src/flavors.ts).
let flavorFile: { flavor?: string; appId?: string; appName?: string } = {};
try {
  // __dirname is build/ after tsc compiles; electron-flavor.json is at project root
  flavorFile = JSON.parse(readFileSync(join(__dirname, "..", "electron-flavor.json"), "utf-8")) ?? {};
} catch {
  // File doesn't exist or is invalid — use default (ssdc)
}

let appId: string;
let appName: string;
if (flavorFile.appId && flavorFile.appName) {
  ({ appId, appName } = flavorFile as { appId: string; appName: string });
} else {
  // Loaded lazily so a package without src/flavors never requires it.
  // eslint-disable-next-line @typescript-eslint/no-var-requires
  const { desktopFlavors, DEFAULT_DESKTOP_FLAVOR } = require("./src/flavors") as typeof import("./src/flavors");
  const flavor = flavorFile.flavor && desktopFlavors[flavorFile.flavor] ? flavorFile.flavor : DEFAULT_DESKTOP_FLAVOR;
  ({ appId, appName } = desktopFlavors[flavor]);
}

const config: CapacitorConfig = {
  appId,
  appName,
  webDir: "dist",
  plugins: {
    PrivacyScreen: {
      enable: true,
      preventScreenshots: true,
    },
  },
};

export default config;
