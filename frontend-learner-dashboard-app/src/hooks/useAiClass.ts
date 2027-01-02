import { useEffect, useMemo, useRef, useSyncExternalStore } from "react";

import type { AiClassApi } from "@/lib/ai-class/api";
import type { AiClassController } from "@/lib/ai-class/controller";
import { ClassFace } from "@/lib/ai-class/face";
import type { MeetingLink } from "@/lib/ai-class/meeting";
import type { ClassJoin } from "@/lib/ai-class/protocol";
import { ClassRoom } from "@/lib/ai-class/room";
import { ClassVisit } from "@/lib/ai-class/visit";
import { freeAvatarSdkMode } from "@/lib/avatar-sdk-mode";

interface UseAiClassOptions {
  scheduleId: string;
  /** Keep the same object between renders: another one starts the visit over. */
  api: AiClassApi;
  /**
   * Called once per visit, when the server has let this person in. The real
   * route marks attendance here (`useMarkAttendance`), as every other way into
   * a live class does; coming back after a lost line does not call it again.
   */
  onJoined?: (join: ClassJoin) => void;
  /** The meeting the class is given in, if it is. Keep the same object between renders. */
  meeting?: MeetingLink;
}

/**
 * The whole life of one visit to an AI class; see `AiClassController` for what
 * comes back. It starts by asking about the class, waits for `join()` (the
 * learner's tap), and releases everything when the screen goes away.
 */
export function useAiClass({ scheduleId, api, onJoined, meeting }: UseAiClassOptions): AiClassController {
  const onJoinedRef = useRef(onJoined);
  onJoinedRef.current = onJoined;
  const visit = useMemo(
    () =>
      new ClassVisit({
        scheduleId, api, meeting,
        makeRoom: (events) => new ClassRoom(events),
        makeFace: (boot, onStatus) => new ClassFace(boot, onStatus),
        onJoined: (join) => onJoinedRef.current?.(join),
      }),
    [scheduleId, api, meeting],
  );
  useEffect(() => {
    // A one-to-one lesson on this page left the avatar SDK in its other mode:
    // load the page again now, while there is nothing to lose. ("blocked" goes
    // on: the class is given without the face.)
    if (freeAvatarSdkMode("rtc") === "reloading") return;
    visit.start();
    return () => visit.stop();
  }, [visit]);
  return useSyncExternalStore(visit.subscribe, visit.get);
}
