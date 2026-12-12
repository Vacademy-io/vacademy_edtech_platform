/**
 * When a visitor is asked for their name and phone number.
 *
 * globalSettings.freePreview.gate (Manage Pages → Course page):
 *   "second" (default)  the first lesson they open is open; another one asks
 *   "first"             every lesson asks
 *   "off"               never asks
 *
 * Asked once per browser and institute. This is lead capture, not access
 * control: what a visitor may see is decided by the server.
 */

export type FreePreviewGate = "second" | "first" | "off";

export const readGate = (globalSettings: unknown): FreePreviewGate => {
  const gate = (globalSettings as { freePreview?: { gate?: unknown } } | null | undefined)?.freePreview?.gate;
  return gate === "first" || gate === "off" ? gate : "second";
};

export interface OpenedLesson {
  id: string;
  title: string;
  url: string;
}

export interface VisitorState {
  /** Lessons opened in this browser, oldest first. */
  opened: OpenedLesson[];
  /** Set once the visitor has left their details. */
  lead?: { audienceId: string; mobileNumber: string };
}

const MAX_OPENED = 50;
const key = (instituteId: string) => `free-preview:${instituteId}`;

// Storage can be off (private mode): the state then lives for this page only.
const memory = new Map<string, VisitorState>();

export const readVisitor = (instituteId: string): VisitorState => {
  try {
    const raw = window.localStorage.getItem(key(instituteId));
    if (raw) {
      const v = JSON.parse(raw) as VisitorState;
      return { opened: Array.isArray(v?.opened) ? v.opened : [], lead: v?.lead?.audienceId ? v.lead : undefined };
    }
  } catch {
    /* fall through */
  }
  return memory.get(instituteId) ?? { opened: [] };
};

const write = (instituteId: string, state: VisitorState) => {
  memory.set(instituteId, state);
  try {
    window.localStorage.setItem(key(instituteId), JSON.stringify(state));
  } catch {
    /* kept in memory */
  }
};

export const needsDetails = (gate: FreePreviewGate, state: VisitorState, lessonId: string): boolean => {
  if (gate === "off" || state.lead) return false;
  if (gate === "first") return true;
  // A lesson already opened can be opened again without details.
  return state.opened.length > 0 && !state.opened.some((l) => l.id === lessonId);
};

/** Remembers an opened lesson. Returns false when it was already there. */
export const rememberOpened = (instituteId: string, lesson: OpenedLesson): boolean => {
  const state = readVisitor(instituteId);
  if (state.opened.some((l) => l.id === lesson.id)) return false;
  write(instituteId, { ...state, opened: [...state.opened, lesson].slice(-MAX_OPENED) });
  return true;
};

export const rememberLead = (instituteId: string, lead: NonNullable<VisitorState["lead"]>): void =>
  write(instituteId, { ...readVisitor(instituteId), lead });
