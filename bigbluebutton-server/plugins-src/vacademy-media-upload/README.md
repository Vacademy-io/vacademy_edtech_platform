# vacademy-media-upload (BBB HTML5 plugin)

Adds **Upload video or MP3** to the "Share an external video" popup in Vacademy Meet
(BBB 3.0). The file goes from the teacher's browser straight to storage, and its public
link is filled into BBB's own link box; sharing then works as for any pasted link. As
with every external video, it is **not part of the class recording**.

It also adds **Add blank whiteboard (30 pages)** to the presentation upload window, so a
teacher who has put up a file or picture can get a clean board back. `src/whiteboard.ts`
builds the blank PDF in the browser and uploads it through BBB's own window; it needs
`[data-test="confirmManagePresentation"]` and the `.pdf` file input (**re-check after
every BBB upgrade**). The same switch below turns both features off.

- Who sees it: users whose join URL carries `userdata-vacademy_media_upload`
  (moderators of enabled institutes).
- Switch: `bbb.plugins.media-upload.institute-ids` on admin_core: `*` (all institutes) by
  default; a comma list limits it; `off` or empty switches it off. The manifest is added
  when a meeting is created, so meetings already running are not changed when it is switched on.
- Backend: `BbbMediaUploadController` (`/meeting/bbb-media/init`, `/complete`),
  `BbbMediaUploadTokenService`.
- Limits: MP3 50 MB, MP4 200 MB.
- The SDK has no extension point in that popup, so `src/panel.ts` looks for
  `#video-modal-input`. **Re-check after every BBB upgrade**; if the id changes the
  button just does not appear.

```bash
npm ci --ignore-scripts   # never run dependency install scripts on this machine
npm test                  # file rules (node --test)
npm run typecheck
npm run build             # → ../../plugins/vacademy-media-upload/{manifest.json,VacademyMediaUpload.js}
```

Commit the built `plugins/vacademy-media-upload/` output, and bump `version` in
package.json on every change so browsers fetch the new bundle. The BBB start workflow
copies `bigbluebutton-server/` to each pool server and `install-recording-hook.sh`
(step 8b) installs it. Deploy the plugin to the servers **before** switching an
institute on.
