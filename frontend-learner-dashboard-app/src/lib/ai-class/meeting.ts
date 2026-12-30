/**
 * An AI class given inside a meeting (Vacademy Meet). The class screen is a
 * page inside the meeting's window; people speak, show themselves and share
 * their screens in the meeting itself. The two talk by `postMessage`:
 *
 * - the page says how it stands (`MeetingNews`): nothing about anybody, so it
 *   does not matter who else could read it;
 * - the meeting says how it is there for this person: their microphone, their
 *   shared screen, and where and whether the page is in view (`ClassMeeting`).
 *   Only the window around the page is listened to.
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
   * What on this page needs this person now (a question to the class, the AI teacher speaking), under a name of its
   * own: a new name is a new thing, to be brought into view although they closed the page over the last one.
   */
  wanted: string | null;
  /** So many things wait to be read or answered. */
  waiting: number;
}

/** Until the meeting has said anything, nobody sees this page. */
const NOTHING_SAID: ClassMeeting = { mic: false, sharing: false, visible: false, main: false };
const WORDS = Object.keys(NOTHING_SAID) as (keyof ClassMeeting)[];

export interface MeetingLink {
  now(): ClassMeeting;
  subscribe(listener: () => void): () => void;
  tell(news: MeetingNews): void;
  /** This person's own microphone, for the AI teacher to listen to. Null when the browser gives none. */
  openMic(): Promise<MediaStreamTrack | null>;
}

const isWord = (data: unknown): data is Record<keyof ClassMeeting, unknown> =>
  typeof data === "object" && data !== null && (data as { from?: unknown }).from === FROM_MEETING;

/** The meeting around this page, listened to from `open` until what it returns is called. */
export function linkToMeeting(page: Window = window): MeetingLink & { open(): () => void } {
  let word = NOTHING_SAID;
  const listeners = new Set<() => void>();
  const around = page.parent !== page ? page.parent : null;
  let told = "";
  const hear = (event: MessageEvent) => {
    if (around === null || event.source !== around || !isWord(event.data)) return;
    const { data } = event;
    if (WORDS.every((key) => (data[key] === true) === word[key])) return;
    word = { mic: data.mic === true, sharing: data.sharing === true, visible: data.visible === true, main: data.main === true };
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
