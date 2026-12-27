/**
 * Who sees whom in an AI class that asks for cameras, on both sides of the
 * camera (the rules are at the top of `protocol.ts`):
 *
 * - `OwnSight`, on a learner's device: a small photo of them every so often
 *   while an assistant looks, their camera live while one has opened it, and
 *   whether they are there at all.
 * - `WallSight`, on an assistant's device: everyone's photo, and one learner
 *   live.
 *
 * No room, no React and no screen in here: `ClassVisit` hands both what they
 * need and tells them, again and again, how the class stands (`follow`).
 */
import type { ClassWall } from "./controller";
import type { LookEvents, LookLine } from "./look";
import { PhotoStore, type OwnEye } from "./photos";
import type { ClassOutgoing, ClassWatched, LookEvent, LookingEvent } from "./protocol";
import type { RoomPass } from "./room";

/** What both sides need from the visit. */
export interface SightLink {
  say(message: Exclude<ClassOutgoing, { type: "answer" | "hello" }>): void;
  sendPhoto(to: string[], jpeg: Uint8Array<ArrayBuffer>): void;
  /** The way to the room server: a pass of its own comes with each look. */
  server(): Omit<RoomPass, "token"> | null;
  makeLook(events: LookEvents): LookLine;
}

interface OwnLink extends SightLink {
  openEye(stream: MediaStream): OwnEye;
  /** A weak line: a smaller picture, and nothing extra is downloaded. */
  light(): boolean;
  /** An assistant can see this learner live now, or no longer. */
  onSeen(seen: boolean): void;
}

const onScreen = (): boolean => typeof document === "undefined" || document.visibilityState !== "hidden";
/** Looking for a face needs a small download and some memory: not on the weakest phones. */
const strongEnough = (): boolean => ((navigator as { deviceMemory?: number }).deviceMemory ?? 4) >= 4;

export class OwnSight {
  private stream: MediaStream | null = null;
  private watched: ClassWatched | null = null;
  private live = false;
  private eye: OwnEye | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  /** What the class was last told; null = nothing yet. */
  private told: string | null = null;
  private face: boolean | null = null;
  private look: { id: string; line: LookLine } | null = null;

  constructor(private readonly link: OwnLink) {}

  /** The camera as it is open on this learner's screen; null = shut. */
  setCamera(stream: MediaStream | null): void {
    if (stream === this.stream) return;
    this.stream = stream;
    this.closeEye();
    if (!stream) this.endLook();
    this.arrange(true);
  }

  /** `live`: this learner is in the class, their teacher is there, and the class may see them. */
  follow(live: boolean, watched: ClassWatched | null): void {
    const more = Boolean(watched?.to.some((seat) => !this.watched?.to.includes(seat)));
    const began = live && !this.live;
    this.live = live;
    this.watched = watched;
    if (!live && this.look) this.stopLook(this.look.id);
    this.arrange(began || more);
    this.tellHere();
  }

  /** The class has just met this seat (again) and knows nothing of it. */
  sayAgain(): void {
    this.told = null;
    this.tellHere();
  }

  /** The page went to the back, or came forward. */
  screenChanged = (): void => {
    if (!onScreen()) this.face = null; // what was seen before says nothing about when they are back
    this.tellHere();
  };

  onLook(event: LookEvent): void {
    if (!event.on) {
      if (this.look?.id === event.id) this.endLook();
      return;
    }
    if (this.look?.id === event.id) return;
    this.endLook();
    void this.showLive(event);
  }

  close(): void {
    this.live = false;
    this.watched = null;
    this.told = null;
    this.stream = null;
    this.endLook();
    this.closeEye();
  }

  private async showLive({ id, token }: LookEvent): Promise<void> {
    const camera = this.stream?.getVideoTracks()[0];
    const server = this.link.server();
    if (!this.live || !camera || !server || !token) {
      this.link.say({ type: "look", id, on: false });
      return;
    }
    const over = () => {
      if (this.look?.line === line) this.stopLook(id);
    };
    const line = this.link.makeLook({ onOver: over });
    this.look = { id, line };
    this.link.onSeen(true); // said on their screen before anything is sent
    if (!(await line.send({ ...server, token }, camera, this.link.light()))) over();
    else if (this.look?.line === line) this.link.say({ type: "look", id, on: true });
  }

  /** It ends on this side: the class is told (when the line is down, as soon as it is back). */
  private stopLook(id: string): void {
    this.endLook();
    this.link.say({ type: "look", id, on: false });
  }

  private endLook(): void {
    const { look } = this;
    if (!look) return;
    this.look = null;
    look.line.close();
    this.link.onSeen(false);
  }

  /** `soon`: somebody has just begun to look, or there is something new to see. */
  private arrange(soon: boolean): void {
    if (!this.live || !this.watched?.to.length || !this.stream) {
      this.closeEye();
      return;
    }
    if (!this.eye) this.eye = this.link.openEye(this.stream);
    if (this.timer === null || soon) this.next(Math.random() * this.watched.spread_s);
  }

  private next(seconds: number): void {
    if (this.timer !== null) clearTimeout(this.timer);
    // The camera needs a moment for its first picture.
    this.timer = setTimeout(() => void this.takePhoto(), Math.max(seconds, 0.5) * 1000);
  }

  private async takePhoto(): Promise<void> {
    const { eye, watched } = this;
    if (!eye || !watched) return;
    this.next(watched.every_s);
    if (!onScreen()) return;
    const jpeg = await eye.photo().catch(() => null);
    if (eye !== this.eye || !jpeg) return;
    this.link.sendPhoto(this.watched?.to ?? [], jpeg);
    if (this.link.light() || !strongEnough()) return;
    const face = await eye.someoneThere().catch(() => null);
    if (eye !== this.eye || !onScreen()) return;
    this.face = face;
    this.tellHere();
  }

  private closeEye(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    this.eye?.close();
    this.eye = null;
    this.face = null;
  }

  private tellHere(): void {
    if (!this.live) return;
    const screen = onScreen();
    const now = `${screen}|${this.face}`;
    if (now === this.told) return;
    this.told = now;
    this.link.say({ type: "here", screen, face: this.face });
  }
}

/** A learner's live picture that has not come by now is not coming. */
const LOOK_PATIENCE_MS = 20_000;
/** Three photos in a row did not come: the last one says nothing about now. */
const PHOTO_KEPT_MS = 65_000;

type Look = NonNullable<ClassWall["look"]>;
export type WallShown = Pick<ClassWall, "open" | "look" | "problem">;
export const WALL_SHUT: WallShown = { open: false, look: null, problem: null };

export class WallSight {
  readonly photos = new PhotoStore();
  private shown: WallShown = WALL_SHUT;
  private live = false;
  private line: { id: string | null; line: LookLine } | null = null;
  private patience: ReturnType<typeof setTimeout> | null = null;
  private place: HTMLElement | null = null;
  /** What the class was last asked for and has not done yet: photos (true), no photos (false). */
  private asked: boolean | null = null;

  constructor(private readonly link: SightLink & { onChange(shown: WallShown): void; nameOf(identity: string): string | null }) {}

  /** `live`: this assistant is in the class and the class is there. `me`: their seat. */
  follow(live: boolean, watched: ClassWatched | null, me: string | null): void {
    this.live = live;
    this.photos.clear(Date.now() - PHOTO_KEPT_MS);
    if (!live) {
      this.asked = null;
      if (this.shown.look) this.giveUp("again"); // said once the line is back
      return;
    }
    const known = me !== null && Boolean(watched?.to.includes(me));
    if (known === this.shown.open) this.asked = null;
    // The class does not know (any more) whether this person is looking: a new line, another server, or
    // the photos were closed while the line was down.
    else this.askPhotos();
  }

  setOpen = (open: boolean): void => {
    if (open === this.shown.open) return;
    if (!open) {
      this.lookAt(null);
      this.photos.clear();
    }
    this.show({ open, problem: null });
    if (this.live) this.askPhotos();
  };

  lookAt = (identity: string | null): void => {
    const { look } = this.shown;
    if (!this.live || (identity === null && !look) || (look && look.identity === identity)) return;
    this.endLook(null);
    this.link.say({ type: "control", action: "look", identity });
    if (identity === null) return;
    this.show({ look: { identity, name: this.link.nameOf(identity) ?? "", on: false }, problem: null });
    this.patience = setTimeout(() => this.giveUp("no_answer"), LOOK_PATIENCE_MS);
  };

  onLooking(event: LookingEvent): void {
    const { look } = this.shown;
    if (!look) return;
    if (event.identity === null) {
      // About an earlier one: this one has its own line, or is still to come.
      if (this.line ? event.id === this.line.id : event.id === null) this.endLook(event.reason ?? null);
      return;
    }
    const server = this.link.server();
    if (event.identity !== look.identity || event.id === this.line?.id || !event.token || !server) return;
    this.line?.line.close(); // the same learner, asked for once more: the newest pass counts
    const line = this.link.makeLook({
      onPicture: (on) => {
        const now = this.shown.look;
        if (this.line?.line !== line || !now) return;
        if (on) this.settle();
        this.show({ look: { ...now, on } });
      },
      onOver: () => {
        if (this.line?.line === line) this.giveUp("again");
      },
    });
    this.line = { id: event.id, line };
    line.mount(this.place);
    void line.watch({ ...server, token: event.token }, event.identity).then((there) => {
      if (!there && this.line?.line === line) this.giveUp("failed");
    });
  }

  onPhoto(from: string, bytes: Uint8Array): void {
    if (this.shown.open && this.live) this.photos.put(from, bytes, Date.now());
  }

  mount = (place: HTMLElement | null): void => {
    this.place = place;
    this.line?.line.mount(place);
  };

  close(): void {
    this.live = false;
    this.asked = null;
    this.endLook(null);
    this.photos.clear();
    this.show(WALL_SHUT);
  }

  private askPhotos(): void {
    const { open } = this.shown;
    if (this.asked === open) return;
    this.asked = open;
    this.link.say({ type: "control", action: "watch", on: open });
  }

  /** It ends on this side. The class is told: a learner's camera is not sent to nobody. */
  private giveUp(reason: string): void {
    this.link.say({ type: "control", action: "look", identity: null });
    this.endLook(reason);
  }

  private settle(): void {
    if (this.patience !== null) clearTimeout(this.patience);
    this.patience = null;
  }

  private endLook(reason: string | null): void {
    this.settle();
    const { look } = this.shown;
    const { line } = this;
    this.line = null;
    line?.line.close();
    if (look) this.show({ look: null, problem: reason ? { name: look.name, reason } : null });
  }

  private show(change: { open?: boolean; look?: Look | null; problem?: WallShown["problem"] }): void {
    const next = { ...this.shown, ...change };
    if (next.open === this.shown.open && next.look === this.shown.look && next.problem === this.shown.problem) return;
    this.shown = next;
    this.link.onChange(next);
  }
}
