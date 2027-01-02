import { useCallback, useEffect, useRef } from "react";
import { createFileRoute, redirect, useBlocker, useNavigate } from "@tanstack/react-router";
import { z } from "zod";

import { AiClassScreen } from "@/components/ai-class/AiClassScreen";
import { LeaveClassDialog } from "@/components/ai-class/LeaveClassDialog";
import { useAiClass } from "@/hooks/useAiClass";
import { createAiClassApi, replayOf } from "@/lib/ai-class/api";
import { registerBackGuard } from "@/lib/back-guard";

import { useMarkAttendance } from "../-hooks/useMarkAttendance";

const LIST = "/study-library/live-class";

/** An AI class: the AI teacher gives it inside the app, to the whole batch at once. */
export const Route = createFileRoute("/study-library/live-class/ai-class/")({
  validateSearch: z.object({ scheduleId: z.string().catch(""), sessionId: z.string().optional().catch(undefined) }),
  // A link that lost its class: the class list has it.
  beforeLoad: ({ search }) => {
    if (!search.scheduleId) throw redirect({ to: LIST, replace: true });
  },
  component: AiClassPage,
});
/** One object for the whole app: another one would start the visit over. */
const api = createAiClassApi();

function AiClassPage() {
  const { scheduleId, sessionId } = Route.useSearch();
  const navigate = useNavigate();
  const { mutate: markAttendance } = useMarkAttendance();
  const controller = useAiClass({
    scheduleId,
    api,
    onJoined: () => {
      if (!sessionId) return;
      markAttendance({ sessionId, scheduleId, userSourceType: "USER", userSourceId: "", details: "Joined live class directly" });
    },
  });
  const loadReplay = useCallback(() => replayOf(api, scheduleId), [scheduleId]);
  const inClass = controller.stage === "in";
  const toList = useCallback(() => void navigate({ to: LIST }), [navigate]);

  // The screen's own "Leave" has asked already: it goes without a second question.
  const asked = useRef(false);
  const exit = useCallback(() => {
    asked.current = true;
    toList();
  }, [toList]);

  // Going away by the back button or a link asks first, while the class runs.
  const blocker = useBlocker({
    shouldBlockFn: () => inClass && !asked.current,
    enableBeforeUnload: inClass,
    withResolver: true,
  });

  // The back key of a phone goes to the class list, by the same question.
  useEffect(() => {
    if (!inClass) return;
    return registerBackGuard(() => {
      toList();
      return true;
    });
  }, [inClass, toList]);

  return (
    <>
      <AiClassScreen controller={controller} onExit={exit} loadReplay={loadReplay} />
      <LeaveClassDialog
        open={blocker.status === "blocked"}
        onStay={() => blocker.reset?.()}
        onLeave={() => blocker.proceed?.()}
      />
    </>
  );
}
