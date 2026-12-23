/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_HIDE_MODE_CHANGE_BUTTON?: string;
  readonly VITE_CASHFREE_SANDBOX?: string;
  /** https origin of the YouTube embed bridge (functions/embed/[videoId].ts). */
  readonly VITE_YOUTUBE_BRIDGE_ORIGIN?: string;
  /** Admin dashboard origins allowed to drive the editor preview, comma
   *  separated (-utils/preview-bridge.ts). Unset = any parent frame. */
  readonly VITE_PREVIEW_ADMIN_ORIGINS?: string;
  /** Vacademy's own GA4 property for the public pages (lib/public-tracking.ts). Unset = off. */
  readonly VITE_GA4_MEASUREMENT_ID?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}

// Injected by Vite `define` from package.json — the embedded JS bundle version.
declare const __APP_VERSION__: string;

// Injected by Vite `define`. True only in a Mac App Store build.
declare const __MAC_APP_STORE__: boolean;

// Injected by Vite `define`. The white-label appId of an Electron build
// (e.g. "com.zoeedtech.app"); empty string on web and mobile.
declare const __ELECTRON_APP_ID__: string;

// Injected by Vite `define`. True in an Apple store build (VITE_STORE_APP_ID set):
// payment gateways and other brands are stripped (OTA: see otaOffInAppleStoreBuild).
declare const __STORE_BUILD__: boolean;

// Injected by Vite `define`. The bundle id a store build is for; empty otherwise.
declare const __STORE_APP_ID__: string;

// Injected by Vite `define`. The commit a Cloudflare build came from, otherwise
// the app version. Used to tag speed measurements.
declare const __APP_BUILD__: string;
