# vacademy-camera-background (BBB HTML5 plugin)

A fixed camera background for every teacher and student of an institute in Vacademy Meet
(BBB 3.0). The institute uploads one image in Settings → Live Class; from then on:

1. admin_core creates each class with `clientSettingsOverrideJsonUrl`, which makes that image
   the only background BBB lists and turns uploads off (`BbbCameraBackgroundService`).
2. admin_core adds this plugin and `userdata-vacademy_camera_bg=1` to the join URL.
3. This plugin picks the image whenever BBB's camera screen opens and hides None, Blur,
   upload and removal (`src/enforce.ts`).

Only BBB's own buttons are used (by `data-test` name). **Re-check after every BBB upgrade**:
if the names change, nothing is picked or hidden and the camera works as stock.

The background is applied on each person's own device before the video is sent, so it shows
live and in the recording. BBB does not support virtual backgrounds on iPhone/Safari; those
users keep their normal camera. The lock hides the controls; it is not tamper-proof.

A camera that shows black must not trap anyone: on the camera screen the note carries "Camera black or not working? Turn this background off", which unlocks the picker for the rest of the class. The plugin also fetches the image the way BBB does when the class opens and unlocks automatically if that fails on the device (blocked network, missing CORS headers). Since 0.3.0 it also selects None then (and on a camera screen that is already open), so the camera is never left on an image that did not load.

The image address in the settings file points at admin_core (`.../meeting/bbb-camera-image/{institute}/{version}/board.jpg`), not the CDN, so a school network that blocks the CDN host still gets it. Switch off with `bbb.plugins.camera-background.serve-image=false` (back to the CDN address).

```bash
npm ci --ignore-scripts   # never run dependency install scripts on this machine
npm test
npm run typecheck
npm run build             # → ../../plugins/vacademy-camera-background/{manifest.json,VacademyCameraBackground.js}
```

Commit the built output and bump `version` in package.json on every change. Install it on
every meeting server before an institute sets a background (`install-recording-hook.sh`
step 8b copies `plugins/*`).
