/**
 * Which microphone, speaker and camera this device uses in an AI class, and
 * whether it takes the class in its light form (for a weak line). Chosen once,
 * remembered on this device, and followed at once by whatever is using them.
 *
 * A device that is not plugged in today is no obstacle: the browser is asked
 * for it as a wish, and gives its usual one instead.
 */
export interface DeviceChoice {
  /** null = whatever the device itself uses. */
  micId: string | null;
  cameraId: string | null;
  speakerId: string | null;
  /** An outside microphone in a quiet room: its sound goes out as it is, with nothing filtered away. */
  studioSound: boolean;
  /** No cameras and no moving face, a shared screen in its small form: voice and board come first. */
  light: boolean;
}

const KEY = "ai-class-devices";

/** The device itself asks for little data (a phone's "data saver"). */
const savesData = (): boolean =>
  typeof navigator !== "undefined" && (navigator as { connection?: { saveData?: boolean } }).connection?.saveData === true;

const id = (value: unknown): string | null => (typeof value === "string" && value ? value : null);

function read(): DeviceChoice {
  let saved: Partial<Record<keyof DeviceChoice, unknown>> = {};
  try {
    const parsed: unknown = JSON.parse(globalThis.localStorage?.getItem(KEY) ?? "{}");
    if (parsed && typeof parsed === "object") saved = parsed;
  } catch {
    // Storage is blocked or holds something else: start from nothing.
  }
  return {
    micId: id(saved.micId), cameraId: id(saved.cameraId), speakerId: id(saved.speakerId),
    studioSound: saved.studioSound === true, light: typeof saved.light === "boolean" ? saved.light : savesData(),
  };
}

let choice: DeviceChoice | null = null;
const listeners = new Set<() => void>();

/** The same object until something is chosen. */
export const deviceChoice = (): DeviceChoice => (choice ??= read());

export function chooseDevices(change: Partial<DeviceChoice>): void {
  const before = deviceChoice();
  if ((Object.keys(change) as (keyof DeviceChoice)[]).every((k) => before[k] === change[k])) return;
  choice = { ...before, ...change };
  try {
    globalThis.localStorage?.setItem(KEY, JSON.stringify(choice));
  } catch {
    // It holds for this visit only.
  }
  listeners.forEach((listener) => listener());
}

export function onDeviceChoice(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

/** For tests: as after opening the page again. */
export const forgetDeviceChoice = (): void => void (choice = null);

export function micConstraints({ micId, studioSound }: DeviceChoice) {
  return {
    ...(micId ? { deviceId: { ideal: micId } } : {}),
    channelCount: 1, echoCancellation: !studioSound, noiseSuppression: !studioSound, autoGainControl: !studioSound,
  };
}

/** Without a choice: the camera that faces the person. */
export const cameraConstraints = ({ cameraId }: DeviceChoice) =>
  cameraId ? { deviceId: { ideal: cameraId } } : { facingMode: "user" as const };

/** A camera that looks away from the person (a phone's back camera) is shown as it is: writing must not be turned round. */
export function looksAway(track: MediaStreamTrack | null | undefined): boolean {
  if (!track) return false;
  return track.getSettings?.().facingMode === "environment" || /\b(back|rear|environment)\b/i.test(track.label ?? "");
}

/** Chrome and most computers can; an iPhone plays where the phone says. */
export const canChooseSpeaker = (): boolean =>
  typeof HTMLMediaElement !== "undefined" && "setSinkId" in HTMLMediaElement.prototype;
