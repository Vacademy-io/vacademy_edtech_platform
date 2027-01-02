import { useCallback, useEffect, useState, useSyncExternalStore } from "react";

import { cameraConstraints, deviceChoice, micConstraints, onDeviceChoice, type DeviceChoice } from "@/lib/ai-class/devices";

import { levelMeter } from "./sound-level";

/** What was chosen on this device (`chooseDevices` changes it). */
export const useDeviceChoice = (): DeviceChoice => useSyncExternalStore(onDeviceChoice, deviceChoice, deviceChoice);

export interface DeviceItem {
  id: string;
  /** Empty until the browser has been allowed to use one: it does not tell the names before. */
  label: string;
}
export type DeviceKind = "audioinput" | "audiooutput" | "videoinput";
export type DeviceList = Record<DeviceKind, DeviceItem[]>;

/** Chrome lists the usual device a second time under these names: "the device's own" is an entry of ours. */
const SECOND_NAMES = new Set(["", "default", "communications"]);

export function sortDevices(found: Pick<MediaDeviceInfo, "deviceId" | "kind" | "label">[]): DeviceList {
  const list: DeviceList = { audioinput: [], audiooutput: [], videoinput: [] };
  for (const { deviceId, kind, label } of found) {
    if (!SECOND_NAMES.has(deviceId) && !list[kind].some((d) => d.id === deviceId)) list[kind].push({ id: deviceId, label });
  }
  return list;
}

/** What is plugged in now; follows what is plugged in or out. `again` after a permission was given: names are known then. */
export function useDeviceList(): { list: DeviceList; again(): void } {
  const [list, setList] = useState<DeviceList>(() => sortDevices([]));
  const again = useCallback(() => {
    void navigator.mediaDevices
      ?.enumerateDevices?.()
      .then((found) => setList(sortDevices(found)))
      .catch(() => undefined);
  }, []);
  useEffect(() => {
    again();
    const devices = navigator.mediaDevices;
    devices?.addEventListener?.("devicechange", again);
    return () => devices?.removeEventListener?.("devicechange", again);
  }, [again]);
  return { list, again };
}

const TEST_EVERY_MS = 150;
/** Nothing heard for this long while testing: say so. */
const QUIET_MS = 5_000;

export type TestProblem = "blocked" | "none";
const whyNot = (e: unknown): TestProblem =>
  e instanceof DOMException && (e.name === "NotAllowedError" || e.name === "SecurityError") ? "blocked" : "none";

/**
 * Shows how loud this person's microphone is. While they are being heard by the class it looks at the very
 * sound that goes out (`live`), and opens nothing: a second opening silences the first on some phones.
 */
export function useMicTest(live: MediaStreamTrack | null, onOpened: () => void) {
  const choice = useDeviceChoice();
  const [on, setOn] = useState(false);
  const [level, setLevel] = useState(0);
  const [quiet, setQuiet] = useState(false);
  const [problem, setProblem] = useState<TestProblem | null>(null);
  const { micId, studioSound } = choice;
  const running = on || live !== null;
  useEffect(() => {
    if (!running) return;
    let gone = false;
    let opened: MediaStream | null = null;
    let audio: AudioContext | null = null;
    let timer: number | undefined;
    const listen = (stream: MediaStream) => {
      audio = new AudioContext();
      void audio.resume().catch(() => undefined);
      const meter = levelMeter(audio, stream);
      let heardAt = Date.now();
      timer = window.setInterval(() => {
        const now = meter();
        setLevel(now);
        if (now > 0) heardAt = Date.now();
        setQuiet(Date.now() - heardAt > QUIET_MS);
      }, TEST_EVERY_MS);
    };
    const start = async () => {
      try {
        if (live) {
          listen(new MediaStream([live]));
          return;
        }
        const stream = await navigator.mediaDevices.getUserMedia({
          audio: micConstraints({ micId, studioSound, cameraId: null, speakerId: null, light: false }),
        });
        if (gone) {
          stream.getTracks().forEach((track) => track.stop());
          return;
        }
        opened = stream;
        onOpened();
        listen(stream);
      } catch (e: unknown) {
        if (gone || live) return;
        setProblem(whyNot(e));
        setOn(false);
      }
    };
    void start();
    return () => {
      gone = true;
      window.clearInterval(timer);
      opened?.getTracks().forEach((track) => track.stop());
      void audio?.close().catch(() => undefined);
      setLevel(0);
      setQuiet(false);
    };
  }, [running, live, micId, studioSound, onOpened]);
  return {
    on: running, level, quiet, problem,
    start: () => {
      setProblem(null);
      setOn(true);
    },
    stop: () => setOn(false),
  };
}

/** This person's camera, for their own eyes, to see that the right one is chosen. */
export function useCameraTest(onOpened: () => void) {
  const { cameraId } = useDeviceChoice();
  const [on, setOn] = useState(false);
  const [stream, setStream] = useState<MediaStream | null>(null);
  const [problem, setProblem] = useState<TestProblem | null>(null);
  useEffect(() => {
    if (!on) return;
    let gone = false;
    let opened: MediaStream | null = null;
    const wish = cameraConstraints({ cameraId, micId: null, speakerId: null, studioSound: false, light: false });
    const opening = navigator.mediaDevices.getUserMedia({ video: { ...wish, width: { ideal: 640 } }, audio: false });
    opening
      .then((s) => {
        if (gone) {
          s.getTracks().forEach((track) => track.stop());
          return;
        }
        opened = s;
        setStream(s);
        onOpened();
      })
      .catch((e: unknown) => {
        if (gone) return;
        setProblem(whyNot(e));
        setOn(false);
      });
    return () => {
      gone = true;
      opened?.getTracks().forEach((track) => track.stop());
      setStream(null);
    };
  }, [on, cameraId, onOpened]);
  return {
    on, stream, problem,
    start: () => {
      setProblem(null);
      setOn(true);
    },
    stop: () => setOn(false),
  };
}
