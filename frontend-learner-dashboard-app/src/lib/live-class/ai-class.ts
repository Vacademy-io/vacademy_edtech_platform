import { AI_CLASS_LINK_TYPE } from "@/lib/ai-class/protocol";

/**
 * True if a live session is an AI class: the AI teacher gives it, inside the app.
 *
 * It has no meeting link and is not a BBB room. It is always opened with
 * `openAiClass`, never in a new tab.
 */
export function isAiClassSession(linkType?: string | null): boolean {
  return linkType === AI_CLASS_LINK_TYPE;
}

/** The doors of an AI class open this long before it starts (the server decides; this is only for showing Join). */
export const AI_CLASS_DOORS_MINUTES = 10;

/** The doors are open, or have been: Join may be offered. */
export function aiClassDoorsOpen(startsAt: Date, now: Date = new Date()): boolean {
  return now.getTime() >= startsAt.getTime() - AI_CLASS_DOORS_MINUTES * 60_000;
}

/** Minimal shape of TanStack's navigate, so callers can pass their own. */
type NavigateLike = (opts: { to: string; search: Record<string, unknown> }) => unknown;

/**
 * Go to the class. The screen there explains itself at any time (too early,
 * open, over) and marks attendance once the learner is let in, so callers
 * neither check the time nor mark attendance.
 */
export function openAiClass(navigate: unknown, session: { schedule_id: string; session_id: string }): void {
  (navigate as NavigateLike)({
    to: "/study-library/live-class/ai-class",
    search: { scheduleId: session.schedule_id, sessionId: session.session_id },
  });
}
