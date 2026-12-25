/**
 * What a developer, or an AI tool, needs to build a page for a Simulation slide. Copied as
 * one text, so it stays in English in every language. The message shapes are the ones the
 * learner app and staff preview use; keep the three in step.
 */
export const SIMULATION_PAGE_GUIDE = `How to build a page for a Vacademy Simulation slide

1. One file
- Make one .html file of at most 20 MB. Smaller is better: a page over 5 MB opens slowly on phones.
- Keep everything inside the file: styles, scripts, fonts, pictures and sound (use data: addresses).
  The page runs in a frame that has no origin of its own. Cookies, localStorage and sessionStorage
  throw an error there, and loading files from other sites often fails.
- Put <meta charset="utf-8"> first inside <head>.
- Fit the page to the frame and make it work on a phone with touch.

2. Describe the page
Put this block inside <head>. Only "format" is required.

<script type="application/json" id="vacademy-simulation">
{
  "format": 1,
  "name": "Night at bed 4",
  "version": "1.0.0",
  "summary": "What the learner does, in one or two sentences.",
  "minutes": 25,
  "parts": [
    { "id": "S01", "label": "1. The handover" },
    { "id": "S02", "label": "2. Another night" }
  ],
  "blocks": ["look", "say", "decide", "step"]
}
</script>

- A part is one story, case or level. Up to 50. Each id is unique, up to 80 characters, and never
  changes. Leave "parts" out when the page is one single run.
- "version" uses letters, digits, dot, dash and underscore. Change it with every new file.
- "blocks" lists the kinds of step the page uses: look, say, decide, point, amount, step, control.
- Learners can read this file. Do not put anything secret in it.

3. Talk to the player
The page is inside the player when window.name === 'vacademy-simulation'. Anywhere else, run as free
practice.

Say the page is ready:
  parent.postMessage({ type: 'vacademy:sim:hello', format: 1 }, '*')

The player answers, and sends a new message whenever the numbers change:
  { type: 'vacademy:sim:config', format: 1, preview: false, mode: 'ASSESSMENT',
    parts: { S01: { left: 1 }, S02: { left: null } }, left: null }

- Accept it only when event.source === parent.
- mode is 'PRACTICE' or 'ASSESSMENT'. preview is true when staff try the page: the run never counts
  as a learner's attempt.
- left is the number of attempts the learner still has. null means no limit. With listed parts, read
  parts[id].left. Without parts, "parts" is null and the outer "left" counts.
- When left is 0, do not let that part start. In an assessment, say before a start that it uses one
  attempt, and do not restart a part by itself.

Close the player:
  parent.postMessage({ type: 'vacademy:sim:exit' }, '*')

4. Report what the learner does
Post each step as it happens, not all of them at the end. The player saves the steps for the teacher.
It sends them on in small batches, and at most 600 steps can wait to be sent: more than that in one
message are dropped.

  parent.postMessage({
    type: 'vacademy:sim',
    attempt: 'k3j9x2ab',             // made by the page: one run of one part
    version: '1.0.0',
    part: 'S01',                     // an id from "parts"
    partLabel: '1. The handover',
    events: [{
      n: 12,                         // order within the attempt, from 1, never repeated
      t: 48123,                      // milliseconds since the learner could act
      block: 'look',                 // look, say, decide, point, amount, step, control or system
      action: 'inspected',           // short and always the same for the same kind of step
      target: 'monitor',
      label: 'Looked at the monitor',
      value: { reading: 88 },        // the fact: words typed, choice made, amount set
      state: { minute: 14 },         // the situation at that moment
      mark: 'late'                   // optional: good, unsafe, late, missed or info
    }],
    end: { outcome: 'handover', label: 'Handed over at 07:00' }   // only when the attempt is over
  }, '*')

- Make a new attempt key for every run: 8 to 64 letters, digits, - or _. A learner can start at most
  30 attempts on one slide in 24 hours, so do not start a new one without the learner asking.
- Report the first step as soon as the learner starts. That is when the attempt is recorded. In an
  assessment the player covers the page from that first step until the server has taken the attempt,
  usually well under a second.
- Always send "end" when a part is over. A slide is complete when every listed part has been finished
  once, or after one finished run when no parts are listed.
- Use block 'system' for things the simulation does by itself.
- Keep "label" the same each time a step happens. Put what differs in "value".
- "value" and "state" can hold up to 2,000 characters each as JSON. One attempt can hold up to 3,000
  steps.
- The teacher's view of a whole class counts a step by its part, block, action and target, and shows
  no numbers. So put the result in the target as a word ('landing.on_pad', 'depth.too_deep'), give
  each target one fixed label (the same sentence every time), and put the numbers in "value".
- Where the learner steers something, report one step for each stretch, not one for each frame. Its
  "state" may carry the path as path_xzh: 'x,z,height;x,z,height;...' in metres. The teacher's
  record then draws the path, seen from above: +x to the right and +z towards the bottom, so a
  world whose north is -z is drawn with north up. The format is strict: 2 to 200 points, plain
  numbers with at most 6 digits before the point and 3 after (round them yourself: 0.1 m is
  enough), no spaces, no exponent form, no ';' at the end. The whole "state" must still fit in
  2,000 characters or it is dropped: about 30 points is plenty.
- Never put a learner's personal details in a step.
`;
