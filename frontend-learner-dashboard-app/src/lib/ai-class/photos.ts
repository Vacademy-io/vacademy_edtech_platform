/**
 * The learners' small photos, at both ends: taken by a learner's own device
 * from the camera that is open on their screen, and held by an assistant's
 * device for as long as they are looked at. A photo goes from seat to seat
 * and is kept nowhere: the next one replaces it, and closing the photos lets
 * all of them go.
 */
import { createFaceCounter, type FaceCounter } from "@/lib/proctoring/face-detector";

/** Square: a face fills it, whichever way the camera is held. */
const SIDE = 280;
/** It must fit one message of the room, with some to spare. */
export const PHOTO_MAX_BYTES = 14_000;
const QUALITIES = [0.7, 0.5, 0.35, 0.2];
/** Photos of one seat that come faster than this are not looked at. */
const SOONEST_MS = 1_500;

/** This device's look through the learner's own camera. */
export interface OwnEye {
  /** What the camera sees now, small; null = no picture yet. */
  photo(): Promise<Uint8Array<ArrayBuffer> | null>;
  /** Somebody sits at the camera; null = this device cannot tell. Looked at here: nothing leaves the device for it. */
  someoneThere(): Promise<boolean | null>;
  close(): void;
}

export function openEye(stream: MediaStream): OwnEye {
  // On the page, though nobody sees it: some phones play no video that is not.
  const video = document.createElement("video");
  video.muted = true;
  video.playsInline = true;
  video.autoplay = true;
  video.setAttribute("aria-hidden", "true");
  video.className = "pointer-events-none fixed bottom-0 end-0 size-px opacity-0";
  video.srcObject = stream;
  document.body.appendChild(video);
  void video.play().catch(() => undefined);
  const canvas = document.createElement("canvas");
  canvas.width = SIDE;
  canvas.height = SIDE;
  let closed = false;
  let faces: Promise<FaceCounter> | null = null;
  return {
    async photo() {
      const { videoWidth: w, videoHeight: h } = video;
      const context = canvas.getContext("2d");
      if (closed || video.readyState < 2 || !w || !h || !context) return null;
      // Of a phone held upright, the part above the middle: the face is there.
      const cut = Math.min(w, h);
      context.drawImage(video, (w - cut) / 2, (h - cut) * 0.35, cut, cut, 0, 0, SIDE, SIDE);
      for (const quality of QUALITIES) {
        const jpeg = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, "image/jpeg", quality));
        if (!jpeg) return null;
        if (jpeg.size <= PHOTO_MAX_BYTES) return new Uint8Array(await jpeg.arrayBuffer());
      }
      return null;
    },
    async someoneThere() {
      if (closed) return null;
      faces ??= createFaceCounter(true);
      const count = await (await faces).count(video);
      return closed || count === null ? null : count > 0;
    },
    close() {
      closed = true;
      video.srcObject = null;
      video.remove();
      void faces?.then((counter) => counter.close());
    },
  };
}

/** Bytes from a seat in the room: only a small JPEG is ever shown. */
export const isPhoto = (bytes: Uint8Array): boolean =>
  bytes.length > 100 && bytes.length <= PHOTO_MAX_BYTES && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff;

export interface ClassPhoto {
  url: string;
  /** Device time it arrived. */
  at: number;
}

/** The newest photo of each learner. Every tile follows its own, so one new photo draws one tile again. */
export class PhotoStore {
  private photos = new Map<string, ClassPhoto>();
  private listeners = new Map<string, Set<() => void>>();

  put(identity: string, bytes: Uint8Array, at: number): void {
    const before = this.photos.get(identity);
    if (!isPhoto(bytes) || (before && at - before.at < SOONEST_MS)) return;
    this.photos.set(identity, { url: URL.createObjectURL(new Blob([bytes.slice()], { type: "image/jpeg" })), at });
    if (before) URL.revokeObjectURL(before.url);
    this.tell(identity);
  }

  get = (identity: string): ClassPhoto | null => this.photos.get(identity) ?? null;

  subscribe = (identity: string, listener: () => void): (() => void) => {
    const theirs = this.listeners.get(identity) ?? new Set();
    this.listeners.set(identity, theirs.add(listener));
    return () => void theirs.delete(listener);
  };

  /** Let go of what came before this time: an old photo says nothing about now. */
  clear(before = Infinity): void {
    [...this.photos].filter(([, photo]) => photo.at < before).forEach(([identity, photo]) => {
      this.photos.delete(identity);
      URL.revokeObjectURL(photo.url);
      this.tell(identity);
    });
  }

  private tell(identity: string): void {
    this.listeners.get(identity)?.forEach((listener) => listener());
  }
}
