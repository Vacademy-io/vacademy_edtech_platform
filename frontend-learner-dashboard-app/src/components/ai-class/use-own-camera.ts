import { useCallback, useEffect, useState } from "react";

import { cameraConstraints, deviceChoice } from "@/lib/ai-class/devices";
import type { ClassCameraRule } from "@/lib/ai-class/protocol";

import { useDeviceChoice } from "./use-devices";

const REMEMBER_KEY = "ai-class-own-camera";

const remembered = (): boolean => {
  try {
    return window.localStorage.getItem(REMEMBER_KEY) === "1";
  } catch {
    return false;
  }
};

const remember = (on: boolean): void => {
  try {
    if (on) window.localStorage.setItem(REMEMBER_KEY, "1");
    else window.localStorage.removeItem(REMEMBER_KEY);
  } catch {
    // Storage is blocked: it is asked again next time.
  }
};

/**
 * The learner's own camera on their own screen. `rule` is what the class asks
 * for: "off" = shut until they open it (remembered on this device), "on" = open
 * until they shut it, "required" = open. It is only open while `active`, and is
 * let go when they leave the class. `shared` = the class's assistants may see it
 * too (see `ClassWall`); in a class that asks for no camera nobody else does.
 */
export function useOwnCamera(rule: ClassCameraRule = "off", active = true) {
  /** What this person chose in this visit; null = nothing yet. */
  const [chosen, setChosen] = useState<boolean | null>(null);
  const [stream, setStream] = useState<MediaStream | null>(null);
  const [failed, setFailed] = useState(false);
  /** It was open at some time in this visit. */
  const [opened, setOpened] = useState(false);
  const { cameraId } = useDeviceChoice();
  const supported = typeof navigator !== "undefined" && Boolean(navigator.mediaDevices?.getUserMedia);
  const locked = rule === "required";
  const wanted = locked || (chosen ?? (rule === "on" || remembered()));
  const on = wanted && supported && !failed;

  useEffect(() => {
    if (!on || !active) return;
    let gone = false;
    let own: MediaStream | null = null;
    const lost = () => {
      if (gone) return;
      setFailed(true);
      if (rule === "off") remember(false);
    };
    navigator.mediaDevices
      .getUserMedia({ video: { ...cameraConstraints(deviceChoice()), width: { ideal: 480 } }, audio: false })
      .then((s) => {
        if (gone) {
          s.getTracks().forEach((track) => track.stop());
          return;
        }
        own = s;
        // Unplugged, or taken away by the browser.
        s.getVideoTracks()[0]?.addEventListener("ended", lost);
        setStream(s);
        setOpened(true);
      })
      .catch(lost);
    return () => {
      gone = true;
      own?.getTracks().forEach((track) => track.stop());
      setStream(null);
    };
  }, [on, active, rule, cameraId]);

  const turnOn = useCallback(() => {
    setFailed(false);
    setChosen(true);
    if (rule === "off") remember(true);
  }, [rule]);
  const turnOff = useCallback(() => {
    if (rule === "required") return;
    setChosen(false);
    if (rule === "off") remember(false);
  }, [rule]);

  return { supported, on, stream, failed, opened, locked, shared: rule !== "off", turnOn, turnOff };
}

export type OwnCamera = ReturnType<typeof useOwnCamera>;
