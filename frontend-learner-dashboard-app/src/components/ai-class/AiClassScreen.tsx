import { useEffect, useState } from "react";

import type { AiClassController } from "@/lib/ai-class/controller";
import type { ClassRecording } from "@/lib/ai-class/replay/plan";

import { CameraNeeded } from "./CameraNeeded";
import { ClassAnnouncer } from "./ClassAnnouncer";
import { DoorScreen } from "./DoorScreen";
import { EndReport } from "./EndReport";
import { LeaveClassDialog } from "./LeaveClassDialog";
import { LiveClass } from "./LiveClass";
import { ReplayScreen } from "./ReplayScreen";
import { useInHand } from "./use-in-hand";
import { useOwnCamera } from "./use-own-camera";

interface AiClassScreenProps {
  controller: AiClassController;
  /** Back to the learner's classes. */
  onExit(): void;
  /** What the way out is called, when it does not lead to the learner's classes. */
  exitLabel?: string;
  /** Fetches the recording of the class once it is over. Keep the same function between renders. */
  loadReplay?: () => Promise<ClassRecording>;
}

/** This device was tried before this class already (in this tab): coming back, nobody is asked again. */
const CHECKED_KEY = "ai-class-checked";
const checkedFor = (): string | null => {
  try {
    return window.sessionStorage.getItem(CHECKED_KEY);
  } catch {
    return null;
  }
};
const setCheckedFor = (which: string): void => {
  try {
    window.sessionStorage.setItem(CHECKED_KEY, which);
  } catch {
    // Storage is blocked: they are asked once more after a reload.
  }
};

/**
 * An AI class from the door to the report, on the whole window. It shows what
 * the controller says and nothing else, so a recording can drive it as well as
 * a real class.
 */
export const AiClassScreen: React.FC<AiClassScreenProps> = ({ controller, onExit, exitLabel, loadReplay }) => {
  const [leaving, setLeaving] = useState(false);
  const [watching, setWatching] = useState(false);
  const [checking, setChecking] = useState(false);
  const { details, stage, state, tellCamera } = controller;
  const inClass = stage === "in";
  const rule = controller.role === "learner" ? (details?.camera ?? "off") : "off";
  const camera = useOwnCamera(rule, inClass || stage === "joining" || (checking && stage === "ready" && controller.role !== "assistant"));
  // Their camera never opened, in a class that needs it: they wait for the assistant's word.
  const cameraMissing = rule === "required" && (camera.failed || !camera.supported) && !camera.opened;
  const held = inClass && cameraMissing && state.snapshotSeen && !state.cameraOk;
  const hand = useInHand(controller);
  const { stream } = camera;
  useEffect(() => {
    if (inClass) tellCamera(stream, cameraMissing);
  }, [inClass, stream, cameraMissing, tellCamera]);

  const thisClass = `${details?.title ?? ""}@${details?.startsAtMs ?? ""}`;
  const join = () => {
    if (!checking && checkedFor() !== thisClass) {
      setChecking(true);
      return;
    }
    setCheckedFor(thisClass);
    void controller.join();
  };
  const canWatch = loadReplay !== undefined && Boolean(details?.replay || details?.recorded);
  return (
    <div className="fixed inset-0 z-40 bg-canvas text-foreground">
      {held ? (
        <CameraNeeded camera={camera} onLeave={() => setLeaving(true)} />
      ) : inClass ? (
        <LiveClass controller={controller} camera={camera} hand={hand} onLeave={() => setLeaving(true)} />
      ) : controller.stage === "over" && watching && loadReplay ? (
        <ReplayScreen load={loadReplay} myName={controller.myName} onExit={() => setWatching(false)} />
      ) : controller.stage === "over" ? (
        <EndReport controller={controller} onExit={onExit} exitLabel={exitLabel} onReplay={canWatch ? () => setWatching(true) : undefined} />
      ) : (
        <DoorScreen
          controller={controller}
          onExit={onExit}
          exitLabel={exitLabel}
          camera={camera}
          checking={checking}
          onChecking={setChecking}
          onJoin={join}
        />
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
