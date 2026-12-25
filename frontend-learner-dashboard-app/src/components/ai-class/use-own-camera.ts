import { useCallback, useEffect, useRef, useState } from "react";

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
 * The learner's own camera, shown to them alone: a local picture, never sent
 * anywhere and never recorded. Off until they ask for it, remembered on this
 * device, and let go when they leave the class.
 */
export function useOwnCamera() {
  const [wanted, setWanted] = useState(remembered);
  const [stream, setStream] = useState<MediaStream | null>(null);
  const [failed, setFailed] = useState(false);
  const supported = typeof navigator !== "undefined" && Boolean(navigator.mediaDevices?.getUserMedia);
  const streamRef = useRef<MediaStream | null>(null);

  useEffect(() => {
    if (!wanted || !supported) return;
    let gone = false;
    navigator.mediaDevices
      .getUserMedia({ video: { facingMode: "user", width: { ideal: 480 } }, audio: false })
      .then((s) => {
        if (gone) {
          s.getTracks().forEach((track) => track.stop());
          return;
        }
        streamRef.current = s;
        setStream(s);
      })
      .catch(() => {
        if (gone) return;
        setFailed(true);
        remember(false);
        setWanted(false);
      });
    return () => {
      gone = true;
      streamRef.current?.getTracks().forEach((track) => track.stop());
      streamRef.current = null;
      setStream(null);
    };
  }, [wanted, supported]);

  const turnOn = useCallback(() => {
    setFailed(false);
    remember(true);
    setWanted(true);
  }, []);
  const turnOff = useCallback(() => {
    remember(false);
    setWanted(false);
  }, []);

  return { supported, on: wanted, stream, failed, turnOn, turnOff };
}

export type OwnCamera = ReturnType<typeof useOwnCamera>;
