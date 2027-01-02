import { useCallback, useEffect, useRef } from "react";
import { createSimRecorder, type SimRecorder } from "@/services/slide-sim-recorder";
import { useDiscussionContext } from "./discussion/use-discussion";

/**
 * Saves what the learner does in a simulation slide (the page's `vacademy:sim` messages).
 * Nothing is created, and nothing is sent, until the page reports its first step, so an
 * ordinary HTML slide costs nothing.
 *
 * @returns the handler to give the slide frame
 */
export function useSlideSimRecorder(slideId: string | null | undefined): (message: unknown) => void {
  const { ids } = useDiscussionContext(slideId ?? "");
  const idsRef = useRef(ids);
  idsRef.current = ids;
  const recorderRef = useRef<SimRecorder | null>(null);

  useEffect(() => {
    // Leaving the tab or the app: send what is waiting while the page is still alive.
    const onHide = () => {
      if (document.visibilityState === "hidden") recorderRef.current?.flush();
    };
    document.addEventListener("visibilitychange", onHide);
    return () => {
      document.removeEventListener("visibilitychange", onHide);
      // Another slide, or the viewer closed: this slide's recorder sends the rest and ends.
      recorderRef.current?.dispose();
      recorderRef.current = null;
    };
  }, [slideId]);

  return useCallback(
    (message: unknown) => {
      if (!slideId) return;
      if (!recorderRef.current) {
        recorderRef.current = createSimRecorder(() => ({
          slideId,
          packageSessionId: idsRef.current.packageSessionId,
          chapterId: idsRef.current.chapterId,
        }));
      }
      recorderRef.current.push(message);
    },
    [slideId]
  );
}
