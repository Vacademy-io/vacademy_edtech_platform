/**
 * The connection to the class room, by the rules at the top of `protocol.ts`.
 * A learner's device watches and listens only: it never publishes a track, and
 * never shows or counts anyone else in the room (but for its own microphone
 * while the assistant has given it a turn to speak: `setGuest` on the others'
 * devices, `publish` on its own). The other exception the class
 * allows is its assistant (staff who run it with the AI teacher): a device
 * plays that seat's sound and video only while the teacher names it as the
 * speaker (`setSpeaker`), and only an assistant's own device may send its
 * microphone, camera and screen (`publish`, `shareScreen`; the room server
 * refuses anyone else's). A learner's small photo of themselves goes only to
 * the seats the teacher names (`sendPhoto`); their camera live goes through
 * a room of its own (`look.ts`), never through this one.
 *
 * It knows nothing of the class itself. It hands over the teacher's messages,
 * says how the line is, plays her voice, and rebuilds the connection when her
 * face moves to another seat.
 */
import {
  AudioPresets, ConnectionQuality, DisconnectReason, LocalAudioTrack, LocalVideoTrack, Room, RoomEvent, ScreenSharePresets, Track, VideoPreset, VideoPresets,
  VideoQuality, type LocalTrack, type RemoteTrack, type RemoteTrackPublication, type RoomOptions,
} from "livekit-client";

import { cameraConstraints, deviceChoice, looksAway, micConstraints, type DeviceChoice } from "./devices";
import { AVATAR_IDENTITY, CLASS_BIG_TOPIC, CLASS_TOPIC, PHOTO_TOPIC, TEACHER_IDENTITY, type ClassEvent, type ClassOutgoing } from "./protocol";
import { encodeClassMessage, readClassMessage } from "./wire";

/** Draws the face from what arrives in a room. Must be attached BEFORE the room connects. */
export interface RoomFacePlayer {
  attach(room: Room): Promise<void>;
  detach(): Promise<void>;
}

export interface ClassRoomEvents {
  /** A message from the teacher. */
  onEvent(event: ClassEvent): void;
  /** Connected: the first time, after a rebuild, and after the line came back. Ask for a snapshot. */
  onConnected(): void;
  /** The line is shaky and coming back by itself. `onConnected` or `onLost` follows. */
  onReconnecting(): void;
  /** The connection is gone for good. `elsewhere` = the same person came in on another device or tab. */
  onLost(why: "dropped" | "elsewhere"): void;
  /** The teacher's seat came or went. Also told after every connection. */
  onTeacherSeat(present: boolean): void;
  onSpeaking(speaking: boolean): void;
  onSoundBlocked(blocked: boolean): void;
  /** The face keeps changing seats, or could not be attached: carry on without it. */
  onFaceTrouble(): void;
  /** The named speaker's picture came or went (there is something for `mountSpeaker` to show). */
  onSpeakerVideo?(on: boolean): void;
  /** The named speaker's shared screen came or went (there is something for `mountScreen` to show). */
  onSpeakerScreen?(on: boolean): void;
  /** An assistant's own microphone and camera, as they are now being sent. */
  onPublishing?(sending: Publishing): void;
  /** A small photo from a learner's seat (nothing about it has been checked). Only assistants are sent any. */
  onPhoto?(from: string, jpeg: Uint8Array): void;
  /** How a line is, as the room measures it: this device's own, or the named speaker's. */
  onLine?(whose: "own" | "speaker", poor: boolean): void;
  /** True once the class is over: a face that leaves then is not coming back. */
  isOver(): boolean;
}

/**
 * What an assistant's device is sending to the room. `problem` = the browser would not give the
 * microphone, the camera or the screen (also when the person closed the browser's own "choose what to share").
 */
export interface Publishing {
  mic: boolean;
  camera: boolean;
  screen: boolean;
  problem: "mic" | "camera" | "screen" | null;
}

const NOT_PUBLISHING: Publishing = { mic: false, camera: false, screen: false, problem: null };

/**
 * A shared screen as it is sent: sharp enough to read, and light enough for a class of two hundred
 * (a slide or an app, not a film).
 */
const SCREEN_ENCODING = { maxBitrate: 1_500_000, maxFramerate: 10 };
/** The same screen for a weak line: still readable, and moves little. */
const SCREEN_SMALL = new VideoPreset(1280, 720, 250_000, 3);

/**
 * Not `adaptiveStream`: it holds back every video that is not in an element of the room's own, and the
 * AI teacher's face arrives as such a video (the avatar kit draws it). What each device takes is chosen
 * here instead (`takePictures`).
 */
const roomOptions = (choice: DeviceChoice): RoomOptions => ({
  singlePeerConnection: false,
  // Sizes of a picture that nobody is taking are not sent: a person on a weak line sends less.
  dynacast: true,
  audioCaptureDefaults: micConstraints(choice),
  videoCaptureDefaults: { ...cameraConstraints(choice), resolution: VideoPresets.h540.resolution },
  ...(choice.speakerId ? { audioOutput: { deviceId: choice.speakerId } } : {}),
});
/** Which microphone and how it is treated; which camera. Another one means the track is opened anew. */
const micKey = (c: DeviceChoice) => `${c.micId ?? ""}|${c.studioSound}`;
const cameraKey = (c: DeviceChoice) => c.cameraId ?? "";
const isPoor = (quality: ConnectionQuality) => quality === ConnectionQuality.Poor || quality === ConnectionQuality.Lost;

type TheirKind = "audio" | "video" | "screen";
const theirKind = (track: RemoteTrack): TheirKind | null => {
  if (track.source === Track.Source.ScreenShareAudio) return null; // a computer's own sound is never played
  if (track.kind === Track.Kind.Audio) return "audio";
  if (track.kind === Track.Kind.Video) return track.source === Track.Source.ScreenShare ? "screen" : "video";
  return null;
};

/** `iceServers`: ways round a network that blocks live sound. The device goes straight whenever it can. */
export interface RoomPass {
  url: string;
  token: string;
  iceServers?: RTCIceServer[];
}

const VOICES: readonly string[] = [TEACHER_IDENTITY, AVATAR_IDENTITY];
/** Tidying up an old connection may not hold the new one back for longer than this. */
const TIDY_MS = 3000;
/** More rebuilds than this within two minutes: the face is not worth the silences. */
const MOST_REBUILDS = 4;
const REBUILDS_WITHIN_MS = 120_000;

const atMost = (work: Promise<unknown>, ms: number): Promise<void> =>
  new Promise((resolve) => {
    const timer = setTimeout(resolve, ms);
    const done = () => {
      clearTimeout(timer);
      resolve();
    };
    work.then(done, done);
  });

export class ClassRoom {
  private room: Room | null = null;
  /** Made during the learner's tap, so that the browser lets it play sound. */
  private fresh: Room | null = null;
  private pass: RoomPass | null = null;
  /** Draws the face, once there is one. */
  private player: RoomFacePlayer | null = null;
  /** The player that is attached to the current room: a new one needs a new connection. */
  private attached: RoomFacePlayer | null = null;
  private sounds = new Map<RemoteTrack, HTMLMediaElement>();
  /** One sound per voice: whose track each seat's sound comes from. */
  private voices = new Map<string, RemoteTrack>();
  private closed = false;
  /** A connection is being made (the first one, or a rebuild): one at a time. */
  private busy = false;
  /** The face's seat went: the next one needs a new connection. */
  private faceSeatLost = false;
  private rebuiltAt: number[] = [];
  /** The seat the teacher names as speaking to the room. Nobody else's sound or video is ever played. */
  private speaker: string | null = null;
  /** What that seat sends, as it arrives (kept unplayed until, and unless, the seat is named). */
  private theirs = new Map<string, Partial<Record<TheirKind, RemoteTrack>>>();
  private speakerSound: { track: RemoteTrack; el: HTMLMediaElement } | null = null;
  /** The learner who has a turn to speak aloud: their sound is played, never a picture. */
  private guest: string | null = null;
  private guestSound: { track: RemoteTrack; el: HTMLMediaElement } | null = null;
  private speakerPicture: { track: RemoteTrack; el: HTMLMediaElement } | null = null;
  private speakerPlace: HTMLElement | null = null;
  private speakerScreen: { track: RemoteTrack; el: HTMLMediaElement } | null = null;
  private screenPlace: HTMLElement | null = null;
  /** Why the last thing asked of this device's microphone, camera or screen did not happen. */
  private ownProblem: Publishing["problem"] = null;
  /** What this device (an assistant's) should be sending; put back after a connection is made anew. */
  private wanted: { mic: boolean; camera: boolean } = { mic: false, camera: false };
  private ownPicture: { track: LocalTrack; el: HTMLMediaElement } | null = null;
  private ownPlace: HTMLElement | null = null;
  /** The devices that what this person sends was opened with. */
  private openedWith = { mic: "", camera: "" };
  /** The room plays through this one. */
  private playsOn: string | null = null;
  /** What this device sends is changed one thing at a time. */
  private sending: Promise<unknown> = Promise.resolve();

  constructor(
    private readonly events: ClassRoomEvents,
    private readonly makeRoom: () => Room = () => new Room(roomOptions(deviceChoice())),
  ) {}

  /** Call straight from the Join tap: makes the room and unlocks sound while the browser allows it. */
  prepare(): void {
    if (this.fresh || this.room) return;
    this.fresh = this.wire(this.makeRoom());
    void this.fresh.startAudio().catch(() => undefined);
  }

  /** Rejects when the room could not be reached; `onLost` is not called for that. */
  async connect(pass: RoomPass, player: RoomFacePlayer | null): Promise<void> {
    this.pass = pass;
    this.player = player;
    this.busy = true;
    try {
      await this.drop();
      await this.open();
    } finally {
      this.busy = false;
    }
    this.rebuildIfNeeded();
  }

  /** The face became ready after the class was joined, or was given up (null). */
  setPlayer(player: RoomFacePlayer | null): void {
    this.player = player;
    const before = this.attached;
    if (!player && before) {
      this.attached = null;
      void atMost(before.detach(), TIDY_MS);
    }
    this.rebuildIfNeeded();
  }

  get connected(): boolean {
    return this.room?.state === "connected";
  }

  /** False when it could not be sent. */
  async send(message: ClassOutgoing): Promise<boolean> {
    const room = this.room;
    if (!room || !this.connected) return false;
    try {
      await room.localParticipant.publishData(encodeClassMessage(message), {
        reliable: true, destinationIdentities: [TEACHER_IDENTITY], topic: CLASS_TOPIC,
      });
      return true;
    } catch {
      return false;
    }
  }

  /**
   * This learner's own small photo, to these seats and to nobody else. It may get lost on the way (the
   * next one follows): it never holds up what the class itself sends.
   */
  sendPhoto(to: string[], jpeg: Uint8Array<ArrayBuffer>): void {
    const { room } = this;
    if (!room || !this.connected || !to.length) return; // naming no seat would send it to everyone
    void room.localParticipant
      .publishData(jpeg, { reliable: false, destinationIdentities: to, topic: PHOTO_TOPIC })
      .catch(() => undefined);
  }

  /**
   * Who the teacher says is speaking to the room now (null = nobody). That
   * seat's sound is played and its picture can be shown; the moment it is no
   * longer named, both stop.
   */
  setSpeaker(identity: string | null): void {
    if (identity === this.speaker) return;
    this.speaker = identity;
    const quality = identity ? this.room?.remoteParticipants.get(identity)?.connectionQuality : undefined;
    this.events.onLine?.("speaker", quality !== undefined && isPoor(quality));
    this.showSpeaker();
    this.rebuildIfNeeded(); // a face that changed while they spoke
  }

  /** The learner whose sound may be played now, beside the speaker's (null = nobody). */
  setGuest(identity: string | null): void {
    if (identity === this.guest) return;
    this.guest = identity;
    this.playGuest();
  }

  /** Where the speaker's picture goes (it fills the element); null to take it out. */
  mountSpeaker(place: HTMLElement | null): void {
    this.speakerPlace = place;
    this.showSpeaker();
  }

  /** Where the speaker's shared screen goes (it is shown whole inside the element); null to take it out. */
  mountScreen(place: HTMLElement | null): void {
    this.screenPlace = place;
    this.showSpeaker();
  }

  /**
   * An assistant's own screen: share it with the room, or stop. Call it straight from a tap (the browser
   * asks what to share). Resolves with what is really being sent. Handing the class back stops it too.
   */
  async shareScreen(on: boolean): Promise<Publishing> {
    const room = this.room;
    if (!room || !this.connected) return { ...NOT_PUBLISHING };
    const local = room.localParticipant;
    this.ownProblem = null;
    try {
      if (on) {
        await local.setScreenShareEnabled(
          true,
          { audio: false, contentHint: "detail", resolution: ScreenSharePresets.h1080fps15.resolution },
          { screenShareEncoding: SCREEN_ENCODING, screenShareSimulcastLayers: [SCREEN_SMALL] },
        );
      } else {
        await local.setScreenShareEnabled(false);
      }
    } catch {
      if (on) this.ownProblem = "screen";
    }
    if (room !== this.room) return { ...NOT_PUBLISHING };
    return this.reportOwn(room);
  }

  /**
   * An assistant's own microphone and camera: send them to the room, or stop.
   * Resolves with what is really being sent (a browser may refuse either).
   */
  async publish(want: { mic: boolean; camera: boolean }): Promise<Publishing> {
    this.wanted = { ...want };
    const sending = await this.sendOwn();
    this.rebuildIfNeeded(); // a face that changed while this person spoke
    return sending;
  }

  /** The sound this assistant is sending right now; null when their microphone is off. */
  ownSound(): MediaStreamTrack | null {
    const sent = this.room?.localParticipant.getTrackPublication(Track.Source.Microphone);
    return sent && !sent.isMuted ? (sent.track?.mediaStreamTrack ?? null) : null;
  }

  /** Where this assistant sees their own camera; null to take it out. */
  mountOwn(place: HTMLElement | null): void {
    this.ownPlace = place;
    this.showOwn();
  }

  /** Another microphone, camera or speaker was chosen, or the light form: follow at once, without leaving the class. */
  async devicesChanged(): Promise<void> {
    const { room } = this;
    if (!room) return;
    this.takePictures(room);
    await this.playOn(room);
    if (this.wanted.mic || this.wanted.camera) await this.sendOwn();
  }

  /** Call from a tap. */
  async unblockSound(): Promise<void> {
    const room = this.room ?? this.fresh;
    if (!room) return;
    try {
      await room.startAudio();
    } catch {
      /* still blocked: the status below says so */
    }
    this.events.onSoundBlocked(!room.canPlaybackAudio);
  }

  async leave(): Promise<void> {
    this.closed = true;
    this.player = null;
    this.wanted = { mic: false, camera: false };
    this.speaker = null;
    this.guest = null;
    await this.drop();
  }

  // ── the assistant's voice and picture ────────────────────────────────────

  /** Play the learner who has a turn. A picture from that seat (the room server lets none through) stays unshown. */
  private playGuest(): void {
    const audio = (this.guest ? this.theirs.get(this.guest)?.audio : undefined) ?? null;
    if (this.guestSound && this.guestSound.track !== audio) {
      this.guestSound.track.detach(this.guestSound.el);
      this.guestSound.el.remove();
      this.guestSound = null;
    }
    if (audio && !this.guestSound) {
      const el = audio.attach();
      el.autoplay = true;
      el.hidden = true;
      document.body.appendChild(el);
      this.guestSound = { track: audio, el };
    }
  }

  /** Play the named speaker, and nobody else. */
  private showSpeaker(): void {
    const got = this.speaker ? this.theirs.get(this.speaker) : undefined;
    const audio = got?.audio ?? null;
    if (this.speakerSound && this.speakerSound.track !== audio) {
      this.speakerSound.track.detach(this.speakerSound.el);
      this.speakerSound.el.remove();
      this.speakerSound = null;
    }
    if (audio && !this.speakerSound) {
      const el = audio.attach();
      el.autoplay = true;
      el.hidden = true;
      document.body.appendChild(el);
      this.speakerSound = { track: audio, el };
    }
    const video = got?.video ?? null;
    if (this.speakerPicture && (this.speakerPicture.track !== video || this.speakerPicture.el.parentElement !== this.speakerPlace)) {
      this.speakerPicture.track.detach(this.speakerPicture.el);
      this.speakerPicture.el.remove();
      this.speakerPicture = null;
    }
    if (video && this.speakerPlace && !this.speakerPicture) {
      const el = video.attach();
      el.autoplay = true;
      el.muted = true;
      el.setAttribute("playsinline", "");
      el.className = "size-full object-cover";
      this.speakerPlace.appendChild(el);
      this.speakerPicture = { track: video, el };
    }
    this.events.onSpeakerVideo?.(video !== null);
    const screen = got?.screen ?? null;
    if (this.speakerScreen && (this.speakerScreen.track !== screen || this.speakerScreen.el.parentElement !== this.screenPlace)) {
      this.speakerScreen.track.detach(this.speakerScreen.el);
      this.speakerScreen.el.remove();
      this.speakerScreen = null;
    }
    if (screen && this.screenPlace && !this.speakerScreen) {
      const el = screen.attach();
      el.autoplay = true;
      el.muted = true;
      el.setAttribute("playsinline", "");
      el.className = "size-full object-contain";
      this.screenPlace.appendChild(el);
      this.speakerScreen = { track: screen, el };
    }
    this.events.onSpeakerScreen?.(screen !== null);
  }

  /** The speaker (or headphones) this person chose. A browser that cannot, or a device that is gone: the usual one. */
  private async playOn(room: Room): Promise<void> {
    const { speakerId } = deviceChoice();
    if (speakerId === this.playsOn) return;
    this.playsOn = speakerId;
    try {
      await room.switchActiveDevice("audiooutput", speakerId ?? "default");
    } catch (e) {
      console.warn("[ai class] the speaker could not be chosen", e);
    }
  }

  /**
   * Which pictures come to this device. In the light form: no camera and no face (the face arrives as a
   * video too), and a shared screen in its small size. Voices always come.
   */
  private takePictures(room: Room): void {
    const { light } = deviceChoice();
    room.remoteParticipants.forEach((participant) => {
      participant.trackPublications?.forEach((publication) => this.takePicture(publication as RemoteTrackPublication, light));
    });
  }

  private takePicture(publication: RemoteTrackPublication, light: boolean): void {
    if (publication.kind !== Track.Kind.Video) return;
    if (publication.source === Track.Source.ScreenShare) publication.setVideoQuality(light ? VideoQuality.LOW : VideoQuality.HIGH);
    else if (publication.isDesired === light) publication.setSubscribed(!light);
  }

  /** What this person sends, with the devices they chose: one that is being sent changes over without a break. */
  private async useChosen(room: Room, source: Track.Source.Microphone | Track.Source.Camera, on: boolean): Promise<void> {
    const local = room.localParticipant;
    const choice = deviceChoice();
    const mic = source === Track.Source.Microphone;
    const kind = mic ? "mic" : "camera";
    const key = mic ? micKey(choice) : cameraKey(choice);
    const track = local.getTrackPublication(source)?.track;
    if (on && track && this.openedWith[kind] !== key) {
      if (track.isMuted) await local.unpublishTrack(track); // opened anew below, with the new device
      else if (track instanceof LocalAudioTrack) await track.restartTrack(micConstraints(choice));
      else if (track instanceof LocalVideoTrack) {
        await track.restartTrack({ ...cameraConstraints(choice), resolution: VideoPresets.h540.resolution });
      }
    }
    if (mic) {
      await local.setMicrophoneEnabled(on, micConstraints(choice), choice.studioSound ? { audioPreset: AudioPresets.musicHighQuality, dtx: false } : undefined);
    } else {
      await local.setCameraEnabled(on, { ...cameraConstraints(choice), resolution: VideoPresets.h540.resolution });
    }
    if (on) this.openedWith[kind] = key;
  }

  /** One after another: a tap on the camera while a microphone is being changed waits its turn. */
  private sendOwn(): Promise<Publishing> {
    const work = this.sending.then(() => this.sendOwnNow());
    this.sending = work.catch(() => undefined);
    return work;
  }

  private async sendOwnNow(): Promise<Publishing> {
    const room = this.room;
    if (!room || !this.connected) {
      const idle = { ...NOT_PUBLISHING };
      this.events.onPublishing?.(idle);
      return idle;
    }
    const { mic, camera } = this.wanted;
    const local = room.localParticipant;
    let problem: Publishing["problem"] = null;
    try {
      await this.useChosen(room, Track.Source.Microphone, mic);
    } catch {
      problem = "mic";
    }
    try {
      await this.useChosen(room, Track.Source.Camera, camera);
    } catch {
      problem = problem ?? "camera";
    }
    // A screen is only ever shared by somebody who is speaking to the class: it goes when they stop.
    if (!mic && local.isScreenShareEnabled) {
      try {
        await local.setScreenShareEnabled(false);
      } catch {
        /* the room is going: nothing is left to stop */
      }
    }
    if (room !== this.room) return { ...NOT_PUBLISHING };
    this.ownProblem = problem;
    return this.reportOwn(room);
  }

  /** What this device is sending right now, told to whoever shows it. */
  private reportOwn(room: Room): Publishing {
    const local = room.localParticipant;
    const sending: Publishing = {
      mic: local.isMicrophoneEnabled, camera: local.isCameraEnabled, screen: Boolean(local.isScreenShareEnabled),
      problem: this.ownProblem,
    };
    this.showOwn();
    this.events.onPublishing?.(sending);
    return sending;
  }

  private showOwn(): void {
    const track = this.room?.localParticipant.getTrackPublication(Track.Source.Camera)?.track ?? null;
    const live = track && !track.isMuted ? track : null;
    if (this.ownPicture && (this.ownPicture.track !== live || this.ownPicture.el.parentElement !== this.ownPlace)) {
      this.ownPicture.track.detach(this.ownPicture.el);
      this.ownPicture.el.remove();
      this.ownPicture = null;
    }
    if (live && this.ownPlace && !this.ownPicture) {
      const el = live.attach();
      el.autoplay = true;
      el.muted = true;
      el.setAttribute("playsinline", "");
      el.className = looksAway(live.mediaStreamTrack) ? "size-full object-cover" : "size-full -scale-x-100 object-cover";
      this.ownPlace.appendChild(el);
      this.ownPicture = { track: live, el };
    }
  }

  // ── inside ───────────────────────────────────────────────────────────────

  /** Leave the current room, if any: the face first, then the sound, then the room. */
  private async drop(): Promise<void> {
    const old = this.room;
    const player = this.attached;
    this.room = null; // from here on nothing the old room says is listened to
    this.attached = null;
    this.faceSeatLost = false;
    if (player) await atMost(player.detach(), TIDY_MS);
    this.silence();
    if (old) await atMost(old.disconnect(), TIDY_MS);
    if (this.closed && this.fresh) {
      const unused = this.fresh;
      this.fresh = null;
      await atMost(unused.disconnect(), TIDY_MS);
    }
  }

  private silence(): void {
    this.sounds.forEach((el) => el.remove());
    this.sounds.clear();
    this.voices.clear();
    this.theirs.clear();
    this.showSpeaker();
    this.playGuest();
    if (this.ownPicture) {
      this.ownPicture.el.remove();
      this.ownPicture = null;
    }
  }

  private async open(): Promise<void> {
    const pass = this.pass;
    if (!pass || this.closed) return;
    const room = this.fresh ?? this.wire(this.makeRoom());
    this.fresh = null;
    this.playsOn = null; // `settled` puts the choice in place, also when it was made since the room was
    const player = this.player;
    if (player) {
      try {
        await player.attach(room);
        this.attached = player;
      } catch (e) {
        console.warn("[ai class] the face could not be attached", e);
        this.player = null;
        this.events.onFaceTrouble();
      }
    }
    if (this.closed) {
      await this.drop(); // left while the face was being attached
      return;
    }
    this.room = room;
    try {
      // On a crowded line the server holds pictures back before voices.
      await room.connect(pass.url, pass.token, {
        subscriberAllowPause: true, ...(pass.iceServers?.length ? { rtcConfig: { iceServers: pass.iceServers } } : {}),
      });
    } catch (e) {
      await this.drop();
      throw e;
    }
    if (this.closed) {
      void atMost(room.disconnect(), TIDY_MS); // left while connecting
      return;
    }
    if (!room.canPlaybackAudio) void room.startAudio().catch(() => undefined);
    this.events.onSoundBlocked(!room.canPlaybackAudio);
    this.settled(room);
  }

  /** There is a working connection: say so, and say whether the teacher is there. */
  private settled(room: Room): void {
    this.takePictures(room);
    void this.playOn(room);
    this.events.onConnected();
    this.events.onTeacherSeat(room.remoteParticipants.has(TEACHER_IDENTITY));
    // An assistant who was speaking when the connection was made anew goes on speaking.
    if (this.wanted.mic || this.wanted.camera) void this.sendOwn();
  }

  /**
   * The avatar kit draws one face per connection. When the face's seat changes
   * (another server, or a failed face started again), or when the face became
   * ready after coming in, the connection is made anew with the same pass.
   * Planned: nobody is told. It cuts the sound for a moment (and ends a shared
   * screen), so never while a person has the room: the face service leaves by
   * itself when the AI teacher has been quiet for a while, and the face is not
   * on the screen then. It waits until they hand back.
   */
  private rebuildIfNeeded(): void {
    if (this.closed || this.busy || !this.connected || !this.player || this.events.isOver()) return;
    if (this.player === this.attached && !this.faceSeatLost) return;
    if (this.speaker !== null || this.wanted.mic || this.wanted.camera) return;
    void this.rebuild();
  }

  private async rebuild(): Promise<void> {
    const now = Date.now();
    this.rebuiltAt = [...this.rebuiltAt.filter((t) => now - t < REBUILDS_WITHIN_MS), now];
    if (this.rebuiltAt.length > MOST_REBUILDS) {
      this.setPlayer(null);
      this.events.onFaceTrouble();
      return;
    }
    this.busy = true;
    this.events.onSpeaking(false); // the new room only says so when somebody starts
    try {
      await this.drop();
      await this.open();
    } catch (e) {
      console.warn("[ai class] rebuilding the connection failed", e);
      if (!this.closed) this.events.onLost("dropped");
    } finally {
      this.busy = false;
    }
    this.rebuildIfNeeded(); // the seat changed again meanwhile
  }

  /** Every handler of one room. The first connection and every rebuild go through here. */
  private wire(room: Room): Room {
    const current = () => room === this.room && !this.closed;

    room.on(RoomEvent.DataReceived, (data, participant, _kind, topic) => {
      if (!current()) return;
      if (topic === PHOTO_TOPIC) {
        if (participant) this.events.onPhoto?.(participant.identity, data);
        return;
      }
      const event = readClassMessage({ from: participant?.identity, topic, data });
      if (event) this.events.onEvent(event);
    });
    room.registerTextStreamHandler(CLASS_BIG_TOPIC, (reader, info) => {
      if (info.identity !== TEACHER_IDENTITY) return; // dropped unread
      reader.readAll().then(
        (data) => {
          if (!current()) return;
          const event = readClassMessage({ from: info.identity, topic: CLASS_BIG_TOPIC, data });
          if (event) this.events.onEvent(event);
        },
        () => undefined, // cut off: the jump in `seq` brings a snapshot
      );
    });

    room.on(RoomEvent.TrackPublished, (publication) => {
      if (current()) this.takePicture(publication, deviceChoice().light);
    });
    room.on(RoomEvent.ConnectionQualityChanged, (quality, participant) => {
      if (!current()) return;
      if (participant === room.localParticipant) this.events.onLine?.("own", isPoor(quality));
      else if (participant.identity === this.speaker) this.events.onLine?.("speaker", isPoor(quality));
    });
    room.on(RoomEvent.TrackSubscribed, (track, _publication, participant) => {
      if (!current()) return;
      if (!VOICES.includes(participant.identity)) {
        // Somebody else's sound or picture: kept unplayed. It is only ever played while the teacher
        // names that very seat as the speaker (`showSpeaker`).
        const kind = theirKind(track);
        if (!kind) return;
        this.theirs.set(participant.identity, { ...this.theirs.get(participant.identity), [kind]: track });
        if (participant.identity === this.speaker) this.showSpeaker();
        if (participant.identity === this.guest) this.playGuest();
        return;
      }
      if (track.kind !== Track.Kind.Audio) return;
      // A seat taken again (the teacher's, after a lost line) brings a new track, and the room does not
      // always say that the old one went: its sound is put away here, so one voice is never left twice.
      const earlier = this.voices.get(participant.identity);
      if (earlier && earlier !== track) {
        this.sounds.get(earlier)?.remove();
        this.sounds.delete(earlier);
      }
      const el = track.attach();
      el.autoplay = true;
      el.hidden = true;
      document.body.appendChild(el);
      this.sounds.set(track, el);
      this.voices.set(participant.identity, track);
    });
    room.on(RoomEvent.TrackUnsubscribed, (track, _publication, participant) => {
      const who = participant?.identity ?? "";
      const got = this.theirs.get(who);
      if (got && (got.audio === track || got.video === track || got.screen === track)) {
        const left = {
          audio: got.audio === track ? undefined : got.audio,
          video: got.video === track ? undefined : got.video,
          screen: got.screen === track ? undefined : got.screen,
        };
        if (left.audio || left.video || left.screen) this.theirs.set(who, left);
        else this.theirs.delete(who);
        if (current()) {
          this.showSpeaker();
          this.playGuest();
        }
        return;
      }
      if (track.kind !== Track.Kind.Audio) return;
      track.detach().forEach((el) => el.remove());
      this.sounds.get(track)?.remove();
      this.sounds.delete(track);
      this.voices.forEach((mine, who) => {
        if (mine === track) this.voices.delete(who);
      });
    });
    room.on(RoomEvent.AudioPlaybackStatusChanged, () => {
      if (current()) this.events.onSoundBlocked(!room.canPlaybackAudio);
    });
    room.on(RoomEvent.ActiveSpeakersChanged, (speakers) => {
      if (current()) this.events.onSpeaking(speakers.some((s) => VOICES.includes(s.identity)));
    });
    room.on(RoomEvent.LocalTrackPublished, () => current() && this.showOwn());
    room.on(RoomEvent.LocalTrackUnpublished, (publication) => {
      if (!current()) return;
      this.showOwn();
      // The browser's own "Stop sharing" ends a shared screen without a word from this page: say so.
      if (publication.source === Track.Source.ScreenShare) this.reportOwn(room);
    });
    room.on(RoomEvent.TrackMuted, (_publication, participant) => {
      if (current() && participant.identity === this.speaker) this.showSpeaker();
    });
    room.on(RoomEvent.TrackUnmuted, (_publication, participant) => {
      if (current() && participant.identity === this.speaker) this.showSpeaker();
    });

    room.on(RoomEvent.ParticipantConnected, (participant) => {
      if (current() && participant.identity === TEACHER_IDENTITY) this.events.onTeacherSeat(true);
    });
    room.on(RoomEvent.ParticipantDisconnected, (participant) => {
      const { identity } = participant;
      if (!VOICES.includes(identity)) return;
      // When the line itself goes down the room first says that everyone left,
      // and only then that it is reconnecting: look again once it has said both.
      setTimeout(() => {
        if (!current()) return;
        const seatGone = room.state === "connected" && !room.remoteParticipants.has(identity);
        if (identity === TEACHER_IDENTITY) {
          if (!seatGone) return;
          this.events.onSpeaking(false);
          this.events.onTeacherSeat(false);
        } else {
          this.faceSeatLost = true;
          this.rebuildIfNeeded(); // or once the line is back
        }
      }, 0);
    });

    room.on(RoomEvent.Reconnecting, () => {
      if (current()) this.events.onReconnecting();
    });
    room.on(RoomEvent.Reconnected, () => {
      if (!current()) return;
      this.settled(room);
      this.rebuildIfNeeded(); // the face came back on a new line: a new seat to the kit
    });
    room.on(RoomEvent.Disconnected, (reason) => {
      // An old room, a class left on purpose, or a connection still being made (that one rejects).
      if (!current() || this.busy) return;
      void this.drop();
      this.events.onLost(reason === DisconnectReason.DUPLICATE_IDENTITY ? "elsewhere" : "dropped");
    });
    return room;
  }
}
