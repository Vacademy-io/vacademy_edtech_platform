import { useState } from "react";

import type { AiClassController } from "@/lib/ai-class/controller";

import { ClassAnnouncer } from "./ClassAnnouncer";
import { DoorScreen } from "./DoorScreen";
import { EndReport } from "./EndReport";
import { LeaveClassDialog } from "./LeaveClassDialog";
import { LiveClass } from "./LiveClass";

interface AiClassScreenProps {
  controller: AiClassController;
  /** Back to the learner's classes. */
  onExit(): void;
  /** What the way out is called, when it does not lead to the learner's classes. */
  exitLabel?: string;
}

/**
 * An AI class from the door to the report, on the whole window. It shows what
 * the controller says and nothing else, so a recording can drive it as well as
 * a real class.
 */
export const AiClassScreen: React.FC<AiClassScreenProps> = ({ controller, onExit, exitLabel }) => {
  const [leaving, setLeaving] = useState(false);
  const inClass = controller.stage === "in";
  return (
    <div className="fixed inset-0 z-40 bg-canvas text-foreground">
      {inClass ? (
        <LiveClass controller={controller} onLeave={() => setLeaving(true)} />
      ) : controller.stage === "over" ? (
        <EndReport controller={controller} onExit={onExit} exitLabel={exitLabel} />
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
