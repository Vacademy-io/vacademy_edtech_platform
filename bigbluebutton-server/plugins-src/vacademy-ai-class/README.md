# vacademy-ai-class (BBB HTML5 plugin)

The AI teacher inside a Vacademy Meet class (BBB 3.0). Two kinds, chosen per class
(`bbb_config.ai_class`):

- `TEACHER`: a person teaches. The AI teacher is a side panel: learners ask her in writing and
  answer quick questions; the teacher sees what she could not answer, puts questions, and calls her.
  While they have called her she has the meeting's main part (the page says `staged`), and gives it back
  when she is done; she stays in the class after the lesson, to be asked and called again.
- `AI`: she gives the class over the meeting's main part. Staff can take over: the page then goes to
  the side panel, for everyone, because BBB draws no whiteboard under a plugin's main-area content.

**For learners a class of hers looks like a class of any teacher** (the owner's wish, 30 Dec 2026): a camera
tile with a name on it, a plain whiteboard, the meeting's own colour behind them, the meeting's own button to
raise a hand. The one difference is a small "AI" after her name. In the meeting's menu learners read "Ask a
question", and "Class summary" once the class is over; only staff read "AI teacher" (`wording` in `src/plan.ts`).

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
5. in a class of hers, tells the page whether this learner's hand is up in the meeting (`hand`), and takes it down
   when she calls them (the page says `lower`). Where BBB cannot tell or change it, `hand` is null and the page
   shows a button of its own;
6. clears up behind her: BBB keeps a pile of what has the main part, and a plugin somebody MINIMISED stays on
   top of it after its item is taken away (the middle is then empty until a reload). So she is opened again just
   before she leaves, and `Leftover` looks once more a second later;
7. beside a person's class, keeps her out of the way of whatever else has the main part: a shared screen, a
   camera shared like one, a video, pinned notes, another plugin's page (`taken` in `src/plan.ts`: read from BBB's
   pile, and from the screens that are shared for somebody who has just come in). She goes on at the side then, in
   view, with the way to stop her, and is back over the main part when it is free. The same where BBB gives the
   main part no room (`roomy`): she is looked at 1.5 s after she arrives there, and if she has none she is at
   the side for that person from then on, until their window changes size;
8. leaves a learner's panel as they had it: open as she was called, it is open again when she is done (BBB closes
   a panel whose entry goes, and her entry goes while she has the main part).

The page's side of the messages is `frontend-learner-dashboard-app/src/lib/ai-class/meeting.ts`:
change both together. In short:

| From | Word | Meaning |
|---|---|---|
| page | `stage`, `aside`, `wanted`, `waiting`, `done` | how it stands; `done`: what a phone's screen was given to it for is over |
| page | `close` | they pressed the page's own way back |
| page | `lower` | she has called this learner: their hand goes down |
| meeting | `visible`, `main` | can it be seen, and is it in the main part |
| meeting | `mic`, `sharing` | staff and presenters only |
| meeting | `lent` | the meeting put it over a phone's whole screen, not they |
| meeting | `closable` | it lies over BBB's own way to close it (a phone held sideways) |
| meeting | `hand` | this learner's hand; null = the page has to have a button for it |
| meeting | `backdrop` | the colour of BBB's stage behind the main part |

What BBB does that the code leans on (seen in 3.0.44; the live server has 3.0.39):

- a side panel is a fifth of the window (70 to 800 px); on a phone held upright (`max-width: 40em`) it has the whole
  screen; on one held **sideways** it is a sliver, so there the page lies over everything but the side menu and has
  its own "Back to the meeting";
- layers: a side panel 2 (phone 11), the main part 5, BBB's menus 999, its windows 1000. The page is always one above
  the part it stands in (`partOf`), never above menus and windows;
- `sidekickOptionsContainer.close()` closes the menu **and** the panel. A panel opens only as its entry first appears
  with `open: true`: opening it again is a new entry;
- opening a panel also opens BBB's side menu, and when an entry vanishes BBB closes only the panel: the menu stays, and
  on a phone held upright it fills the screen. So the plugin notes whether the menu was already open
  (`USER_LIST_IS_OPEN`; BBB says nothing about a menu that was never open, so closed is the default) and folds it away
  again if it was opened for her (`folds` in `src/plan.ts`). A menu the person opened is theirs and stays;
- the round button on phones is hidden while BBB's menu or chat fills the screen;
- `PRESENTATION_FOCUS` hides the cameras, `VIDEO_FOCUS` (the live server's default) hides the whiteboard on a phone
  held sideways. On a computer `VIDEO_FOCUS` makes the main part a box under the open side panel, as wide as that
  panel and without any width when none is open: called there she would not be seen at all (point 7). Every class
  she is in is made with `CUSTOM_LAYOUT` (`BbbMeetingLayout.forAiTeacher` in admin_core), but people can still
  pick or push another layout in the meeting;
- what has the main part comes as `CURRENT_ELEMENT`, the lowest first. BBB sends it with every change, but answers
  a plugin that asks later with the pile as it was when the meeting opened. So it is listened to from the plugin's
  start (`InMeeting`), and never asked for at the moment it is needed;
- a screen, a camera shared like a screen, a video and pinned notes all take the main part from a plugin: BBB then
  draws nothing of hers there (and no way to stop her).

**Re-check after every BBB upgrade**: opening the panel, the badge, the phone button, a shared screen
over the main part, the same with a shared video, pinned notes and a camera shared like a screen, a call in "Focus
on video", a learner's open panel after a call, the whiteboard back when the page leaves it (also for somebody who
had minimised her, also with a shared screen in between), the side menu gone again after a takeover and left alone if the person had opened it, a hand raised with BBB's button and lowered by her, a phone held sideways, and "Lock viewers" (in an `AI` class
learners' microphones are locked: whoever takes over unlocks them there, and learners join the audio again).

```bash
npm ci --ignore-scripts   # never run dependency install scripts on this machine
npm test
npm run typecheck
npm run build             # → ../../plugins/vacademy-ai-class/{manifest.json,VacademyAiClass.js}
```

Commit the built output and bump `version` in package.json on every change. **Install it on every
meeting server (`install-recording-hook.sh` step 8b copies `plugins/*`; that script also restarts FreeSWITCH and the
SFU, so never run it while classes are on: copying the folder alone needs no restart) before switching it on for an
institute** (platform setting `tutor.class.meeting.institutes`, a JSON list).
Off for everybody: `bbb.plugins.ai-class.enabled=false` in admin_core.
