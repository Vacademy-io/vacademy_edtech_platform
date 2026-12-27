/**
 * The recording of a class, as the server gives it (`GET /classes/{id}/replay`), and what is heard and seen at
 * each moment of it. No React and no browser here.
 *
 * It is not a film: it is every event the class sent to all screens, the AI teacher's lines as sound files, and the
 * voices, cameras and shared screens of the people who spoke. All times are the server's, in ms.
 */
import type { ClassBroadcastEvent, ClassJoin, SnapshotEvent } from "../protocol";

export type RecordedEvent = (ClassBroadcastEvent | (SnapshotEvent & { t: number })) & { voice?: string | null };

export type ClipKind = "speaker_voice" | "guest_voice" | "camera" | "screen";

export interface ReplayClip {
  kind: ClipKind;
  from_ms: number;
  to_ms: number;
  url: string;
  mime: string;
}

export interface ReplayChapter {
  at_ms: number;
  title: string;
  /** Who takes it: null = the AI teacher, else the name of the member of staff. */
  who: string | null;
}

export type ClassRecording =
  | { state: "none"; class: ClassJoin["class"] }
  | {
      state: "ready";
      class: ClassJoin["class"];
      from_ms: number;
      to_ms: number;
      events: RecordedEvent[];
      /** Where the sound of a line is, by the `voice` of its `say` event. */
      voices: Record<string, string>;
      clips: ReplayClip[];
      chapters: ReplayChapter[];
      /** Pictures the recording server is still finishing. */
      making: number;
    };

export type ReadyRecording = Extract<ClassRecording, { state: "ready" }>;

export type Lane = "teacher" | "speaker" | "guest" | "camera" | "screen";
export const LANES: readonly Lane[] = ["teacher", "speaker", "guest", "camera", "screen"];

export interface Piece {
  from: number;
  to: number;
  url: string;
}
export type MediaPlan = Record<Lane, Piece[]>;

const LANE_OF: Record<ClipKind, Lane> = { speaker_voice: "speaker", guest_voice: "guest", camera: "camera", screen: "screen" };
/** About how fast she speaks: how long the last line may take. */
const CHARS_A_SECOND = 12;

/** Somebody took over from the AI teacher, or the class stopped: her line was cut off there. */
const cutsHerOff = (e: RecordedEvent): boolean => e.type === "control" && Boolean(e.speaker || e.ending || e.handover);

export function mediaPlan({ events, voices, clips }: Pick<ReadyRecording, "events" | "voices" | "clips">): MediaPlan {
  const plan: MediaPlan = { teacher: [], speaker: [], guest: [], camera: [], screen: [] };
  let saying: Piece | null = null;
  for (const e of events) {
    if (saying && (e.type === "say" || cutsHerOff(e))) {
      saying.to = Math.min(saying.to, e.t);
      saying = null;
    }
    if (e.type !== "say") continue;
    const url = e.voice ? voices[e.voice] : undefined;
    // `to` is only a limit: a line that is shorter simply ends.
    if (url) plan.teacher.push((saying = { from: e.t, to: e.t + 4_000 + (e.text.length / CHARS_A_SECOND) * 2_000, url }));
  }
  for (const c of clips) plan[LANE_OF[c.kind]]?.push({ from: c.from_ms, to: c.to_ms, url: c.url });
  for (const lane of LANES) plan[lane].sort((a, b) => a.from - b.from);
  return plan;
}

/** The place in `pieces` of the last one that began by `at`; -1 = none did. */
export function placeAt(pieces: readonly Piece[], at: number): number {
  let low = 0;
  let high = pieces.length;
  while (low < high) {
    const mid = (low + high) >> 1;
    if ((pieces[mid] as Piece).from <= at) low = mid + 1;
    else high = mid;
  }
  return low - 1;
}

/** When the recording is over: the last event, or the end of the teacher's goodbye. */
export function endOf({ events, to_ms }: Pick<ReadyRecording, "events" | "to_ms">): number {
  const last = events.filter((e) => e.type === "say").at(-1);
  // Ended by staff in the middle of a line: nothing was said after it.
  const cut = last && events.slice(events.indexOf(last) + 1).some((e) => cutsHerOff(e) || e.type === "ended");
  return last?.type === "say" && !cut ? Math.max(to_ms, last.t + (last.text.length / CHARS_A_SECOND) * 1_000) : to_ms;
}

/** The chapter a moment belongs to; -1 before the first. */
export const chapterAt = (chapters: readonly ReplayChapter[], at: number): number => chapters.filter((c) => c.at_ms <= at).length - 1;
