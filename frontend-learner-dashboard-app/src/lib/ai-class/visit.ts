/**
 * One visit to an AI class, from opening the page to leaving it: the door, the
 * pass, the room, the face, what is sent, coming back after a lost line, and
 * the report. No React here; `useAiClass` shows it to React, and the room and
 * the face are handed in, so all of this is tested without either.
 */
import { ClassRefusedError, type AiClassApi } from "./api";
import { classReducer, initialClassState, msUntil, serverNow, type ClassAction, type ClassState, type OutgoingDoubt } from "./class-state";
import type { AiClassController, ClassAssist, ClassDoor, ClassFaceStatus, ClassOwnTurn, ReportStatus } from "./controller";
import { deviceChoice, onDeviceChoice } from "./devices";
import { canListen, keepListening, Listener, listeningKept, type ListenerOptions, type ListenProblem } from "./listener";
import { LookRoom, type LookEvents, type LookLine } from "./look";
import type { MeetingLink } from "./meeting";
import { openEye, type OwnEye } from "./photos";
import {
  MAX_ANSWER_CHARS, MAX_DOUBT_CHARS, MAX_REPLY_CHARS, type AnswerMode, type ClassJoin, type ClassOutgoing, type ClassReaction,
  type ClassStatus, type ClassCallKind, type MyQuestion, type QuestionNow,
} from "./protocol";
import type { ClassRoom, ClassRoomEvents, Publishing, RoomFacePlayer, RoomPass } from "./room";
import { OwnSight, WALL_SHUT, WallSight, type SightLink, type WallShown } from "./sight";
import { LineWatch } from "./signal";
import { Outbox, type Ask, type Once } from "./wire";

export type VisitRoom = Pick<
  ClassRoom, "prepare" | "connect" | "setPlayer" | "send" | "unblockSound" | "leave" | "connected"
> & Partial<Pick<
  ClassRoom, "setSpeaker" | "setGuest" | "mountSpeaker" | "publish" | "mountOwn" | "ownSound" | "mountScreen" | "shareScreen" | "devicesChanged" | "sendPhoto"
>>;
export interface VisitFace extends RoomFacePlayer {
  load(): Promise<boolean>;
  mount(container: HTMLElement | null): void;
  fail(why: unknown): void;
  dispose(): void;
}

export interface VisitOptions {
  scheduleId: string;
  api: AiClassApi;
  makeRoom(events: ClassRoomEvents): VisitRoom;
  makeFace(boot: NonNullable<ClassJoin["face"]>, onStatus: (status: ClassFaceStatus) => void): VisitFace;
  /** Listens to an assistant for suggestions (a test hands in its own). */
  makeListener?(options: ListenerOptions): Pick<Listener, "hear" | "close">;
  /** Looks through the learner's own camera, and carries it live to an assistant (a test hands in its own). */
  openEye?(camera: MediaStream): OwnEye;
  makeLook?(events: LookEvents): LookLine;
  /** The class is given inside this meeting: nothing is heard, shown or shared from here. */
  meeting?: Pick<MeetingLink, "now" | "subscribe" | "openMic">;
  /** Called once per visit, when this person is let into the class: the moment to mark attendance. */
  onJoined?(join: ClassJoin): void;
}

const TICK_MS = 250;
const ASK_DOOR_MS = 30_000;
/** Refusals that staff can put right in a moment. In a meeting nobody comes to the door again: it is asked for them, this often. */
const MAY_CHANGE = new Set<string>(["off", "no_lesson", "credits"]);
const REFUSED_AGAIN_MS = 60_000;
/** Coming in waits this long for the face; after that the class starts and the face joins later. */
const FACE_HEAD_START_MS = 2_500;
/** A face that is late waits for a silence, but not for ever. */
const FACE_PATIENCE_MS = 20_000;
const COME_BACK_MS = [1_000, 2_000, 5_000, 10_000, 15_000];
const GIVE_UP_MS = 120_000;
/** A line that held this long was a good one: the next loss starts counting afresh. */
const HELD_MS = 10_000;
/** "One moment" for longer than this: ask whether the class is still on, this often. */
const MOMENT_LONG_MS = 20_000;
const MOMENT_ASK_MS = 10_000;
/** The goodbye is heard after the class is over. */
const GOODBYE_MS = 15_000;
/** The report comes through the room; fetched when it has not by now. */
const REPORT_WAIT_MS = 3_000;
const REPORT_TRIES = 6;
const REACTION_EVERY_MS = 1_000;
/** An answer is not sent again this long after the question's time. */
const ANSWER_GRACE_MS = 3_000;
/** Asked to speak to the class and heard nothing back for this long: the microphone is let go. */
const FLOOR_ASK_MS = 8_000;
const NOT_PUBLISHING: Publishing = { mic: false, camera: false, screen: false, problem: null };

/** The server said no for good. "busy" (no server sends it today) would only mean: try again in a moment. */
const saidNo = (e: unknown): e is ClassRefusedError => e instanceof ClassRefusedError && (e.detail.reason as string) !== "busy";

type AnswerMessage = Extract<ClassOutgoing, { type: "answer" }>;
/** What a learner sent and the teacher has not confirmed, as it goes to her: under the same name each time. */
const toAsk = (sent: OutgoingDoubt | null): Ask[] => {
  if (sent?.status !== "sending" || sent.ref === undefined) return [];
  const { text, spoken, ref, about } = sent;
  return [{ type: "doubt", text, ...(spoken ? { spoken } : {}), reply: true, ref, ...(about ? { about } : {}) }];
};
type Shown = Omit<
  AiClassController,
  "face" | "serverNow" | "join" | "retry" | "answer" | "askDoubt" | "tryAgain" | "readAnswer" | "closeAnswer" | "openPrivate" | "keepPrivate" | "askAgain" | "upvote" | "setHand" | "sayOnFloor" | "tellCamera" | "react" | "transcribe"
  | "unblockSound" | "leave" | "ownSound" | "speakerView" | "assist" | "ownTurn" | "meeting"
> & {
  faceStatus: ClassFaceStatus; speakerVideo: boolean; speakerScreen: boolean; floor: ClassAssist["floor"]; publishing: Publishing;
  comesBack: boolean; floorProblem: ClassAssist["problem"]; turn: ClassOwnTurn["status"]; turnProblem: boolean;
  suggesting: boolean; suggestProblem: ListenProblem | null; wall: WallShown;
};

const NOTHING_YET = (): Shown => ({
  stage: "loading", connection: "idle", problem: null, refusal: null, door: null, details: null, role: null, myName: null,
  state: initialClassState(), reportStatus: "none", summary: null, summaryStatus: "none", soundBlocked: false, signal: "good", heard: false, voiceLeft: true, teacherSpeaking: false,
  faceStatus: "none", speakerVideo: false, speakerScreen: false, floor: "none", publishing: NOT_PUBLISHING, comesBack: false, floorProblem: null,
  turn: "none", turnProblem: false, suggesting: false, suggestProblem: null, seen: false, wall: WALL_SHUT,
});

export class ClassVisit {
  private shown: Shown = NOTHING_YET();
  private controller: AiClassController;
  private listeners = new Set<() => void>();
  private outbox = new Outbox();
  /** Said while the class moves to another server, when nobody hears: what must not be lost waits here for the new one. */
  private waiting: Once[] = [];
  private answerMessage: AnswerMessage | null = null;

  private room: VisitRoom | null = null;
  private face: VisitFace | null = null;
  private faceLoaded = false;
  /** The face became ready after coming in: device time since when it waits for a quiet moment. */
  private faceWaitingSince: number | null = null;
  private faceContainer: HTMLElement | null = null;

  /** Goes up whenever this visit starts, stops or is left: whatever was under way then is ignored. */
  private life = 0;
  private running = false;
  private joinedOnce = false;
  private timers = new Map<string, ReturnType<typeof setTimeout>>();
  private ticker: ReturnType<typeof setInterval> | null = null;
  private lostSince: number | null = null;
  private lostTimes = 0;
  private connectedAt: number | null = null;
  private momentAskedAt = 0;
  private reactedAt = 0;
  /** Questions asked from this screen: each gets a name of its own. */
  private asked = 0;
  /** This device's seat in the room: its own voice is never played back to it. */
  private myIdentity: string | null = null;
  /** The way to the room server, as the class gave it with the last pass. */
  private server: Omit<RoomPass, "token"> | null = null;
  /** Whether this assistant was last live with their camera. */
  private liveCamera = false;
  /** This page has asked for the class, or had it, since it was opened. */
  private hadFloor = false;
  /** Turns what this assistant says into text, while they are live and want suggestions. */
  private listener: Pick<Listener, "hear" | "close"> | null = null;

  /** In a meeting: this person's own microphone, opened for the AI teacher to listen to and for nothing else. */
  private ownMic: MediaStreamTrack | null = null;
  private openingMic = false;

  /** What the class gave to draw the face with, kept for a light visit that becomes a full one. */
  private faceBoot: ClassJoin["face"] | null = null;
  private lines = { own: new LineWatch(), speaker: new LineWatch() };
  private unfollow: (() => void)[] = [];

  /** What an assistant sees of this learner, and what this assistant sees of the learners. */
  private readonly own: OwnSight;
  private readonly wall: WallSight;

  constructor(private readonly options: VisitOptions) {
    const link: SightLink = {
      say: (message) => {
        if (this.isOver()) return;
        this.outbox.add(message);
        this.pump();
      },
      sendPhoto: (to, jpeg) => this.room?.sendPhoto?.(to, jpeg),
      server: () => this.server,
      makeLook: options.makeLook ?? ((events) => new LookRoom(events)),
    };
    this.own = new OwnSight({
      ...link, openEye: options.openEye ?? openEye, light: () => deviceChoice().light, onSeen: (seen) => this.show({ seen }),
    });
    this.wall = new WallSight({
      ...link, onChange: (wall) => this.show({ wall }),
      nameOf: (identity) => this.learner(identity)?.name ?? null,
    });
    this.controller = this.build();
  }

  // ── for React ────────────────────────────────────────────────────────────

  subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };

  /** The same object until something changes. */
  get = (): AiClassController => this.controller;

  /** Open the visit. May be started again after `stop`. */
  start(): void {
    if (this.running) return;
    this.running = true;
    this.joinedOnce = false;
    this.life += 1;
    this.shown = { ...NOTHING_YET(), suggesting: listeningKept(this.options.scheduleId) };
    this.changed();
    this.startTicking();
    this.unfollow = [onDeviceChoice(this.devicesChanged)];
    const { meeting } = this.options;
    if (meeting) {
      this.unfollow.push(meeting.subscribe(() => {
        this.changed();
        this.listen(); // muted in the meeting: she stops listening at once
      }));
    }
    if (typeof window !== "undefined" && typeof window.addEventListener === "function") {
      window.addEventListener("online", this.backOnline);
      this.unfollow.push(() => window.removeEventListener("online", this.backOnline));
    }
    if (typeof document !== "undefined") {
      document.addEventListener("visibilitychange", this.own.screenChanged);
      this.unfollow.push(() => document.removeEventListener("visibilitychange", this.own.screenChanged));
    }
    void this.askDoor();
  }

  /** The page is going away: everything is released. */
  stop(): void {
    if (!this.running) return;
    this.running = false;
    this.unfollow.forEach((stop) => stop());
    this.unfollow = [];
    this.release();
  }

  // ── the door ─────────────────────────────────────────────────────────────

  private async askDoor(): Promise<void> {
    const { life } = this;
    this.cancel("door");
    let status: ClassStatus;
    try {
      status = await this.options.api.status(this.options.scheduleId);
    } catch (e) {
      if (life !== this.life || !this.atTheDoor()) return;
      if (e instanceof ClassRefusedError) this.refused(e);
      else if (this.shown.stage === "loading") this.show({ stage: "error", problem: "unreachable" });
      else this.later("door", ASK_DOOR_MS, () => void this.askDoor());
      return;
    }
    if (life !== this.life || !this.atTheDoor()) return;
    this.readClock(status.server_ms);
    this.show({
      role: status.role,
      door: {
        state: status.state, opensAtMs: status.opens_at_ms, startsAtMs: status.starts_at_ms, closesAtMs: status.closes_at_ms,
      },
      details: {
        title: status.title, teacherName: status.teacher_name ?? null, teacherAvatarFileId: status.teacher_avatar_file_id ?? null,
        language: status.language ?? null, minutes: status.minutes ?? null, startsAtMs: status.starts_at_ms,
        recorded: status.recorded === true, replay: status.replay === true,
        camera: status.camera ?? "off", showNames: status.show_names === true,
        led: status.led === true, bare: status.open === true,
      },
    });
    switch (status.state) {
      case "not_open":
        this.show({ stage: "waiting", refusal: null });
        this.askWhenOpen(status.opens_at_ms);
        return;
      case "open":
      case "live":
        this.show({ stage: "ready", refusal: null });
        this.later("door", ASK_DOOR_MS, () => void this.askDoor());
        return;
      case "cancelled":
        // Called off in the middle: what was taught has its report. (One taken off the timetable after it
        // was given to its end is simply over: the class's own end reason says which.)
        if (status.given) this.toOver(status.end_reason ?? "cancelled", true);
        else this.show({ stage: "refused", refusal: { reason: "cancelled" } });
        return;
      case "unavailable":
        // Staff may still give it a lesson: look again now and then.
        this.show({ stage: "refused", refusal: { reason: status.reason === "no_lesson" ? "no_lesson" : "off" } });
        this.later("door", ASK_DOOR_MS, () => void this.askDoor());
        return;
      case "ended":
        this.toOver(status.end_reason ?? null, status.given ?? null);
        return;
      case "missed":
        this.toOver("missed", false);
        return;
    }
  }

  private atTheDoor(): boolean {
    const { stage } = this.shown;
    return stage === "loading" || stage === "waiting" || stage === "ready"
      || (stage === "refused" && (this.shown.door?.state === "unavailable" || this.options.meeting !== undefined));
  }

  /** The whole batch waits here: the doors are asked about a moment apart. */
  private askWhenOpen(opensAtMs: number | null | undefined): void {
    const untilOpen = opensAtMs == null ? ASK_DOOR_MS : msUntil(this.shown.state, opensAtMs, Date.now()) + 300 + Math.random() * 1_500;
    this.later("door", Math.min(ASK_DOOR_MS, untilOpen), () => void this.askDoor());
  }

  private refused(e: ClassRefusedError): void {
    const { detail } = e;
    if (detail.reason === "not_open") {
      if (detail.server_ms !== undefined) this.readClock(detail.server_ms);
      const door: ClassDoor = {
        state: "not_open", opensAtMs: detail.opens_at_ms ?? this.shown.door?.opensAtMs ?? null,
        startsAtMs: this.shown.door?.startsAtMs ?? null, closesAtMs: this.shown.door?.closesAtMs ?? null,
      };
      this.show({ stage: "waiting", door, connection: "idle" });
      this.askWhenOpen(door.opensAtMs);
    } else if (e.isOver && (detail.reason !== "cancelled" || this.shown.stage === "in")) {
      // (Also called off while their line was down: whoever was in the class sees what became of what they wrote.)
      this.toOver(detail.reason === "cancelled" ? "cancelled" : null, this.shown.state.phase !== "lobby" || null);
    } else {
      this.letGo();
      this.show({ stage: "refused", refusal: detail, connection: "idle", problem: null });
      if (this.options.meeting && MAY_CHANGE.has(detail.reason)) {
        // (The whole batch was refused together: a little apart.)
        this.later("door", REFUSED_AGAIN_MS * (0.8 + Math.random() * 0.4), () => void this.askDoor());
      }
    }
  }

  // ── coming in ────────────────────────────────────────────────────────────

  private join = async (): Promise<void> => {
    if (!this.running || (this.shown.stage !== "ready" && this.shown.stage !== "left")) return;
    const { life } = this;
    this.cancel("door");
    this.startTicking();
    const room = this.options.makeRoom(this.roomEvents(life));
    this.room = room;
    room.prepare(); // still inside the tap
    this.show({ stage: "joining", problem: null, refusal: null });
    let pass: ClassJoin;
    try {
      pass = await this.options.api.join(this.options.scheduleId);
    } catch (e) {
      if (life !== this.life) return;
      this.letGo();
      if (saidNo(e)) this.refused(e);
      else {
        this.show({ stage: "ready", problem: "unreachable" });
        this.later("door", ASK_DOOR_MS, () => void this.askDoor());
      }
      return;
    }
    if (life !== this.life) return;
    this.takePass(pass);
    this.show({ stage: "in", connection: "connecting" });
    if (!this.joinedOnce) {
      this.joinedOnce = true;
      this.options.onJoined?.(pass);
    }
    await this.startFace(pass, life);
    if (life !== this.life || this.isOver()) return;
    await this.connect(pass, life);
  };

  private takePass(pass: ClassJoin): void {
    this.myIdentity = pass.identity;
    this.server = { url: pass.room.url, iceServers: pass.room.ice_servers };
    this.readClock(pass.server_ms);
    this.show({
      role: pass.role, myName: pass.name,
      details: {
        title: pass.class.title, teacherName: pass.class.teacher_name, teacherAvatarFileId: pass.class.teacher_avatar_file_id,
        language: pass.class.language, minutes: pass.class.minutes, startsAtMs: pass.class.starts_at_ms,
        recorded: pass.class.recorded === true, replay: false,
        camera: pass.class.camera ?? "off", showNames: pass.class.show_names === true,
        led: pass.class.led === true, bare: pass.class.open === true,
      },
    });
  }

  /** Give the face a short head start: attached before the room connects, it costs no rebuild. */
  private async startFace(pass: ClassJoin, life: number): Promise<void> {
    this.faceBoot = pass.face ?? null;
    if (!pass.face || deviceChoice().light) return;
    await this.loadFace(pass.face, life);
  }

  private async loadFace(boot: NonNullable<ClassJoin["face"]>, life: number): Promise<void> {
    const face = this.options.makeFace(boot, (status) => {
      if (this.face !== face) return;
      if (status === "failed" || status === "none") {
        this.faceLoaded = false;
        this.faceWaitingSince = null;
        this.room?.setPlayer(null);
      }
      this.show({ faceStatus: status });
    });
    this.face = face;
    this.faceLoaded = false;
    this.faceWaitingSince = null;
    this.show({ faceStatus: "loading" });
    face.mount(this.faceContainer);
    let waiting = true;
    const loaded = face.load().then((ok) => {
      if (!ok || this.face !== face || life !== this.life) return;
      this.faceLoaded = true;
      if (!waiting) this.faceWaitingSince = Date.now();
    });
    await Promise.race([loaded, new Promise<void>((resolve) => this.later("face", FACE_HEAD_START_MS, resolve))]);
    this.cancel("face");
    waiting = false;
  }

  /** Light: the face is let go (it is a big download and a steady stream). Not light any more: it comes as a late one does. */
  private devicesChanged = (): void => {
    void this.room?.devicesChanged?.();
    if (this.shown.stage !== "in") return;
    const { face, faceBoot, life } = this;
    if (deviceChoice().light) {
      if (!face) return;
      this.face = null;
      this.faceLoaded = false;
      this.faceWaitingSince = null;
      this.room?.setPlayer(null);
      this.show({ faceStatus: "none" });
      face.dispose();
    } else if (!face && faceBoot && !this.isOver()) {
      void this.loadFace(faceBoot, life).then(() => {
        if (life === this.life && this.faceLoaded && this.faceWaitingSince === null) this.faceWaitingSince = Date.now();
      });
    }
  };

  /** The device has internet again: come back now rather than at the next try, or instead of waiting for a tap. */
  private backOnline = (): void => {
    const { stage, connection, problem } = this.shown;
    if (stage !== "in" || problem === "elsewhere") return;
    if (connection === "lost") this.retry();
    else if (this.timers.has("back")) {
      this.cancel("back");
      void this.comeBack();
    }
  };

  /** The late face makes the connection anew (two to three quiet seconds): not over a question, a turn to speak, or her words. */
  private bringLateFace(now: number): void {
    if (this.faceWaitingSince === null || !this.face || !this.room?.connected || this.shown.stage !== "in") return;
    const { state, teacherSpeaking } = this.shown;
    if (!state.snapshotSeen || state.question || state.floor.mine || state.oneMoment) return;
    if (teacherSpeaking && now - this.faceWaitingSince < FACE_PATIENCE_MS) return;
    this.faceWaitingSince = null;
    this.room.setPlayer(this.face);
  }

  private async connect(pass: ClassJoin, life: number): Promise<void> {
    const { room } = this;
    if (!room) return;
    this.faceWaitingSince = null; // whatever is ready now goes with this connection
    const player = this.faceLoaded ? this.face : null;
    try {
      await room.connect({ url: pass.room.url, token: pass.room.token, iceServers: pass.room.ice_servers }, player);
    } catch {
      if (life === this.life && this.room === room) this.lineLost("dropped");
      return;
    }
    if (life === this.life && this.faceLoaded && !player) this.faceWaitingSince = Date.now();
  }

  // ── the room ─────────────────────────────────────────────────────────────

  private roomEvents(life: number): ClassRoomEvents {
    const live = () => life === this.life && this.room !== null;
    return {
      onEvent: (event) => {
        if (!live()) return;
        this.dispatch({ type: "event", event, at: Date.now() });
        if (event.type === "look") this.own.onLook(event);
        else if (event.type === "looking") this.wall.onLooking(event);
        else if (event.type === "snapshot") {
          // The class has just met this seat (again), and knows nothing of its camera.
          this.sayCamera();
          this.own.sayAgain();
          this.followSight();
          this.sayClosed(event.my_questions ?? []);
        } else if (event.type === "my_doubt") this.sayClosed([event]);
      },
      onPhoto: (from, jpeg) => {
        if (live() && this.learner(from)) this.wall.onPhoto(from, jpeg);
      },
      onConnected: () => {
        if (!live()) return;
        this.connectedAt = Date.now();
        this.cancel("back");
        this.outbox.connected();
        this.show({ connection: "connected", problem: null });
        this.dispatch({ type: "connected", at: Date.now() });
        // A room made anew knows nothing yet of where the pictures go, or of who is speaking.
        this.room?.mountSpeaker?.(this.speakerContainer);
        this.room?.mountScreen?.(this.screenContainer);
        this.room?.mountOwn?.(this.ownContainer);
        this.followSpeaker();
        this.followGuest();
        if (this.shown.floor === "mine" && !this.options.meeting) {
          void this.room?.publish?.({ mic: true, camera: this.shown.state.speaker?.camera === true });
        }
        this.pump();
      },
      onReconnecting: () => {
        if (live() && !this.isOver()) this.show({ connection: "reconnecting", teacherSpeaking: false });
      },
      onLost: (why) => {
        if (live()) this.lineLost(why);
      },
      onTeacherSeat: (present) => {
        if (!live()) return;
        if (present) this.dispatch({ type: "teacher_joined", at: Date.now() });
        // Before the first snapshot she may simply not have come in yet.
        else if (this.shown.state.snapshotSeen) this.dispatch({ type: "teacher_left", at: Date.now() });
        this.pump();
      },
      onSpeaking: (teacherSpeaking) => {
        if (live()) this.show({ teacherSpeaking });
      },
      onLine: (whose, poor) => {
        if (live()) this.lines[whose].hear(poor, Date.now());
      },
      onSoundBlocked: (soundBlocked) => {
        if (live()) this.show({ soundBlocked });
      },
      onFaceTrouble: () => {
        if (live()) this.face?.fail("the room gave it up");
      },
      onSpeakerVideo: (speakerVideo) => {
        if (live()) this.show({ speakerVideo });
      },
      onSpeakerScreen: (speakerScreen) => {
        if (live()) this.show({ speakerScreen });
      },
      onPublishing: (publishing) => {
        if (live()) this.show({ publishing });
      },
      isOver: () => !live() || this.isOver() || this.shown.state.ending,
    };
  }

  private isOver(): boolean {
    return this.shown.state.phase === "ended" || this.shown.stage !== "in";
  }

  /** The connection is gone and will not come back by itself: a fresh pass, again and again for a while. */
  private lineLost(why: "dropped" | "elsewhere"): void {
    this.loseLine(why);
    this.followSight();
  }

  private loseLine(why: "dropped" | "elsewhere"): void {
    this.show({ teacherSpeaking: false });
    if (this.isOver()) {
      this.show({ connection: "idle" });
      return;
    }
    if (why === "elsewhere") {
      this.show({ connection: "lost", problem: "elsewhere" });
      return;
    }
    const now = Date.now();
    if (this.connectedAt !== null && now - this.connectedAt >= HELD_MS) {
      this.lostSince = null;
      this.lostTimes = 0;
    }
    const everConnected = this.connectedAt !== null || this.shown.state.snapshotSeen;
    this.connectedAt = null;
    this.lostSince ??= now;
    if (now - this.lostSince >= GIVE_UP_MS) {
      this.show({ connection: "lost", problem: "lost" });
      return;
    }
    this.show({ connection: everConnected ? "reconnecting" : "connecting" });
    const wait = COME_BACK_MS[Math.min(this.lostTimes, COME_BACK_MS.length - 1)] as number;
    this.lostTimes += 1;
    // A whole class loses its line together: they come back a little apart.
    this.later("back", wait * (1 + Math.random() * 0.25), () => void this.comeBack());
  }

  private async comeBack(): Promise<void> {
    const { life } = this;
    if (this.shown.stage !== "in") return;
    let pass: ClassJoin;
    try {
      pass = await this.options.api.join(this.options.scheduleId);
    } catch (e) {
      if (life !== this.life || this.isOver()) return;
      if (saidNo(e) && e.detail.reason !== "not_open") this.refused(e);
      else this.lineLost("dropped");
      return;
    }
    if (life !== this.life || this.isOver()) return;
    this.takePass(pass);
    await this.connect(pass, life);
  }

  // ── the end ──────────────────────────────────────────────────────────────

  /** The teacher said so: stay for the goodbye. */
  private ended(): void {
    this.cancel("back");
    this.show({ stage: "over", problem: null, reportStatus: this.reportNow() });
    this.later("goodbye", GOODBYE_MS, () => {
      this.letGo();
      this.show({ connection: "idle", teacherSpeaking: false, soundBlocked: false });
    });
    if (this.shown.reportStatus === "loading") this.later("report", REPORT_WAIT_MS, () => void this.fetchReport(1));
    // Written down a moment after the class is told that it is over.
    if (this.startSummary()) this.later("summary", REPORT_WAIT_MS, () => void this.fetchSummary(1));
  }

  private isStaff = (): boolean => this.shown.state.staff || this.shown.role === "staff" || this.shown.role === "assistant";

  /** Whether there is a summary of the class to get for this person. */
  private startSummary(): boolean {
    if (!this.isStaff() || !this.options.api.classSummary || this.shown.summary) return false;
    this.show({ summaryStatus: "loading" });
    return true;
  }

  private async fetchSummary(attempt: number): Promise<void> {
    const { life } = this;
    const { api, scheduleId } = this.options;
    this.cancel("summary");
    const again = () => {
      if (attempt < REPORT_TRIES) this.later("summary", REPORT_WAIT_MS, () => void this.fetchSummary(attempt + 1));
      else this.show({ summaryStatus: "error" });
    };
    try {
      const summary = await api.classSummary?.(scheduleId);
      if (life !== this.life || !summary) return;
      if (summary.state === "live") again(); // still being written down
      else if (summary.state === "ended" && summary.started_at_ms) this.show({ summary, summaryStatus: "ready" });
      else this.show({ summaryStatus: "missing" });
    } catch (e) {
      if (life !== this.life) return;
      if (e instanceof ClassRefusedError) this.show({ summaryStatus: "missing" });
      else again();
    }
  }

  private reportNow(): ReportStatus {
    if (this.shown.state.report) return "ready";
    return this.isStaff() ? "missing" : "loading";
  }

  /** The server says so, and this device was not told by the teacher (or was not there). */
  private toOver(reason: string | null, given: boolean | null = null): void {
    this.letGo();
    this.dispatchQuietly({ type: "over", reason, given, at: Date.now() });
    const report = reason === "missed" ? "missing" : this.reportNow();
    this.show({ stage: "over", connection: "idle", problem: null, refusal: null, reportStatus: report, teacherSpeaking: false, soundBlocked: false });
    if (report === "loading") void this.fetchReport(1);
    if (reason !== "missed" && this.startSummary()) void this.fetchSummary(1);
  }

  private async fetchReport(attempt: number): Promise<void> {
    const { life } = this;
    this.cancel("report");
    const again = () => {
      if (attempt < REPORT_TRIES) this.later("report", REPORT_WAIT_MS, () => void this.fetchReport(attempt + 1));
      else this.show({ reportStatus: "error" });
    };
    try {
      const report = await this.options.api.myReport(this.options.scheduleId);
      if (life !== this.life || this.shown.reportStatus !== "loading") return;
      if (report.state !== "ended") {
        again(); // still being written down
        return;
      }
      this.dispatchQuietly({ type: "report", report, at: Date.now() });
      this.show({ reportStatus: report.result ? "ready" : "missing", myName: report.name || this.shown.myName });
    } catch (e) {
      if (life !== this.life || this.shown.reportStatus !== "loading") return;
      if (e instanceof ClassRefusedError) this.show({ reportStatus: "missing" });
      else again();
    }
  }

  // ── what the learner does ────────────────────────────────────────────────

  private retry = (): void => {
    if (!this.running) return;
    const { stage, connection, reportStatus } = this.shown;
    if (stage === "error" || stage === "refused") {
      this.show({ stage: "loading", problem: null, refusal: null });
      void this.askDoor();
    } else if (stage === "in" && connection === "lost") {
      this.lostSince = null;
      this.lostTimes = 0;
      this.show({ connection: "reconnecting", problem: null });
      void this.comeBack();
    } else if (stage === "over" && reportStatus === "error") {
      this.show({ reportStatus: "loading" });
      void this.fetchReport(1);
    } else if (stage === "over" && this.shown.summaryStatus === "error") {
      this.show({ summaryStatus: "loading" });
      void this.fetchSummary(1);
    }
  };

  private answer = (given: { choice: number } | { text: string; spoken?: boolean }): void => {
    const q = this.shown.state.question;
    if (!q) return;
    const roundId = q.round.round_id;
    const at = Date.now();
    let message: AnswerMessage;
    if ("choice" in given) message = { type: "answer", round_id: roundId, choice: given.choice };
    else {
      const text = given.text.trim().slice(0, MAX_ANSWER_CHARS);
      if (!text) return;
      message = { type: "answer", round_id: roundId, text, ...(given.spoken ? { spoken: true } : {}) };
    }
    const taken = this.dispatch({ type: "answer", roundId, choice: message.choice, text: message.text, spoken: message.spoken, at });
    if (!taken) return;
    this.answerMessage = message;
    this.pump();
  };

  private askDoubt = (said: string, spoken = false, about?: string): void => {
    const text = said.trim().slice(0, MAX_DOUBT_CHARS);
    if (!text || this.isOver()) return;
    this.dispatch({ type: "doubt", text, spoken, ref: `${Date.now()}-${(this.asked += 1)}`, about, at: Date.now() });
    this.pump();
  };

  private tryAgain = (ref: string): void => {
    if (!this.isOver() && this.dispatch({ type: "doubt_retry", ref, at: Date.now() })) this.pump();
  };

  /** For what must not be lost: while the class moves to another server it waits for that one. */
  private sayWhenHeard(message: Once): void {
    if (this.isOver()) return;
    if (this.shown.state.oneMoment) this.waiting.push(message);
    else {
      this.outbox.add(message);
      this.pump();
    }
  }

  private readAnswer = (id: string): void => void this.dispatch({ type: "answer_read", id, at: Date.now() });

  private closeAnswer = (id: string): void => {
    const question = this.shown.state.doubts.own.find((q) => q.id === id);
    this.dispatch({ type: "answer_closed", id, at: Date.now() });
    if (question) this.sayClosed([question]);
  };

  /**
   * Private messages the teacher speaks of. One that was put away here is on every screen of theirs that comes
   * in anew until she knows (she may not have heard it the first time).
   */
  private sayClosed(told: Pick<MyQuestion, "id">[]): void {
    for (const { id } of told) {
      const question = this.shown.state.doubts.own.find((q) => q.id === id);
      if (question?.closed && question.state === "care") this.sayWhenHeard({ type: "doubt_close", doubt_id: id, answered: question.by === "staff" });
    }
  }

  private openPrivate = (): void => void this.dispatch({ type: "private_opened", at: Date.now() });

  private keepPrivate = (empty: boolean): void => void this.dispatch({ type: "private_kept", empty, at: Date.now() });

  private askAgain = (id: string): void => {
    if (this.isOver() || !this.dispatch({ type: "doubt_again", id, at: Date.now() })) return;
    this.outbox.add({ type: "doubt_again", doubt_id: id });
    this.pump();
  };

  private upvote = (doubtId: string): void => {
    if (this.isOver() || !this.dispatch({ type: "upvote", doubtId, at: Date.now() })) return;
    this.outbox.add({ type: "upvote", doubt_id: doubtId, reply: true });
    this.pump();
  };

  private setHand = (up: boolean): void => {
    if (this.isOver()) return;
    this.dispatch({ type: "hand", up, at: Date.now() });
    this.outbox.add({ type: "hand", up });
    this.pump();
  };

  private sayOnFloor = (said: string): void => {
    const text = said.trim().slice(0, MAX_DOUBT_CHARS);
    const turn = this.shown.state.floor.mine;
    if (!text || !turn || turn.said) return;
    this.dispatch({ type: "floor_said", at: Date.now() });
    this.outbox.add({ type: "floor_say", text, reply: true });
    this.pump();
  };

  private camera: { on: boolean; ask: boolean } | null = null;

  private tellCamera = (camera: MediaStream | null, ask: boolean): void => {
    this.own.setCamera(camera);
    const on = camera !== null;
    if (this.camera?.on === on && this.camera.ask === ask) return;
    this.camera = { on, ask };
    this.sayCamera();
  };

  private sayCamera(): void {
    const { state, details } = this.shown;
    if (!this.camera || !state.snapshotSeen || state.staff || this.isOver() || (details?.camera ?? "off") === "off") return;
    this.outbox.add({ type: "camera", on: this.camera.on, ...(this.camera.ask ? { ask: true } : {}) });
    this.pump();
  }

  /** Somebody who came to the class to learn, as an assistant is told of them. */
  private learner = (identity: string) => this.shown.state.roster?.people.find((person) => person.identity === identity) ?? null;

  /**
   * Who sees whom follows how the class stands, however it came to stand so. Nobody is seen while the line
   * is down, while the class moves to another server, before it knows this seat, or once it is over; and
   * never in a class that asks for no camera.
   */
  private followSight(): void {
    const { state, connection, details } = this.shown;
    const on = !this.isOver() && connection === "connected" && state.snapshotSeen && !state.oneMoment && !state.ending
      && (details?.camera ?? "off") !== "off";
    this.own.follow(on && !state.staff, state.watched);
    this.wall.follow(on && state.assistant, state.watched, this.myIdentity);
  }

  private react = (emoji: ClassReaction): void => {
    const now = Date.now();
    if (this.isOver() || !this.room?.connected || now - this.reactedAt < REACTION_EVERY_MS) return;
    this.reactedAt = now;
    this.outbox.add({ type: "reaction", emoji });
    this.pump();
  };

  private transcribe = async (recording: Blob): Promise<string> => {
    const life = this.life;
    try {
      return (await this.options.api.speechToText(this.options.scheduleId, recording)).transcript.trim();
    } catch (e: unknown) {
      // Used up for this class: the microphone is not offered again (the error still says so in the server's words).
      if (life === this.life && e instanceof ClassRefusedError && e.detail.reason === "voice_limit") this.show({ voiceLeft: false });
      throw e;
    }
  };

  private unblockSound = async (): Promise<void> => {
    await this.room?.unblockSound();
  };

  private ownSound = (): MediaStreamTrack | null => this.room?.ownSound?.() ?? null;

  private leave = (): void => {
    if (!this.running) return;
    this.release();
    this.show({ stage: "left", connection: "idle", problem: null, soundBlocked: false, teacherSpeaking: false });
  };

  // ── the assistant ────────────────────────────────────────────────────────

  private control(message: Extract<ClassOutgoing, { type: "control" }>): void {
    if (this.isOver() || !this.shown.state.assistant) return;
    this.outbox.add(message);
    this.pump();
  }

  /** Whose voice and picture this device plays, and whether this assistant still has the room. */
  private followSpeaker(): void {
    const { state, floor } = this.shown;
    const speaker = state.speaker?.identity ?? null;
    const mine = speaker !== null && speaker === this.myIdentity;
    this.room?.setSpeaker?.(mine ? null : speaker);
    if (mine && floor === "asking") {
      this.cancel("floor");
      this.show({ floor: "mine" });
    } else if (mine && floor === "none" && this.options.meeting && !this.hadFloor) {
      // In a meeting they speak there, so a page that was opened again took nothing from the class:
      // it is still theirs. (Handing it back for them would set the AI teacher talking over them.)
      this.hadFloor = true;
      this.show({ floor: "mine", floorProblem: null });
    } else if (mine && floor === "none") {
      // The class still names this seat (the page was opened again while speaking), and this device
      // is sending nothing: the room goes back to the AI teacher rather than sit in silence.
      this.control({ type: "control", action: "give_back" });
    } else if (!mine && floor === "mine") {
      // Handed back, ended, or taken back by the class (this device was away too long).
      this.letFloorGo();
    } else if (floor === "asking" && state.controlNote?.action === "take_floor" && state.controlNote.reason) {
      this.letFloorGo();
      this.show({ comesBack: false });
    }
  }

  /**
   * In a class this person leads they are live until they say otherwise: when the AI teacher is done with
   * what she was called for, or the class moved to another server, their microphone comes back on.
   */
  private comeBackLive(): void {
    const { state, floor, comesBack } = this.shown;
    // (In a meeting they are heard there all along.)
    if (this.options.meeting || !comesBack || floor !== "none" || !state.led || state.speaker || state.call || state.oneMoment || state.ending) return;
    if (state.phase === "lobby" || this.isOver() || !this.room?.connected) return;
    void this.takeFloor(this.liveCamera);
  }

  /** Which learner this device plays, and whether this learner's own turn is on or over. */
  private followGuest(): void {
    const { guest } = this.shown.state;
    const mine = guest !== null && guest.identity === this.myIdentity;
    this.room?.setGuest?.(guest !== null && guest.on && !mine ? guest.identity : null);
    if (mine && this.shown.turn === "none") this.show({ turn: "asked", turnProblem: false });
    else if (!mine && this.shown.turn !== "none") this.turnOver();
  }

  private turnNow = (): ClassOwnTurn["status"] => this.shown.turn;

  private turnOver(): void {
    const { turn } = this.shown;
    this.show({ turn: "none", turnProblem: false });
    if (turn === "opening" || turn === "live") void this.room?.publish?.({ mic: false, camera: false });
  }

  /** The microphone is only ever opened by this learner's own tap. */
  private acceptTurn = async (): Promise<void> => {
    const { room } = this;
    if (!room?.publish || this.isOver() || this.shown.turn !== "asked") return;
    this.show({ turn: "opening", turnProblem: false });
    const sending = await room.publish({ mic: true, camera: false });
    if (this.room !== room || this.turnNow() !== "opening") return;
    if (!sending.mic) {
      void room.publish({ mic: false, camera: false });
      this.show({ turn: "asked", turnProblem: true });
      return;
    }
    this.show({ turn: "live" });
    this.outbox.add({ type: "guest_mic", on: true });
    this.pump();
  };

  private finishTurn = (): void => {
    if (this.shown.turn === "none") return;
    // The microphone goes off here and now (`turnOver`), without waiting for the teacher's word.
    this.dispatchQuietly({ type: "turn_done", at: Date.now() });
    this.outbox.add({ type: "guest_mic", on: false });
    this.pump();
  };

  private floorNow = (): ClassAssist["floor"] => this.shown.floor;

  private letFloorGo(): void {
    this.cancel("floor");
    // Where the AI teacher leads, whoever hands back (or was away too long) stays off.
    this.show({ floor: "none", ...(this.shown.state.led ? {} : { comesBack: false }) });
    if (!this.options.meeting) void this.room?.publish?.({ mic: false, camera: false });
  }

  private takeFloor = async (camera: boolean): Promise<void> => {
    const { room } = this;
    if (!room?.publish || this.isOver() || !this.shown.state.assistant || this.shown.floor !== "none") return;
    if (this.shown.state.speaker && this.shown.state.speaker.identity !== this.myIdentity) return;
    const { meeting } = this.options;
    this.liveCamera = camera && !meeting;
    this.hadFloor = true;
    this.show({ floor: "asking", floorProblem: null, comesBack: !meeting });
    // In a meeting they speak there: here the AI teacher only stops for them.
    const sending = meeting ? { mic: true, camera: false } : await room.publish({ mic: true, camera });
    if (this.room !== room || this.floorNow() !== "asking") return;
    if (!sending.mic) {
      // No microphone: nobody would hear them, so the AI teacher keeps the room. Why is kept apart from
      // what is being sent: switching the camera off again reports "nothing sent, no problem" a moment later.
      this.letFloorGo();
      this.show({ floorProblem: "mic", comesBack: false });
      return;
    }
    this.control({ type: "control", action: "take_floor", camera: sending.camera });
    this.later("floor", FLOOR_ASK_MS, () => {
      if (this.shown.floor !== "asking") return;
      this.letFloorGo();
      this.show({ floorProblem: "no_answer", comesBack: false });
    });
  };

  private setCamera = async (on: boolean): Promise<void> => {
    const { room } = this;
    if (!room?.publish || this.options.meeting || this.shown.floor !== "mine") return;
    const sending = await room.publish({ mic: true, camera: on });
    if (this.room === room && this.shown.floor === "mine") {
      this.liveCamera = sending.camera;
      this.control({ type: "control", action: "take_floor", camera: sending.camera });
    }
  };

  private setScreen = async (on: boolean): Promise<void> => {
    // Only somebody who has the room shares a screen. What is really sent comes back through `onPublishing`.
    if (this.shown.floor !== "mine" || this.options.meeting) return;
    await this.room?.shareScreen?.(on);
  };

  private giveBack = (): void => {
    if (this.shown.floor === "none") return;
    this.control({ type: "control", action: "give_back" });
    this.letFloorGo();
    this.show({ comesBack: false });
  };

  private askNow = (question: QuestionNow): void => {
    const prompt = question.prompt.trim();
    const options = question.options.map((o) => o.trim()).filter(Boolean);
    if (!prompt) return;
    this.control({
      type: "control", action: "ask_now", prompt, options,
      ...(question.correct !== undefined && options.length ? { correct: question.correct } : {}),
      ...(question.seconds ? { seconds: question.seconds } : {}),
    });
  };

  private setSuggest = (on: boolean): void => {
    if (on === this.shown.suggesting) return;
    keepListening(this.options.scheduleId, on);
    this.show({ suggesting: on, suggestProblem: null });
    this.listen();
  };

  /** Listen exactly while this person is live, on this device, and lets the AI teacher listen. */
  private listen(): void {
    const { suggesting, floor, state } = this.shown;
    const read = this.options.api.listen;
    if (!suggesting || !read || this.isOver()) {
      this.letMicGo();
      this.listener?.close();
      this.listener = null;
      return;
    }
    const taught = state.phase !== "lobby" && this.room?.connected === true;
    const sound = this.options.meeting
      ? this.meetingSound(taught && (state.led ? !state.call?.on : floor === "mine"))
      : floor === "mine" && taught ? (this.room?.ownSound?.() ?? null) : null;
    if (!this.listener) {
      if (!sound) return;
      const make = this.options.makeListener ?? ((options: ListenerOptions) => new Listener(options));
      this.listener = make({
        read,
        onWords: (text) => this.control({ type: "control", action: "heard", text }),
        onProblem: (problem) => {
          if (problem === "unavailable") keepListening(this.options.scheduleId, false);
          this.show({ suggestProblem: problem, ...(problem === "unavailable" ? { suggesting: false } : {}) });
        },
      });
    }
    this.listener.hear(sound);
  }

  /** Their own microphone, while they teach in the meeting with it on. Off there = off here, and let go. */
  private meetingSound(teaching: boolean): MediaStreamTrack | null {
    const { meeting } = this.options;
    if (!meeting || !teaching || !meeting.now().mic) {
      this.letMicGo();
      return null;
    }
    if (this.ownMic?.readyState === "live") return this.ownMic;
    this.ownMic = null;
    if (!this.openingMic) {
      const { life } = this;
      this.openingMic = true;
      void meeting.openMic().then((track) => {
        this.openingMic = false;
        if (life !== this.life || !this.shown.suggesting || !meeting.now().mic) track?.stop();
        else if (track) this.ownMic = track;
        else {
          keepListening(this.options.scheduleId, false);
          this.show({ suggesting: false, suggestProblem: "unavailable" });
        }
      });
    }
    return null;
  }

  private letMicGo(): void {
    this.ownMic?.stop();
    this.ownMic = null;
  }

  private mountSpeaker = (container: HTMLElement | null): void => {
    this.speakerContainer = container;
    this.room?.mountSpeaker?.(container);
  };

  private mountScreen = (container: HTMLElement | null): void => {
    this.screenContainer = container;
    this.room?.mountScreen?.(container);
  };

  private mountOwn = (container: HTMLElement | null): void => {
    this.ownContainer = container;
    this.room?.mountOwn?.(container);
  };

  private speakerContainer: HTMLElement | null = null;
  private screenContainer: HTMLElement | null = null;
  private ownContainer: HTMLElement | null = null;

  private readonly assistActions = {
    start: () => this.control({ type: "control", action: "start" }),
    pause: () => this.control({ type: "control", action: "pause" }),
    resume: () => this.control({ type: "control", action: "resume" }),
    end: () => this.control({ type: "control", action: "end" }),
    takeFloor: this.takeFloor,
    setCamera: this.setCamera,
    setScreen: this.setScreen,
    giveBack: this.giveBack,
    skip: () => this.control({ type: "control", action: "skip" }),
    repeat: () => this.control({ type: "control", action: "repeat" }),
    letSpeak: (identity: string) => this.control({ type: "control", action: "let_speak", identity }),
    excuseCamera: (identity: string) => this.control({ type: "control", action: "excuse_camera", identity }),
    stopSpeak: () => this.control({ type: "control", action: "stop_speak" }),
    goTo: (topic: number, step?: number) =>
      this.control({ type: "control", action: "goto", topic, ...(step === undefined ? {} : { step }) }),
    lead: () => this.control({ type: "control", action: "lead" }),
    call: (what: ClassCallKind, topic?: number, step?: number) => {
      // Given the rest of the lesson she leads again: nobody is waited for.
      if (what === "rest") this.show({ comesBack: false });
      this.control({
        type: "control", action: "call", what, ...(topic === undefined ? {} : { topic }), ...(step === undefined ? {} : { step }),
      });
    },
    stopCall: () => this.control({ type: "control", action: "call_stop" }),
    setComesBack: (comesBack: boolean) => {
      this.show({ comesBack });
      this.comeBackLive();
    },
    answerDoubt: (doubtId: string) => this.control({ type: "control", action: "answer_doubt", doubt_id: doubtId }),
    removeDoubt: (doubtId: string) => this.control({ type: "control", action: "remove_doubt", doubt_id: doubtId }),
    replyDoubt: (doubtId: string, said: string, whom?: "all" | "one") => {
      const text = said.trim().slice(0, MAX_REPLY_CHARS);
      if (!text || !this.shown.state.assistant) return;
      this.sayWhenHeard({ type: "control", action: "reply_doubt", doubt_id: doubtId, text, ...(whom === "all" ? { all: true } : whom === "one" ? { one: true } : {}) });
    },
    sendDrafts: (doubtIds: string[]) => {
      if (doubtIds.length > 0 && this.shown.state.assistant) this.sayWhenHeard({ type: "control", action: "send_drafts", doubt_ids: doubtIds });
    },
    takeCare: (doubtId: string) => this.control({ type: "control", action: "care_doubt", doubt_id: doubtId }),
    setAnswers: (mode: AnswerMode) => this.control({ type: "control", action: "answers", mode }),
    setSuggest: this.setSuggest,
    pickSuggestion: (id: string) => this.control({ type: "control", action: "suggestion", id }),
    dropSuggestion: (id: string) => this.control({ type: "control", action: "drop_suggestion", id }),
    askNow: this.askNow,
    mountOwn: this.mountOwn,
  };

  private readonly wallActions = {
    setOpen: (open: boolean) => this.wall.setOpen(open),
    photo: (identity: string) => this.wall.photos.get(identity),
    onPhoto: (identity: string, listener: () => void) => this.wall.photos.subscribe(identity, listener),
    lookAt: (identity: string | null) => this.wall.lookAt(identity),
    mount: (container: HTMLElement | null) => this.wall.mount(container),
  };

  private mountFace = (container: HTMLElement | null): void => {
    this.faceContainer = container;
    this.face?.mount(container);
  };

  // ── time, and what is sent ───────────────────────────────────────────────

  private tick(): void {
    const now = Date.now();
    this.dispatch({ type: "tick", at: now, away: this.shown.stage === "in" && !this.room?.connected });
    this.followSight();
    this.pump();
    this.bringLateFace(now);
    this.listen();
    const theirs = this.lines.speaker.look(now);
    const { state, stage } = this.shown;
    this.show({
      signal: this.lines.own.look(now) ? "weak" : theirs ? "speaker" : "good",
      heard: stage === "in" && this.room?.connected === true && !state.oneMoment,
    });
    // Away since: she left, or she never answered (this device came in while nobody was giving the class).
    const awaySince = state.oneMomentSince ?? (state.snapshotSeen ? null : this.connectedAt);
    if (stage === "in" && awaySince !== null && now - awaySince > MOMENT_LONG_MS && now - this.momentAskedAt >= MOMENT_ASK_MS) {
      this.momentAskedAt = now;
      void this.askWhetherOver();
    }
  }

  /** The teacher has been away for long: is there still a class? */
  private async askWhetherOver(): Promise<void> {
    const { life } = this;
    try {
      const status = await this.options.api.status(this.options.scheduleId);
      if (life !== this.life || this.isOver()) return;
      if (status.state === "ended" || status.state === "missed" || status.state === "cancelled") {
        // A class called off or missed has no end reason of its own: its door says which.
        this.toOver(status.end_reason ?? (status.state === "ended" ? null : status.state), status.given ?? null);
      }
    } catch (e) {
      if (life === this.life && !this.isOver() && e instanceof ClassRefusedError && e.isOver) this.toOver(null);
    }
  }

  private pump(): void {
    const { room } = this;
    const { state, stage } = this.shown;
    if (!room?.connected || stage !== "in") return;
    const now = Date.now();
    const q = state.question;
    const answering = this.answerMessage !== null && q !== null && !q.closed && q.answer.status === "sending"
      && q.round.round_id === this.answerMessage.round_id
      && serverNow(state, now) < q.round.closes_at_ms + ANSWER_GRACE_MS;
    if (!answering) this.answerMessage = null;
    this.outbox.setAnswer(this.answerMessage);
    // Once the class has said how it stands: what it has does not go again, and what is private goes only to a server that keeps it so.
    const { outgoing, aside, privately } = state.doubts;
    this.outbox.setAsks(state.oneMoment || state.snapshotNeeded ? [] : [...toAsk(outgoing), ...(privately ? toAsk(aside) : [])]);
    this.outbox.wantHello = state.phase !== "ended" && (state.snapshotNeeded || !state.snapshotSeen);
    for (const message of this.outbox.due(now)) {
      void room.send(message).then((sent) => {
        if (this.room !== room) return;
        if (!sent) this.outbox.giveBack(message);
        else if (message.type === "doubt" && message.ref !== undefined) this.dispatch({ type: "doubt_left", ref: message.ref, at: Date.now() });
      });
    }
  }

  // ── housekeeping ─────────────────────────────────────────────────────────

  /** True when something changed. */
  private dispatch(action: ClassAction): boolean {
    const changed = this.dispatchQuietly(action);
    const { state, stage, reportStatus } = this.shown;
    if (state.phase === "ended" && stage === "in") this.ended();
    else if (state.report && reportStatus === "loading") {
      this.cancel("report");
      this.show({ reportStatus: "ready" });
    }
    if (changed && action.type === "event") this.pump();
    return changed;
  }

  private dispatchQuietly(action: ClassAction): boolean {
    const before = this.shown.state;
    const next: ClassState = classReducer(before, action);
    if (next === before) return false;
    this.show({ state: next });
    if (next.speaker !== before.speaker || next.controlNote !== before.controlNote) this.followSpeaker();
    if (next.guest !== before.guest) this.followGuest();
    if (before.oneMoment && !next.oneMoment) this.waiting.splice(0).forEach((message) => this.outbox.add(message));
    this.comeBackLive();
    return true;
  }

  private readClock(serverMs: number): void {
    this.dispatchQuietly({ type: "clock", serverMs, at: Date.now() });
  }

  private show(change: Partial<Shown>): void {
    const keys = Object.keys(change) as (keyof Shown)[];
    if (keys.every((k) => Object.is(this.shown[k], change[k]))) return;
    this.shown = { ...this.shown, ...change };
    this.changed();
  }

  private changed(): void {
    this.controller = this.build();
    this.listeners.forEach((listener) => listener());
  }

  private now = (): number => serverNow(this.shown.state, Date.now());

  private build(): AiClassController {
    const { faceStatus, speakerVideo, speakerScreen, floor, publishing, comesBack, floorProblem, turn, turnProblem, suggesting, suggestProblem, wall, ...rest } = this.shown;
    return {
      ...rest,
      face: { status: faceStatus, mount: this.mountFace },
      speakerView: { video: speakerVideo, mount: this.mountSpeaker, screen: speakerScreen, mountScreen: this.mountScreen },
      assist: {
        floor, publishing, comesBack, problem: floorProblem,
        suggest: { available: Boolean(this.options.api.listen) && canListen(), on: suggesting, problem: suggestProblem },
        wall: { available: rest.state.assistant && (rest.details?.camera ?? "off") !== "off", ...wall, ...this.wallActions },
        ...this.assistActions,
      },
      meeting: this.options.meeting ? { ...this.options.meeting.now() } : null,
      ownTurn: { status: turn, problem: turnProblem, accept: this.acceptTurn, finish: this.finishTurn },
      serverNow: this.now,
      join: this.join,
      retry: this.retry,
      answer: this.answer,
      askDoubt: this.askDoubt,
      tryAgain: this.tryAgain,
      readAnswer: this.readAnswer,
      closeAnswer: this.closeAnswer,
      openPrivate: this.openPrivate,
      keepPrivate: this.keepPrivate,
      askAgain: this.askAgain,
      upvote: this.upvote,
      setHand: this.setHand,
      sayOnFloor: this.sayOnFloor,
      tellCamera: this.tellCamera,
      react: this.react,
      transcribe: this.transcribe,
      unblockSound: this.unblockSound,
      ownSound: this.ownSound,
      leave: this.leave,
    };
  }

  private later(name: string, ms: number, run: () => void): void {
    this.cancel(name);
    this.timers.set(name, setTimeout(() => {
      this.timers.delete(name);
      run();
    }, ms));
  }

  private cancel(name: string): void {
    const timer = this.timers.get(name);
    if (timer !== undefined) clearTimeout(timer);
    this.timers.delete(name);
  }

  private startTicking(): void {
    this.ticker ??= setInterval(() => this.tick(), TICK_MS);
  }

  /** Leave the room and let the face go; the visit itself goes on. */
  private letGo(): void {
    const { room, face } = this;
    this.room = null;
    this.face = null;
    this.faceLoaded = false;
    this.faceWaitingSince = null;
    this.cancel("back");
    this.cancel("face");
    this.cancel("goodbye");
    this.letMicGo();
    this.listener?.close();
    this.listener = null;
    this.own.close();
    this.wall.close();
    this.outbox.clear();
    this.waiting = [];
    this.answerMessage = null;
    this.connectedAt = null;
    this.lostSince = null;
    this.lostTimes = 0;
    if (face) this.show({ faceStatus: "none" });
    this.cancel("floor");
    this.lines.own.forget();
    this.lines.speaker.forget();
    this.show({ signal: "good", speakerVideo: false, speakerScreen: false, floor: "none", publishing: NOT_PUBLISHING, comesBack: false, floorProblem: null, turn: "none", turnProblem: false });
    void Promise.resolve(room?.leave())
      .catch(() => undefined)
      .then(() => face?.dispose());
  }

  private release(): void {
    this.life += 1;
    this.letGo();
    this.timers.forEach((timer) => clearTimeout(timer));
    this.timers.clear();
    if (this.ticker !== null) clearInterval(this.ticker);
    this.ticker = null;
  }
}
