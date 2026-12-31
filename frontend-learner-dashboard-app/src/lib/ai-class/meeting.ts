/**
 * An AI class given inside a meeting (Vacademy Meet). The class screen is a
 * page inside the meeting's window; people speak, show themselves and share
 * their screens in the meeting itself. The two talk by `postMessage`:
 *
 * - the page says how it stands (`MeetingNews`): nothing about anybody, so it
 *   does not matter who else could read it;
 * - the meeting says how it is there for this person: their microphone, their
 *   shared screen, their raised hand, and where and whether the page is in view
 *   (`ClassMeeting`). Only the window around the page is listened to.
 *
 * The other side is the BBB plugin `vacademy-ai-class`
 * (bigbluebutton-server/plugins-src/vacademy-ai-class): change both together.
 */
import type { ClassMeeting } from "./controller";
import { deviceChoice, micConstraints } from "./devices";

export const FROM_PAGE = "vacademy-ai-class";
export const FROM_MEETING = "vacademy-ai-class-meeting";

/** How this page stands, for the meeting around it. */
export interface MeetingNews {
  /** off = nothing to show here for this person (the meeting takes the page away). */
  stage: "loading" | "waiting" | "in" | "over" | "off";
  /**
   * It belongs beside the meeting now: a person has the class. While it lies over the meeting's main part nobody
   * sees the whiteboard, not even whoever is to teach on it.
   */
  aside: boolean;
  /**
   * Beside a class a person teaches: they called the AI teacher, and she is to have the meeting's main part for as long
   * as she is at it. The meeting may keep her at the side all the same (a shared screen would lie over her; an older
   * meeting does not know the word): the page goes by where it is (`ClassMeeting.main`).
   */
  staged: boolean;
  /**
   * What on this page needs this person now (a question to the class, the AI teacher speaking), under a name of its
   * own: a new name is a new thing, to be brought into view although they closed the page over the last one.
   */
  wanted: string | null;
  /** So many things wait to be read or answered. */
  waiting: number;
  /** What the meeting put this page over a phone's screen for (`lent`) is done: the screen goes back to the meeting. */
  done: boolean;
}

const yes = (said: unknown): boolean => said === true;

/** A colour as a browser writes it, and only one that white words can be read on. */
function dark(said: unknown): string | null {
  const parts = typeof said === "string" ? /^rgb\((\d{1,3}), (\d{1,3}), (\d{1,3})\)$/.exec(said) : null;
  if (!parts) return null;
  const [r = 255, g = 255, b = 255] = parts.slice(1).map(Number);
  return 0.2126 * r + 0.7152 * g + 0.0722 * b <= 64 ? `rgb(${r}, ${g}, ${b})` : null;
}

/** How each word of the meeting is read. Until it has said anything, nobody sees this page. */
const WORDS: { [Key in keyof ClassMeeting]: (said: unknown) => ClassMeeting[Key] } = {
  mic: yes, sharing: yes, visible: yes, main: yes, lent: yes, closable: yes, hand: (said) => (typeof said === "boolean" ? said : null), backdrop: dark,
};
const read = (said: Partial<Record<keyof ClassMeeting, unknown>>): ClassMeeting =>
  Object.fromEntries(Object.entries(WORDS).map(([key, as]) => [key, as(said[key as keyof ClassMeeting])])) as unknown as ClassMeeting;

export interface MeetingLink {
  now(): ClassMeeting;
  subscribe(listener: () => void): () => void;
  tell(news: MeetingNews): void;
  /** They want this page closed: only where the meeting left that to the page (`closable`). */
  close(): void;
  /** The AI teacher has called them: the hand they raised there goes down. */
  lowerHand(): void;
  /** This person's own microphone, for the AI teacher to listen to. Null when the browser gives none. */
  openMic(): Promise<MediaStreamTrack | null>;
}

const isWord = (data: unknown): data is Record<keyof ClassMeeting, unknown> =>
  typeof data === "object" && data !== null && (data as { from?: unknown }).from === FROM_MEETING;

/** The meeting around this page, listened to from `open` until what it returns is called. */
export function linkToMeeting(page: Window = window): MeetingLink & { open(): () => void } {
  let word = read({});
  const listeners = new Set<() => void>();
  const around = page.parent !== page ? page.parent : null;
  let told = "";
  const hear = (event: MessageEvent) => {
    if (around === null || event.source !== around || !isWord(event.data)) return;
    const next = read(event.data);
    if ((Object.keys(next) as (keyof ClassMeeting)[]).every((key) => next[key] === word[key])) return;
    word = next;
    listeners.forEach((listener) => listener());
  };
  return {
    now: () => word,
    subscribe: (listener) => {
      listeners.add(listener);
      return () => void listeners.delete(listener);
    },
    tell: (news) => {
      const said = JSON.stringify(news);
      if (said === told) return;
      told = said;
      around?.postMessage({ from: FROM_PAGE, ...news }, "*");
    },
    close: () => around?.postMessage({ from: FROM_PAGE, close: true }, "*"),
    lowerHand: () => around?.postMessage({ from: FROM_PAGE, lower: true }, "*"),
    openMic: async () => {
      try {
        const stream = await navigator.mediaDevices.getUserMedia({ audio: micConstraints(deviceChoice()) });
        return stream.getAudioTracks()[0] ?? null;
      } catch {
        return null;
      }
    },
    open: () => {
      page.addEventListener("message", hear);
      return () => page.removeEventListener("message", hear);
    },
  };
}
