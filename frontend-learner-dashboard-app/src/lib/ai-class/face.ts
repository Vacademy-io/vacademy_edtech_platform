/**
 * The teacher's face, drawn on this device by the avatar kit from motion data
 * that arrives through the class room (no video is streamed). Always optional:
 * whatever goes wrong here ends in `failed`, the class carries on with her
 * picture, and her voice is played by the room code either way.
 *
 * Both kits are loaded only by `load()`, that is only for a class with a face.
 *
 * The face is drawn into an element of its own (`host`), which `mount` moves
 * in and out of the screen: the same drawing survives a change of layout and a
 * rebuild of the connection.
 */
import type { Room } from "livekit-client";

import { avatarTier, preloadAvatarKit, type AvatarTier } from "@/hooks/useSpatiusAvatar";
import { avatarSdkModeClashes, claimAvatarSdkMode } from "@/lib/avatar-sdk-mode";

import type { ClassFaceStatus } from "./controller";
import type { ClassJoin } from "./protocol";
import type { RoomFacePlayer } from "./room";

type FaceBoot = NonNullable<ClassJoin["face"]>;
type AvatarKit = typeof import("@spatius/avatarkit");
type View = InstanceType<AvatarKit["AvatarView"]>;
type Player = InstanceType<(typeof import("@spatius/avatarkit-rtc"))["AvatarPlayer"]>;
type Quality = "ultra" | "high" | "standard";

/**
 * The kit and the face's model take longer than this: go on without. Long on purpose: the first time on a
 * device about 35 MB comes from the avatar company (kept there afterwards). Nobody waits for it: the class
 * goes on with her picture, and the face joins at the next quiet moment.
 */
const LOAD_MS = 15 * 60_000;
/** Made, in place and visible, but nothing drawn after this long. */
const FIRST_PICTURE_MS = 10_000;
/** This many stalls with no speaking face in between: it is frozen. */
const MOST_STALLS = 2;
/** The face is drawn 25 times a second; under this for a while and it steps down. */
const SLOW_FPS = 15;
const SLOW_FOR_MS = 4_000;
const WARM_UP_MS = 5_000;

const LADDER: Record<Exclude<AvatarTier, "none">, Quality[]> = {
  full: ["ultra", "high", "standard"],
  lite: ["high", "standard"],
};

/** The SDK is started once per page. */
let started: { appId: string; done: Promise<void> } | null = null;
function startSdk(kit: AvatarKit, appId: string, quality: Quality): Promise<void> {
  if (started?.appId === appId) return started.done;
  if (claimAvatarSdkMode("rtc") !== "ok") return Promise.reject(new Error("the avatar SDK is in use in its other mode"));
  const done = kit.AvatarSDK.initialize(appId, {
    drivingServiceMode: kit.DrivingServiceMode.rtc,
    renderQuality: kit.RenderQuality[quality],
  });
  const mine = { appId, done };
  started = mine;
  done.catch(() => {
    if (started === mine) started = null;
  });
  return done;
}

const rejectAfter = (ms: number, why: string): { promise: Promise<never>; cancel: () => void } => {
  let timer: ReturnType<typeof setTimeout>;
  const promise = new Promise<never>((_, reject) => {
    timer = setTimeout(() => reject(new Error(why)), ms);
  });
  promise.catch(() => undefined);
  return { promise, cancel: () => clearTimeout(timer) };
};

export class ClassFace implements RoomFacePlayer {
  status: ClassFaceStatus = "loading";
  private readonly host: HTMLDivElement;
  private view: View | null = null;
  private player: Player | null = null;
  private kit: AvatarKit | null = null;
  private done = false;
  private stalls = 0;
  private speaking = false;
  private steps: Quality[] = [];
  private slowSince = 0;
  private judgeFrom = 0;
  private pictureTimer: ReturnType<typeof setTimeout> | null = null;
  private sizeWatch: ResizeObserver | null = null;
  private placed: (() => void) | null = null;

  constructor(
    private readonly boot: FaceBoot,
    /** Told of every change of `status`. After `none` or `failed` this face is finished. */
    private readonly onStatus: (status: ClassFaceStatus) => void,
  ) {
    this.host = document.createElement("div");
    this.host.className = "size-full";
  }

  /** Get everything ready. True: attach it to the room. False: no face (the status says so). Never rejects. */
  async load(): Promise<boolean> {
    const limit = rejectAfter(LOAD_MS, "the face took too long to load");
    try {
      const tier = await avatarTier();
      if (this.done) return false;
      if (tier === "none") {
        this.finish("none");
        return false;
      }
      if (avatarSdkModeClashes("rtc")) throw new Error("the avatar SDK is in use in its other mode");
      this.steps = [...LADDER[tier]];
      const [kit, rtc] = await Promise.race([
        Promise.all([preloadAvatarKit(), import("@spatius/avatarkit-rtc")]), limit.promise,
      ]);
      if (this.done) return false;
      this.kit = kit;
      await Promise.race([startSdk(kit, this.boot.app_id, this.steps[0] as Quality), limit.promise]);
      const avatar = await Promise.race([
        // the compressed model for a weaker device: about 30% of the download
        kit.AvatarManager.shared.load(this.boot.avatar_id, undefined, tier === "lite"), limit.promise,
      ]);
      limit.cancel();
      // The first picture is drawn as the view is made, so it needs its place on the screen first.
      await this.inPlace();
      if (this.done) return false;
      const view = new kit.AvatarView(avatar, this.host);
      this.view = view;
      view.onFirstRendering = () => this.drawn();
      this.watchSpeed(view);
      this.awaitPicture();
      const player = new rtc.AvatarPlayer(new rtc.LiveKitProvider(), view, { logLevel: "warning" });
      player.on("conversation-state-changed", (state) => {
        this.speaking = String(state) === "speaking";
        if (this.speaking) this.stalls = 0;
      });
      player.on("stalled", () => {
        this.stalls += 1;
        if (this.stalls >= MOST_STALLS) this.fail("stalled");
      });
      player.on("error", (e) => this.fail(e));
      this.player = player;
      return !this.done;
    } catch (e: unknown) {
      this.fail(e);
      return false;
    } finally {
      limit.cancel();
    }
  }

  // ── for the room ──

  async attach(room: Room): Promise<void> {
    if (!this.player || this.done) throw new Error("the face is not ready");
    this.stalls = 0;
    await this.player.attach(room);
  }

  /** The drawing stays, at rest, ready for the next connection. */
  async detach(): Promise<void> {
    this.stalls = 0;
    this.speaking = false;
    await this.player?.detach();
  }

  // ── for the screen ──

  mount(container: HTMLElement | null): void {
    if (this.done) return;
    if (container) container.appendChild(this.host);
    else this.host.remove();
  }

  // ── endings ──

  /** Give the face up; the class goes on. */
  fail(why: unknown): void {
    if (this.done) return;
    console.warn("[ai class] going on without the face:", why instanceof Error ? why.message : why);
    this.finish("failed");
  }

  /** The class was left. */
  dispose(): void {
    if (!this.done) this.finish("none");
  }

  private finish(status: "none" | "failed"): void {
    this.done = true;
    this.status = status;
    if (this.pictureTimer !== null) clearTimeout(this.pictureTimer);
    this.sizeWatch?.disconnect();
    this.sizeWatch = null;
    this.placed?.(); // lets a waiting `load` go
    this.host.remove();
    const { player, view } = this;
    this.view = null;
    // Told first, so that the room lets go of the player; then the player, then the drawing.
    this.onStatus(status);
    void Promise.resolve(player?.detach())
      .catch(() => undefined)
      .then(() => {
        this.player = null;
        try {
          view?.dispose();
        } catch {
          /* already gone */
        }
      });
  }

  // ── inside ──

  /** Resolves once the host is on the page with a size (or the face is finished). */
  private inPlace(): Promise<void> {
    const placed = () => this.host.isConnected && this.host.clientWidth > 0 && this.host.clientHeight > 0;
    if (placed() || this.done) return Promise.resolve();
    return new Promise((resolve) => {
      this.placed = () => {
        this.sizeWatch?.disconnect();
        this.sizeWatch = null;
        this.placed = null;
        resolve();
      };
      this.sizeWatch = new ResizeObserver(() => {
        if (placed()) this.placed?.();
      });
      this.sizeWatch.observe(this.host);
    });
  }

  private drawn(): void {
    if (this.done || this.status === "drawn") return;
    if (this.pictureTimer !== null) clearTimeout(this.pictureTimer);
    this.pictureTimer = null;
    this.judgeFrom = performance.now() + WARM_UP_MS;
    this.status = "drawn";
    this.onStatus("drawn");
  }

  private awaitPicture(): void {
    this.pictureTimer = setTimeout(() => {
      if (this.done || this.status === "drawn") return;
      // A tab in the background draws nothing: count again from when it is looked at.
      if (document.hidden || !this.host.isConnected || !this.host.clientWidth) this.awaitPicture();
      else this.fail("no first picture");
    }, FIRST_PICTURE_MS);
  }

  /** A face that cannot keep up steps down in quality, and past the last step makes way for the picture. */
  private watchSpeed(view: View): void {
    const { controller } = view;
    controller.frameRateMonitorEnabled = true;
    controller.onFrameRateInfo = ({ fps }) => {
      const now = performance.now();
      const fair = this.status === "drawn" && this.speaking && !document.hidden && this.host.isConnected && now >= this.judgeFrom;
      if (!fair || fps >= SLOW_FPS) {
        this.slowSince = 0;
        return;
      }
      if (!this.slowSince) this.slowSince = now;
      if (now - this.slowSince < SLOW_FOR_MS) return;
      this.slowSince = 0;
      this.judgeFrom = now + WARM_UP_MS;
      this.steps.shift();
      const next = this.steps[0];
      if (next && this.kit) this.kit.AvatarSDK.setRenderQuality(this.kit.RenderQuality[next]);
      else this.fail("too slow");
    };
  }
}
