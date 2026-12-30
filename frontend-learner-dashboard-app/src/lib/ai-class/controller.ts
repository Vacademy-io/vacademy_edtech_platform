/**
 * What an AI class screen is written against: one object with everything to
 * show and everything a learner can do. The real one comes from the hook
 * `useAiClass`; a recording can provide another (no room, no network), so
 * nothing here mentions React, LiveKit or axios.
 *
 * Every function is safe to call at any time (it does nothing when it makes no
 * sense) and keeps its identity between renders.
 */
import type { ClassState } from "./class-state";
import type {
  AnswerMode, ClassCallKind, ClassCameraRule, ClassDoorState, ClassReaction, ClassRefusalDetail, ClassRole, QuestionNow, ClassSummary,
} from "./protocol";
import type { ListenProblem } from "./listener";
import type { ClassPhoto } from "./photos";
import type { Publishing } from "./room";

/** Where this visit stands. */
export type ClassStage =
  /** Asking the server about the class. */
  | "loading"
  /** Too early: see `door.opensAtMs`. It moves to `ready` by itself. */
  | "waiting"
  /** The doors are open: show "Join class". */
  | "ready"
  /** The learner tapped Join and the pass is being fetched. */
  | "joining"
  /** In the class: `state` tells the rest, `connection` how the line is. */
  | "in"
  /** The class is over: `state.ended`, `state.report` and `reportStatus`. */
  | "over"
  /** Not possible for this person or this class: `refusal` says why. */
  | "refused"
  /** The server could not be asked: offer `retry`. */
  | "error"
  /** This learner left. */
  | "left";

export type ClassConnection = "idle" | "connecting" | "connected" | "reconnecting" | "lost";

/** Something the learner can act on. Cleared by `join` / `retry`. */
export type ClassProblem =
  /** `error`: the class could not be asked for. `ready`: Join did not work. Both: try again. */
  | "unreachable"
  /** Gave up reconnecting (`connection` is `lost`): offer `retry`. */
  | "lost"
  /** The same person opened this class somewhere else, which took this seat over. `retry` takes it back. */
  | "elsewhere";

/** The class before and after coming in. Some of it is only known once the class has a lesson. */
export interface ClassDetails {
  title: string;
  teacherName: string | null;
  /** Picture of the teacher (a media file id). */
  teacherAvatarFileId: string | null;
  language: string | null;
  minutes: number | null;
  startsAtMs: number | null;
  /** The class is kept to be watched again: everyone who comes in is told. */
  recorded: boolean;
  /** It is over, and can be watched again now. */
  replay: boolean;
  /** What the class asks of the learners' own cameras. */
  camera: ClassCameraRule;
  /** Learners see the names of who is in the class. */
  showNames: boolean;
  /** Set up to be led by a person (`state.led` says who leads it now). */
  led?: boolean;
  /** Nothing was prepared for it: a person teaches, and the AI teacher helps with questions. */
  bare?: boolean;
}

/**
 * The class is given inside a meeting (Vacademy Meet): people speak, show themselves and share their screens
 * there, and this screen has none of that. As the meeting tells it, for this person.
 */
export interface ClassMeeting {
  /** Their microphone is on in the meeting. */
  mic: boolean;
  /** They share their screen in the meeting: everyone may see what is on it. */
  sharing: boolean;
  /** This page is in view there now, not behind a closed panel. */
  visible: boolean;
  /** It lies over the meeting's main part, where a shared screen or the whiteboard would be. */
  main: boolean;
  /** The meeting put it over a phone's whole screen, the whiteboard included: this person did not ask for it. */
  lent: boolean;
  /** On a phone held sideways it lies over all of the meeting, its way to close a panel too: the page has one of its own. */
  closable: boolean;
  /** Their hand is up there, raised with the meeting's own button. Null = it does not tell: this page has the button. */
  hand: boolean | null;
  /** The colour behind the meeting's pictures and whiteboard, when it is a dark one: the page has the same. */
  backdrop: string | null;
}

export interface ClassDoor {
  state: ClassDoorState;
  /** Server times. */
  opensAtMs: number | null;
  startsAtMs: number | null;
  closesAtMs: number | null;
}

/**
 * The report over HTTP (`state.report` / `state.ended` are filled from it).
 * none = not asked for; missing = this person was not in the class.
 */
export type ReportStatus = "none" | "loading" | "ready" | "missing" | "error";

/**
 * The teacher's drawn face.
 * none = this class or this device has none; loading = on its way;
 * drawn = on screen; failed = given up. Show the teacher's PICTURE unless
 * `drawn` (her voice plays either way).
 */
export type ClassFaceStatus = "none" | "loading" | "drawn" | "failed";

export interface ClassFaceView {
  status: ClassFaceStatus;
  /**
   * Put the face into this element, which must have a size (it fills it); null
   * to take it out. Mount it as soon as `status` is `loading`: the face is only
   * made once it has a place with a size. It can move to another element at
   * any time.
   */
  mount(container: HTMLElement | null): void;
}

/** The microphone can be offered: the class has begun (the server takes no recording before) and voice answers are left. */
export const canSpeak = (controller: Pick<AiClassController, "voiceLeft" | "state">): boolean =>
  controller.voiceLeft && controller.state.snapshotSeen && controller.state.phase !== "lobby" && controller.state.phase !== "ended";

/** Whoever runs the class or looks in on it: not one of its learners. */
export const isStaff = ({ role, state }: Pick<AiClassController, "role" | "state">): boolean =>
  role === "staff" || role === "assistant" || state.staff;

/** In a meeting this page may be behind a closed panel, where it keeps its place and size: nothing on it is seen then. */
export const inView = ({ meeting }: Pick<AiClassController, "meeting">): boolean => !meeting || meeting.visible;

/** The picture of the assistant who is speaking to the room (`state.speaker`). */
export interface ClassSpeakerView {
  /** There is a picture to show right now (they chose to be seen, and it has arrived). */
  video: boolean;
  /** Put the picture into this element (it fills it); null to take it out. */
  mount(container: HTMLElement | null): void;
  /** They are sharing their screen, and it has arrived. */
  screen: boolean;
  /** Put their shared screen into this element (shown whole); null to take it out. */
  mountScreen(container: HTMLElement | null): void;
}

/**
 * The learners as an assistant sees them, in a class that asks for cameras: a small photo of each, a new
 * one every so often, and one of them live at a time. Who is there and how active they are is in
 * `state.roster`. Learners are told of it before they come in, and the one who is seen live is told then.
 */
export interface ClassWall {
  /** This class has it. */
  available: boolean;
  /** It is on this person's screen: photos are only taken while it is on somebody's. */
  open: boolean;
  setOpen(open: boolean): void;
  /** The newest photo of this learner; null = none yet. */
  photo(identity: string): ClassPhoto | null;
  /** Called when that photo changes; returns the way to stop it. */
  onPhoto(identity: string, listener: () => void): () => void;
  /** The learner whose camera was opened; `on` once their picture has arrived. */
  look: { identity: string; name: string; on: boolean } | null;
  /** Why the last look came to nothing, or ended by itself: left | camera_off | no_answer | failed | again. */
  problem: { name: string; reason: string } | null;
  /** Open this learner's camera, in place of the one that is open; null = close it. */
  lookAt(identity: string | null): void;
  /** Put the live picture into this element (shown whole); null to take it out. */
  mount(container: HTMLElement | null): void;
}

/**
 * What an assistant can do: staff who run the class with the AI teacher
 * (`state.assistant`). For everyone else every function does nothing.
 */
export interface ClassAssist {
  /** none = the AI teacher has the room; asking = taking it; mine = this person is speaking to the class. */
  floor: "none" | "asking" | "mine";
  /** This device's microphone, camera and screen, as they are being sent. `problem`: the browser would not give one. */
  publishing: Publishing;
  /**
   * Why the last try to speak to the class came to nothing, until the next try:
   * mic = the browser gave no microphone; no_answer = the class did not answer in time.
   */
  problem: "mic" | "no_answer" | null;
  /** Begin the class now (in the lobby). */
  start(): void;
  pause(): void;
  resume(): void;
  /** End the class for everyone. */
  end(): void;
  /** Speak to the class in place of the AI teacher. Call it from a tap (the browser asks for the microphone). */
  takeFloor(camera: boolean): Promise<void>;
  /** Switch this person's camera on or off while speaking. */
  setCamera(on: boolean): Promise<void>;
  /**
   * Share this person's screen with the class while speaking, or stop. Call it from a tap (the browser asks
   * what to share). Everyone sees it in the board's place.
   */
  setScreen(on: boolean): Promise<void>;
  /** Hand the room back to the AI teacher. */
  giveBack(): void;
  /** Leave out the rest of the explanation being given (and its question). */
  skip(): void;
  /** Have the explanation being given said once more. */
  repeat(): void;
  /**
   * The lesson goes on from this topic (its place in the outline), or from this step of it (its `i`):
   * at once, or when this person hands back.
   */
  goTo(topic: number, step?: number): void;
  /** This person leads the class from here (`state.led`): the AI teacher stops, and only comes when called. */
  lead(): void;
  /**
   * Call the AI teacher, in a class a person leads. Whoever is live goes on until she is ready, is off
   * while she does it, and live again when she is done (`comesBack`).
   */
  call(what: ClassCallKind, topic?: number, step?: number): void;
  /** Stop what she was called for. */
  stopCall(): void;
  /** This person was live and goes live again by themselves once the AI teacher is done (only in a class a person leads). */
  comesBack: boolean;
  setComesBack(on: boolean): void;
  /** While speaking to the class: give this learner (`state.roster`, `state.desk.hands`) a turn to speak aloud. */
  letSpeak(identity: string): void;
  /** End the turn that is on (`state.guest`). */
  stopSpeak(): void;
  /** Let this learner in without the camera the class asks for. */
  excuseCamera(identity: string): void;
  /** This doubt was answered aloud by the assistant. */
  answerDoubt(doubtId: string): void;
  /** Take a doubt off the room's list. */
  removeDoubt(doubtId: string): void;
  /**
   * Write to whoever asked (and to those who voted for it): an answer, a draft, or the right one in place of the AI
   * teacher's. `whom` it is for: "all" of them, or the "one" who said "still not clear", alone. Left out: the one learner
   * who has asked it, and it comes back when there are more by then. Whether it arrived shows in `state.answers.items` or
   * `state.desk.taken`; a refusal names the question (`state.controlNote.doubtId`).
   */
  replyDoubt(doubtId: string, text: string, whom?: "all" | "one"): void;
  /** Send these answers the AI teacher prepared, as they are: the ones this person has on their screen. */
  sendDrafts(doubtIds: string[]): void;
  /** This person takes care of a learner's private message (`care` in `state.desk.doubts`). */
  takeCare(doubtId: string): void;
  /** How learners' questions are answered in writing, from now on (`state.answers.mode`). */
  setAnswers(mode: AnswerMode): void;
  /** Put a question to the whole class now. */
  askNow(question: QuestionNow): void;
  /**
   * Listening to this person while they teach. `on`: while they are live, what they say is turned into text:
   * suggestions are made from it (`state.suggestions`), and the AI teacher can answer learners in writing on
   * what they taught. Kept for this class on this device. `available` is false where the device cannot do it.
   */
  suggest: { available: boolean; on: boolean; problem: ListenProblem | null };
  setSuggest(on: boolean): void;
  /** Give the class this suggestion now. */
  pickSuggestion(id: string): void;
  dropSuggestion(id: string): void;
  /** Where this person sees their own camera; null to take it out. */
  mountOwn(container: HTMLElement | null): void;
  wall: ClassWall;
}

/** This learner's own turn to speak aloud to the class, given by the assistant. */
export interface ClassOwnTurn {
  /** none; asked = they may turn their microphone on; opening = the browser is asked for it; live = everyone hears them. */
  status: "none" | "asked" | "opening" | "live";
  /** The browser gave no microphone. */
  problem: boolean;
  /** Turn the microphone on. Call it from a tap. */
  accept(): Promise<void>;
  /** Finished, or would rather not. */
  finish(): void;
}

const nothing = (): void => undefined;
export const NO_TURN: ClassOwnTurn = { status: "none", problem: false, accept: async () => undefined, finish: nothing };

/** For a screen with no room behind it (a recording): nobody is speaking, and nothing can be run. */
export const NO_SPEAKER_VIEW: ClassSpeakerView = { video: false, mount: nothing, screen: false, mountScreen: nothing };
export const NO_WALL: ClassWall = {
  available: false, open: false, setOpen: nothing, photo: () => null, onPhoto: () => nothing, look: null, problem: null, lookAt: nothing, mount: nothing,
};
export const NO_ASSIST: ClassAssist = {
  floor: "none", publishing: { mic: false, camera: false, screen: false, problem: null }, problem: null,
  start: nothing, pause: nothing, resume: nothing, end: nothing, takeFloor: async () => undefined,
  setCamera: async () => undefined, setScreen: async () => undefined, giveBack: nothing, skip: nothing, repeat: nothing, goTo: nothing, lead: nothing, call: nothing, stopCall: nothing,
  comesBack: false, setComesBack: nothing, letSpeak: nothing, stopSpeak: nothing, excuseCamera: nothing, answerDoubt: nothing,
  suggest: { available: false, on: false, problem: null }, setSuggest: nothing, pickSuggestion: nothing, dropSuggestion: nothing,
  removeDoubt: nothing, replyDoubt: nothing, sendDrafts: nothing, takeCare: nothing, setAnswers: nothing, askNow: nothing, mountOwn: nothing, wall: NO_WALL,
};

/** How the line is: weak = this person's own; speaker = that of whoever of the staff is speaking to the class. */
export type ClassSignal = "good" | "weak" | "speaker";

export interface AiClassController {
  stage: ClassStage;
  connection: ClassConnection;
  problem: ClassProblem | null;
  /** Why this is not possible; `message` is the server's own sentence, when it sent one. */
  refusal: ClassRefusalDetail | null;
  door: ClassDoor | null;
  details: ClassDetails | null;
  role: ClassRole | null;
  /** This person's name as the class knows it. Known after joining. */
  myName: string | null;
  /** Null or absent = the class has a screen of its own. */
  meeting?: ClassMeeting | null;
  /** An assistant of the class sees this learner's camera live now. */
  seen: boolean;
  /** The class itself, see `class-state.ts`. */
  state: ClassState;
  reportStatus: ReportStatus;
  /** The whole class as it went, once it is over. Only for staff; `missing` when there is nothing to tell. */
  summary: ClassSummary | null;
  summaryStatus: ReportStatus;
  /** The line, once it has been weak for some seconds. */
  signal: ClassSignal;
  /** What this device says reaches the class now: false while the line is down, or while the class changes server. */
  heard: boolean;
  /** The sound this device is sending to the class right now (for a level meter); null when it sends none. */
  ownSound(): MediaStreamTrack | null;
  /** The browser will not play sound before a tap: offer `unblockSound`. */
  soundBlocked: boolean;
  /**
   * false once the server has said this learner's voice answers for this class are used up: offer typing
   * only. (Before the class begins the server takes no recording either: see `canSpeak`.)
   */
  voiceLeft: boolean;
  /** The teacher's voice is heard right now. */
  teacherSpeaking: boolean;
  face: ClassFaceView;
  speakerView: ClassSpeakerView;
  assist: ClassAssist;
  ownTurn: ClassOwnTurn;

  /** The server's clock now, for countdowns against any `…Ms` time of the class. Not a render value: read it on a timer. */
  serverNow(): number;

  /** Come in. Call it straight from the tap: the same tap unlocks sound. */
  join(): Promise<void>;
  /** Ask or connect again, after `error`, `refused`, `lost`, or a report that could not be fetched. */
  retry(): void;
  /** Answer the open question. Its progress is in `state.question.answer`. */
  answer(answer: { choice: number } | { text: string; spoken?: boolean }): void;
  /**
   * Ask the teacher something (up to 240 characters). Its progress is in `state.doubts`: `outgoing`, then `own`.
   * `about`: written under this private message of theirs, for the same people only (`privately` in `state.doubts`).
   * It goes until the class has it. One at a time: a new one takes the place of one that has not arrived.
   */
  askDoubt(text: string, spoken?: boolean, about?: string): void;
  /** Send one that did not arrive once more (the `ref` of `outgoing` or `aside` in `state.doubts`). */
  tryAgain(ref: string): void;
  /** What was written to this learner about this question of theirs, or that this one (`ref`) did not arrive, has been on their screen. */
  readAnswer(id: string): void;
  /** They are done with it: it is not shown any more. */
  closeAnswer(doubtId: string): void;
  /** Show what was told them in private a while ago (`folded` in `state.doubts.own`). It folds again by itself. */
  openPrivate(): void;
  /** They are writing under it: it stays open. `empty` = what they wrote is all gone again. */
  keepPrivate(empty: boolean): void;
  /** The answer is still not clear (`more` in `state.doubts.own`): the AI teacher explains it once more, after that a person does. */
  askAgain(doubtId: string): void;
  upvote(doubtId: string): void;
  setHand(up: boolean): void;
  /** What this learner asks when it is their turn (`state.floor.mine`). Once per turn. */
  sayOnFloor(text: string): void;
  /**
   * This learner's own camera as it is open on their screen (null = shut); `ask` = they have none, and ask
   * to be let in without it. A class that asks for no camera is told nothing, and sees nothing of it.
   */
  tellCamera(camera: MediaStream | null, ask: boolean): void;
  /** At most one a second is sent. */
  react(emoji: ClassReaction): void;
  /**
   * A recording (at most 30 seconds) as text. Nothing is sent to the class. Rejects with an Error whose
   * `sentence` (string | null) is the server's own plain sentence, to be shown as it is: no words were
   * heard, voice is busy, the voice answers of this class are used up, the class has not begun.
   */
  transcribe(recording: Blob): Promise<string>;
  /** Call it from a tap. */
  unblockSound(): Promise<void>;
  leave(): void;
}
