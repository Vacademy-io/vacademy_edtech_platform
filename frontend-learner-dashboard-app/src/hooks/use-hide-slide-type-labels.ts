import { useEffect, useState } from "react";
import {
  getPublicStudentDisplaySettings,
  getStudentDisplaySettings,
} from "@/services/student-display-settings";
import { useCurrentInstituteId } from "@/services/points";
import { DEFAULT_STUDENT_DISPLAY_SETTINGS } from "@/constants/display-settings/student-defaults";

/**
 * The institute's "hide slide type labels" choice (STUDENT_DISPLAY_SETTINGS
 * courseDetails.hideSlideTypeLabels). When true, slide rows show only the
 * title the admin typed — no "Video", "PDF", "Document", "SCORM"… beside it.
 * A slide with no title still falls back to its type label, so a row is never
 * blank; callers decide that per row.
 *
 * Public pages (website course page, catalogue, free preview) pass the
 * institute they render, because the logged-in reader cannot resolve an
 * institute without a token. Inside the app, call it with no argument.
 *
 * False until read. Answers are kept per institute across mounts, so moving
 * between the course page and the viewer does not flash the labels back in,
 * and after a switch to another institute its own answer is read, never the
 * previous one's.
 */
const answers = new Map<string, boolean>();
// The learner's institute resolves a tick after mount; until then the last
// learner answer stands in, so rows don't flash labels on every mount.
let lastLearnerKey: string | null = null;

const learnerKey = (id: string | null | undefined) => (id ? `learner:${id}` : null);

export function useHideSlideTypeLabels(
  publicInstituteId?: string | null
): boolean {
  const learnerInstituteId = useCurrentInstituteId();
  const key = publicInstituteId
    ? `public:${publicInstituteId}`
    : learnerKey(learnerInstituteId);
  const fallback = (): boolean => {
    if (key) return answers.get(key) ?? false;
    if (!publicInstituteId && learnerInstituteId === undefined && lastLearnerKey) {
      return answers.get(lastLearnerKey) ?? false;
    }
    return false;
  };
  const [state, setState] = useState<{ key: string | null; hide: boolean }>(
    () => ({ key, hide: fallback() })
  );

  useEffect(() => {
    if (!key) return;
    let live = true;
    const apply = (hide: boolean) => {
      answers.set(key, hide);
      if (!publicInstituteId) lastLearnerKey = key;
      if (live) {
        setState((prev) =>
          prev.key === key && prev.hide === hide ? prev : { key, hide }
        );
      }
    };
    const pick = (s: { courseDetails?: { hideSlideTypeLabels?: boolean } } | null | undefined) =>
      s?.courseDetails?.hideSlideTypeLabels === true;
    if (publicInstituteId) {
      // The browser's saved copy paints at once; the fresh read right behind it
      // carries a switch the admin flipped after this visitor's last visit.
      let freshArrived = false;
      getPublicStudentDisplaySettings(publicInstituteId)
        .then((s) => {
          if (!freshArrived) apply(pick(s));
        })
        .catch(() => undefined);
      getPublicStudentDisplaySettings(publicInstituteId, { skipLocalCache: true })
        .then((s) => {
          // A failed read comes back as the bare defaults object; it says
          // nothing about this institute, so the saved copy keeps standing.
          if (s === DEFAULT_STUDENT_DISPLAY_SETTINGS) return;
          freshArrived = true;
          apply(pick(s));
        })
        .catch(() => undefined);
    } else {
      getStudentDisplaySettings(false)
        .then((s) => apply(pick(s)))
        .catch(() => apply(false));
    }
    return () => {
      live = false;
    };
  }, [key, publicInstituteId]);

  return state.key === key ? state.hide : fallback();
}
