# Interactive library

Small stand-alone pages (globe, India map, heart, molecules, PhET simulations) that the Content Library
offers as items of kind `INTERACTIVE`. Each one lives on our public file store, not inside the app, because it
runs scripts. `ContentLibraryDeliveryService` puts a page into a chapter as an HTML slide holding a frame.

    npm i --ignore-scripts --no-save three@0.187.0 esbuild@0.21.5
    node build.mjs      # writes dist/<activity>/
    ./upload.sh         # publishes dist/ under content-library/interactive/v1/

Rules for a page: no outside requests, no storage (it runs in a locked-down frame), works by touch from 360 px
wide, always shows its credit, and sends `vacademy:complete` with the score when its quiz ends.

## Sources and licences

| Page | Source | Licence |
| --- | --- | --- |
| globe | NASA Blue Marble picture; Natural Earth 10m countries, India edition | public domain |
| india | DataMeet states; Natural Earth rivers | CC BY 4.0; public domain |
| heart | Z-Anatomy / BodyParts3D, only the heart, simplified | CC BY-SA 4.0 |
| molecules | PubChem 3D conformers | U.S. government data |
| phet | PhET simulations, not kept in this repository | CC BY 4.0 for versions before 2026-03-29 |

- **Z-Anatomy**: copies taken from 2027 on are non-commercial; ours was taken on 2026-12-16. Its kidney and inner
  ear are already non-commercial: do not use them.
- **PhET**: only versions published before 2026-03-29. Keep the PhET logo in view and the exact credit line. Remove
  the `cloudflareinsights` tag that the saved copy has; the page opens simulations with `yotta=false`, which switches
  their usage reporting off. Put each one at `dist/phet/<name>/sim.html`.
  Every file must also carry a Content-Security-Policy tag that blocks all outside contact (older versions try to reach
  Google and PhET). `node build.mjs` empties `dist/`, so copy the simulations in again before `./upload.sh`.
- **India**: boundaries must follow the Survey of India. Check Jammu and Kashmir, Ladakh and Arunachal Pradesh after
  any change to `tools/build_maps.py`.
