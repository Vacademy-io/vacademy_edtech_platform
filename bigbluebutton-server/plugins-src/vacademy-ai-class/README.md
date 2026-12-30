# vacademy-ai-class (BBB HTML5 plugin)

The AI teacher inside a Vacademy Meet class (BBB 3.0). Two kinds, chosen per class
(`bbb_config.ai_class`):

- `TEACHER`: a person teaches. The AI teacher is a side panel: learners ask her in writing and
  answer quick questions; the teacher sees what she could not answer, puts questions, and calls her.
- `AI`: she gives the class over the meeting's main part. Staff can take over: the page then goes to
  the side panel, for everyone, because BBB draws no whiteboard under a plugin's main-area content.

The plugin holds no class logic. It shows one page of the learner app (`/ai-class-meet`) and:

1. reads its pass from the join link (`userdata-vacademy_ai_class`, `_mode`, `_url`), made by
   admin_core (`BbbAiClassTokenService`) and checked by ai_service. The pass is behind the `#`, so
   it is in no request, and the learner app takes it out of the address before any other script runs;
2. keeps ONE iframe on `document.body`, laid over the place BBB gives it (`src/frame.ts`). BBB
   rebuilds that place whenever a panel closes; an iframe inside it would leave the class each time;
3. follows what the page says of itself (`src/plan.ts`): where it belongs (`aside`), what needs this person
   now (`wanted`: brought into view once for each name), how much waits (a badge when closed), and when
   there is nothing to show;
4. tells the page whether it can be seen and where (nothing counts as read behind a closed panel), and, for
   staff and whoever presents, whether their own microphone is on and whether they share their screen;
5. clears up behind her: BBB keeps a pile of what has the main part, and a plugin somebody MINIMISED stays on
   top of it after its item is taken away (the middle is then empty until a reload). So she is opened again just
   before she leaves, and `Leftover` looks once more a second later.

The page's side of the messages is `frontend-learner-dashboard-app/src/lib/ai-class/meeting.ts`:
change both together.

**Re-check after every BBB upgrade**: opening the panel, the badge, the phone button, a shared screen
over the main part, the whiteboard back when the page leaves it (also for somebody who had minimised her, also
with a shared screen in between), and "Lock viewers" (in an `AI` class
learners' microphones are locked: whoever takes over unlocks them there, and learners join the audio again).

```bash
npm ci --ignore-scripts   # never run dependency install scripts on this machine
npm test
npm run typecheck
npm run build             # → ../../plugins/vacademy-ai-class/{manifest.json,VacademyAiClass.js}
```

Commit the built output and bump `version` in package.json on every change. **Install it on every
meeting server (`install-recording-hook.sh` step 8b copies `plugins/*`) before switching it on for an
institute** (platform setting `tutor.class.meeting.institutes`, a JSON list).
Off for everybody: `bbb.plugins.ai-class.enabled=false` in admin_core.
