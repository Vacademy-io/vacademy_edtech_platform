/**
 * Every desktop white-label flavor, keyed by the `flavor` name the build scripts write
 * into electron-flavor.json. Read by setup.ts (window title, tray, icon) and
 * capacitor.config.ts (appId / appName).
 *
 * Both load this module ONLY when electron-flavor.json does not carry the brand itself.
 * A Mac App Store package writes its own appId / appName / iconBase there and leaves
 * this file out (electron-builder.cbspd-mas.json), so it names no other brand: App
 * Review rejects "branding and configuration for multiple unrelated organizations"
 * (Guideline 2.5.19). Every other build keeps resolving through this table as before.
 */
export interface DesktopFlavor {
  appId: string;
  appName: string;
  /** File name (no extension) of the window / tray icon in assets/. */
  iconBase: string;
}

export const desktopFlavors: Record<string, DesktopFlavor> = {
  ssdc: { appId: "io.vacademy.student.app", appName: "SSDC Horizon", iconBase: "ssdc_horizon" },
  shikshanation: { appId: "com.shikshanation.new.app", appName: "Shiksha Nation", iconBase: "shiksha_nation" },
  zoe: { appId: "com.zoeedtech.app", appName: "ZOE Online School", iconBase: "zoe" },
  cbspd: { appId: "com.cbspd.app", appName: "e-CBSPD", iconBase: "cbspd" },
  m1: { appId: "com.m1world.app", appName: "M1 World", iconBase: "m1" },
};

/** The flavor used when electron-flavor.json is missing or names an unknown flavor. */
export const DEFAULT_DESKTOP_FLAVOR = "ssdc";
