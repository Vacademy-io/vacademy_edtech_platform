/**
 * The connection to the class room, by the rules at the top of `protocol.ts`.
 * Watch and listen only: this device never publishes a track, and never shows
 * or counts anyone else in the room.
 *
 * It knows nothing of the class itself. It hands over the teacher's messages,
 * says how the line is, plays her voice, and rebuilds the connection when her
 * face moves to another seat.
 */
import { DisconnectReason, Room, RoomEvent, Track, type RemoteTrack } from "livekit-client";

import { AVATAR_IDENTITY, CLASS_BIG_TOPIC, CLASS_TOPIC, TEACHER_IDENTITY, type ClassEvent, type ClassOutgoing } from "./protocol";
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
  /** True once the class is over: a face that leaves then is not coming back. */
  isOver(): boolean;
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
  private pass: { url: string; token: string } | null = null;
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

  constructor(
    private readonly events: ClassRoomEvents,
    private readonly makeRoom: () => Room = () => new Room({ singlePeerConnection: false }),
  ) {}

  /** Call straight from the Join tap: makes the room and unlocks sound while the browser allows it. */
  prepare(): void {
    if (this.fresh || this.room) return;
    this.fresh = this.wire(this.makeRoom());
    void this.fresh.startAudio().catch(() => undefined);
  }

  /** Rejects when the room could not be reached; `onLost` is not called for that. */
  async connect(pass: { url: string; token: string }, player: RoomFacePlayer | null): Promise<void> {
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
    await this.drop();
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
  }

  private async open(): Promise<void> {
    const pass = this.pass;
    if (!pass || this.closed) return;
    const room = this.fresh ?? this.wire(this.makeRoom());
    this.fresh = null;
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
      await room.connect(pass.url, pass.token);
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
    this.events.onConnected();
    this.events.onTeacherSeat(room.remoteParticipants.has(TEACHER_IDENTITY));
  }

  /**
   * The avatar kit draws one face per connection. When the face's seat changes
   * (another server, or a failed face started again), or when the face became
   * ready after coming in, the connection is made anew with the same pass.
   * Planned: nobody is told.
   */
  private rebuildIfNeeded(): void {
    if (this.closed || this.busy || !this.connected || !this.player || this.events.isOver()) return;
    if (this.player === this.attached && !this.faceSeatLost) return;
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

    room.on(RoomEvent.TrackSubscribed, (track, _publication, participant) => {
      if (track.kind !== Track.Kind.Audio || !VOICES.includes(participant.identity) || !current()) return;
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
    room.on(RoomEvent.TrackUnsubscribed, (track) => {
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
