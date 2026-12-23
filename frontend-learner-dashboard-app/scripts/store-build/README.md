# Store build — the web bundle inside an App Store app

Every iOS app (and every Mac App Store package) must be built from a **store build** of the web
bundle, never from the plain `pnpm build`.

```bash
VITE_STORE_APP_ID=com.example.app pnpm build          # → dist/, checked
CAP_APP_ID=com.example.app CAP_APP_NAME="Example" npx cap copy ios
node scripts/store-build/verify-store-build.mjs path/to/App.ipa com.example.app   # any .ipa / .app / dir
```

`scripts/ios-brand/register-ios-app.sh … web` does the first two steps, and `archive` runs the
check on the archived app before it exports the .ipa.

## Why

App Review scans the binary. A white-label iOS app was rejected in December 2026 under **Guideline
2.5.19 (hidden features)**: the bundle had card payment and checkout code for every gateway, plus
the bundle ids, names and logos of every other white-label app, and the native asset catalog
had 14 other brands' splash images. Hiding that UI on iOS at runtime (`src/utils/ios-iap-compliance.ts`)
does not help: the code itself must not be in the binary.

## What a store build changes

| | plain build | store build |
|---|---|---|
| Payment gateways (Stripe, Razorpay, Cashfree, Eway, storefront checkout) | full | replaced by inert stand-ins (`stripModules`, `stubPackages`) |
| Gateway script URLs left in other files | as written | rewritten to `about:blank` |
| `flavor.config.ts` | every app | only this app's entry |
| Brand logos / splashes in `public/` | all | only this app's (`brandPublicFiles`) |
| `.well-known/`, `_headers`, `_routes.json` | copied | removed |
| OTA updates | on | on, unless the app sets `otaOffInAppleStoreBuild` in `flavor.config.ts` (then off in the store build only; its Android build keeps OTA). The shared OTA bundle brings all of the above back after review, so new store apps should set it |
| `capacitor.config.json` appId / appName | default brand | this app (`CAP_APP_ID`, `CAP_APP_NAME`) |

Every app that does not set the new flags behaves exactly as before: web, Android, desktop and
OTA builds never run the plugin, and existing apps keep OTA.

For a Mac App Store package, the build script can also write the brand into
`electron/electron-flavor.json` (`appId`, `appName`, `iconBase`) and `"webOta": false`; the
package config then leaves out `build/src/flavors.js` and other brands' icons
(see `electron/build-mas-cbspd.sh` and `electron/electron-builder.cbspd-mas.json`).

On the native side, each brand's splash lives in `ios/App/App/BrandAssets/<Key>.xcassets`,
bundled only by that brand's target (`scripts/ios-brand/lib/split_brand_assets.rb`; the brand
tool runs it after adding a target).

## When the build fails

The plugin checks `dist/` after every store build and fails on any payment host, gateway SDK call,
other app's bundle id or other brand's file. Do not loosen the patterns. Instead:

- **New payment code** → add the file to `stripModules` in `store-build.config.mjs`, or move the
  gateway part into its own file and list that (see `course-details/-services/stripe-card.ts`).
- **New brand file in `public/`** → add it to `brandPublicFiles` with its brand's `appName`.
- **A literal bundle id in code** → read it from `flavor.config.ts` (e.g. `otaDisabled`) instead.

Warnings (other organisations' names in copy) do not fail the build, but clear them when you can.

The result of the last store build is in `node_modules/.store-build-result.json`.
