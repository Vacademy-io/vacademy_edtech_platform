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
import type { ClassDoorState, ClassReaction, ClassRefusalDetail } from "./protocol";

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

export interface AiClassController {
  stage: ClassStage;
  connection: ClassConnection;
  problem: ClassProblem | null;
  /** Why this is not possible; `message` is the server's own sentence, when it sent one. */
  refusal: ClassRefusalDetail | null;
  door: ClassDoor | null;
  details: ClassDetails | null;
  role: "staff" | "learner" | null;
  /** This person's name as the class knows it. Known after joining. */
  myName: string | null;
  /** The class itself, see `class-state.ts`. */
  state: ClassState;
  reportStatus: ReportStatus;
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

  /** The server's clock now, for countdowns against any `…Ms` time of the class. Not a render value: read it on a timer. */
  serverNow(): number;

  /** Come in. Call it straight from the tap: the same tap unlocks sound. */
  join(): Promise<void>;
  /** Ask or connect again, after `error`, `refused`, `lost`, or a report that could not be fetched. */
  retry(): void;
  /** Answer the open question. Its progress is in `state.question.answer`. */
  answer(answer: { choice: number } | { text: string; spoken?: boolean }): void;
  /** Ask the teacher something (up to 240 characters). Its progress is in `state.doubts.outgoing`. */
  askDoubt(text: string, spoken?: boolean): void;
  upvote(doubtId: string): void;
  setHand(up: boolean): void;
  /** What this learner asks when it is their turn (`state.floor.mine`). Once per turn. */
  sayOnFloor(text: string): void;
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
