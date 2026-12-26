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
| vlabs | Virtual Labs, Ministry of Education, Government of India: github.com/virtual-labs (`tools/build_vlabs.mjs`), not kept in this repository | AGPL 3.0, checked per experiment |
| phet | PhET simulations, not kept in this repository | CC BY 4.0 for versions before 2026-03-29 |

- **Z-Anatomy**: copies taken from 2027 on are non-commercial; ours was taken on 2026-12-16. Its kidney and inner
  ear are already non-commercial: do not use them.
- **Virtual Labs**: see below for what we change. Every page links to its source and to this folder, as the AGPL asks.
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

## Virtual Labs: what we change

Each experiment is built from its own repository, `https://github.com/virtual-labs/exp-...`, whose address is on the page.
The aim, theory, steps and quizzes are shown in our layout (`src/vlab.js`). The simulation runs as published, except that:

- `src/vlab-helper.js` is loaded first. It stands in for what a locked-down lesson frame lacks: storage, pop-up messages, forms, reading data files.
- visitor counting, comment boxes and `polyfill.io` are taken out, and a Content-Security-Policy tag blocks all outside contact except YouTube films.
- libraries and fonts from other sites are served from our own copy under `_lib/`; files named with the wrong capitals are found anyway.
- Highcharts, CanvasJS and Google Charts are not carried: `src/vlab-charts.js` is our own chart drawer that answers the same calls.
- experiments made in Flash play in [Ruffle](https://ruffle.rs) (MIT / Apache 2.0), kept under `_lib/ruffle`.

Left out: experiments without the licence file, and those that need Java, a server, or a paid library (Syncfusion, Kendo, amCharts, FusionCharts).

    NODE_PATH=... node tools/build_vlabs.mjs <projects> <list.json> dist/vlabs <cache> items.json

## Robotics

Three simulators, each with our own page around it. All activities are in `src/*-tasks.mjs`; every challenge was solved once by a program before it went live.

| Pages | Simulator | Licence | What we change |
|---|---|---|---|
| `robots/index.html?task=` | [Gears](https://github.com/QuirkyCort/gears) by A Posteriori, commit `e21aae93` | GPL 3.0 | `tools/build_robots.mjs`: one page per task, our strip, floors and starter robot, plain messages, no outside requests. `src/robots.js`, `src/robots.css` and `src/robot-tasks.mjs` are GPL 3.0 as well. |
| `arm/index.html?task=` | [Rocksi](https://github.com/ndahn/Rocksi) by Nikolas Dahn and Lukas Greipel | MIT | `tools/build_arm.mjs` replaces its page with `src/arm.js`; its arm, movement and blocks stay. |
| `microbit/index.html?task=` | [MicroPython micro:bit simulator](https://github.com/microbit-foundation/micropython-microbit-v2-simulator) v0.2.0 | MIT | Nothing in the simulator; `src/microbit.js` is our page, the activities are ours. |

- Gears scenery: Kay Lousberg, Quaternius, Kenney (CC0); crates by Texasfunk101 (CC BY 3.0); football field by Nuno Tavares (CC BY-SA 2.5). Its floors without a licence are replaced by our own (`tools/draw_robot_floors.py`). Its lessons, and the FLL, WRO and paintball worlds, are not carried.
- Arm models: Franka Emika and Rethink Robotics (Apache 2.0), Niryo (GPL 3.0), Robotiq grippers (BSD). Their licence files are served beside the models; `tools/shrink_arm_models.py` makes the meshes small.
- The editor on the micro:bit pages is Ace (BSD).

How to build each one is written at the top of its file in `tools/`.
