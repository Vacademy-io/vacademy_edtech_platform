# Interactive library

Small stand-alone pages (globe, maps, 3D models, simulations, coding games and projects) that the Content Library
offers as items of kind `INTERACTIVE`. Each one lives on our public file store, not inside the app, because it
runs scripts. `ContentLibraryDeliveryService` puts a page into a chapter as an HTML slide holding a frame.

    npm i --ignore-scripts --no-save three@0.187.0 esbuild@0.21.5
    node build.mjs      # writes dist/<activity>/
    ./upload.sh         # publishes dist/ under content-library/interactive/v1/

Data files are packed as scripts (`<file>.js`, read with `loadJson`, `loadBytes` or `loadPicture`). Never `fetch` a file: the
CDN sometimes leaves out the CORS header, and the page then fails inside a lesson but works when opened by itself.

Rules for a page: no outside requests, no storage (it runs in a locked-down frame), works by touch from 360 px
wide, always shows its credit, and sends `vacademy:complete` with the score when its quiz ends.

## Sources and licences

| Page | Source | Licence |
| --- | --- | --- |
| globe | NASA Blue Marble picture; Natural Earth 10m countries, India edition | public domain |
| india | DataMeet states; Natural Earth rivers | CC BY 4.0; public domain |
| heart | Z-Anatomy / BodyParts3D, only the heart, simplified | CC BY-SA 4.0 |
| body | Z-Anatomy / BodyParts3D (`tools/export_body.py`); kidneys from BodyParts3D only; plant cell, animal cell and DNA are our own (`src/made.js`) | CC BY-SA 4.0; ours |
| label | Wikimedia Commons diagrams; author and licence of each one are in `tools/build_labels.py` and shown under the picture | public domain, CC BY, CC BY-SA |
| label (maps) | the india and world data above; places in `src/maps.js` | as above |
| table | PubChem periodic table | U.S. government data |
| molecules | PubChem 3D conformers | U.S. government data |
| blocks | Blockly Games, the published packages (`tools/prepare_blockly.py`), not kept in this repository | Apache 2.0 |
| projects | Raspberry Pi Foundation coding projects (`tools/build_projects.mjs`, then `tools/shrink_pictures.py`), not kept in this repository | CC BY-SA 4.0, checked per project |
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

## Adding more

- **Body model**: add its parts to `tools/body_parts.py`, export, put the `.glb` in `assets/`, describe it in `src/bodies.js`,
  list it in `build.mjs`. Opens as `body/index.html?model=<name>`.
- **Labelled diagram**: render it (`tools/render_diagrams.py`), find its printed words (`tools/ocr.swift`, macOS), name them in
  `tools/build_labels.py`. Opens as `label/index.html?set=<name>`.
- **Map set**: add places to `src/maps.js` and run `tools/check_maps.mjs`, which prints the state each place falls in.

- **Coding game**: `blocks/index.html?game=<name>`. Languages are the unpacked packages of the `offline` branch (en, hi, bn).
- **Coding project**: add its name to the pick list and rebuild. Opens as `projects/<name>/index.html`. Projects that need a
  sensor kit, a camera or Unity are left out. The coding itself happens in Scratch or the Raspberry Pi code editor, in a new tab.

None of these needs an app release: upload the pages, then import the library items.
