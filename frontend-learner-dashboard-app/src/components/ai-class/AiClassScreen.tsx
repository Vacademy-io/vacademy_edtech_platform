import { useState } from "react";

import type { AiClassController } from "@/lib/ai-class/controller";
import type { ClassRecording } from "@/lib/ai-class/replay/plan";

import { ClassAnnouncer } from "./ClassAnnouncer";
import { DoorScreen } from "./DoorScreen";
import { EndReport } from "./EndReport";
import { LeaveClassDialog } from "./LeaveClassDialog";
import { LiveClass } from "./LiveClass";
import { ReplayScreen } from "./ReplayScreen";

interface AiClassScreenProps {
  controller: AiClassController;
  /** Back to the learner's classes. */
  onExit(): void;
  /** What the way out is called, when it does not lead to the learner's classes. */
  exitLabel?: string;
  /** Fetches the recording of the class once it is over. Keep the same function between renders. */
  loadReplay?: () => Promise<ClassRecording>;
}

/**
 * An AI class from the door to the report, on the whole window. It shows what
 * the controller says and nothing else, so a recording can drive it as well as
 * a real class.
 */
export const AiClassScreen: React.FC<AiClassScreenProps> = ({ controller, onExit, exitLabel, loadReplay }) => {
  const [leaving, setLeaving] = useState(false);
  const [watching, setWatching] = useState(false);
  const inClass = controller.stage === "in";
  const { details } = controller;
  const canWatch = loadReplay !== undefined && Boolean(details?.replay || details?.recorded);
  return (
    <div className="fixed inset-0 z-40 bg-canvas text-foreground">
      {inClass ? (
        <LiveClass controller={controller} onLeave={() => setLeaving(true)} />
      ) : controller.stage === "over" && watching && loadReplay ? (
        <ReplayScreen load={loadReplay} myName={controller.myName} onExit={() => setWatching(false)} />
      ) : controller.stage === "over" ? (
        <EndReport controller={controller} onExit={onExit} exitLabel={exitLabel} onReplay={canWatch ? () => setWatching(true) : undefined} />
      ) : (
        <DoorScreen controller={controller} onExit={onExit} exitLabel={exitLabel} />
      )}
      {inClass && <ClassAnnouncer controller={controller} />}
      <LeaveClassDialog
        open={leaving && inClass}
        onStay={() => setLeaving(false)}
        onLeave={() => {
          setLeaving(false);
          controller.leave();
          onExit();
        }}
      />
    </div>
  );
};
