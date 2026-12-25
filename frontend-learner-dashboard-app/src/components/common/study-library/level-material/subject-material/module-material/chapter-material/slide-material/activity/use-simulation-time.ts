import { useEffect } from "react";
import { Preferences } from "@capacitor/preferences";
import { v4 as uuidv4 } from "uuid";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { ADD_UPDATE_DOCUMENT_ACTIVITY } from "@/constants/urls";
import type { TrackingDataType } from "@/types/tracking-data-type";
import type { ActivityContextIds } from "./activity-api";

/** Nothing is written for a glance shorter than this. */
const MIN_ACTIVE_MS = 5_000;
const FIRST_SEND_MS = 30_000;
const SEND_EVERY_MS = 60_000;
const TICK_MS = 1_000;

async function learnerId(): Promise<string | null> {
  try {
    const { value } = await Preferences.get({ key: "StudentDetails" });
    const id = value ? (JSON.parse(value) as { user_id?: unknown }).user_id : null;
    return typeof id === "string" && id ? id : null;
  } catch {
    return null;
  }
}

/**
 * Time on a simulation. While the player is open this writes the document activity the HTML
 * slide viewer writes, so time reports and "continue learning" include simulations: one
 * activity for each time the player is opened, lasting as long as the tab was in view.
 *
 * It cannot complete the slide: it reports no pages read, only a start and an end, and the
 * server works out a document's percent from pages. Completion comes from finished attempts.
 *
 * It is sent straight to the server and not through the shared tracking store, because that
 * store refreshes the slide list after every send; under an open player the list is left alone.
 */
export function useSimulationTime(ids: ActivityContextIds): void {
  const { slideId, packageSessionId, chapterId, moduleId, subjectId } = ids;

  useEffect(() => {
    if (!slideId) return;
    const activityId = uuidv4();
    const startedAt = Date.now();
    let activeMs = 0;
    let sentMs = 0;
    let busy = false;

    const send = async () => {
      if (busy || activeMs < MIN_ACTIVE_MS || activeMs === sentMs) return;
      const upTo = activeMs;
      busy = true;
      try {
        const userId = await learnerId();
        if (!userId) return;
        const payload: TrackingDataType = {
          // The same id each time: the server extends the one activity.
          id: activityId,
          source_id: slideId,
          source_type: "DOCUMENT",
          user_id: userId,
          slide_id: slideId,
          start_time_in_millis: startedAt,
          // Time in view, not time since opening: a tab left in the background is not study.
          end_time_in_millis: startedAt + upTo,
          percentage_watched: 0,
          videos: null,
          // No pages: a page view is what completes a document, and this must not.
          documents: [],
          new_activity: true,
        };
        const query = new URLSearchParams({
          slideId,
          chapterId: chapterId ?? "",
          packageSessionId: packageSessionId ?? "",
          moduleId: moduleId ?? "",
          subjectId: subjectId ?? "",
        });
        await authenticatedAxiosInstance.post(`${ADD_UPDATE_DOCUMENT_ACTIVITY}?${query.toString()}`, payload);
        sentMs = upTo;
      } catch {
        // Time on a slide is a nicety: the next tick tries again, and playing is never held up.
      } finally {
        busy = false;
      }
    };

    const tick = window.setInterval(() => {
      if (document.visibilityState === "visible") activeMs += TICK_MS;
    }, TICK_MS);
    const first = window.setTimeout(() => void send(), FIRST_SEND_MS);
    const every = window.setInterval(() => void send(), SEND_EVERY_MS);
    const onHide = () => {
      if (document.visibilityState === "hidden") void send();
    };
    document.addEventListener("visibilitychange", onHide);

    return () => {
      window.clearInterval(tick);
      window.clearTimeout(first);
      window.clearInterval(every);
      document.removeEventListener("visibilitychange", onHide);
      void send();
    };
  }, [slideId, packageSessionId, chapterId, moduleId, subjectId]);
}
