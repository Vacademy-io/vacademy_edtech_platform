/**
 * One learner's camera, live, on its way to one assistant: a room of its own,
 * beside the class, that only those two have a pass for. The learner's side
 * sends the camera (no sound) and receives nothing; the assistant's side only
 * watches. It ends when either side closes it or the class shuts the room.
 */
import { Room, RoomEvent, Track, type LocalTrackPublication, type RemoteTrack } from "livekit-client";

import type { RoomPass } from "./room";

export interface LookEvents {
  /** The learner's picture came or went (there is something for `mount` to show). */
  onPicture?(on: boolean): void;
  /** The line ended by itself: the room was shut, or the connection was lost for good. */
  onOver(): void;
}

export interface LookLine {
  /** The learner's side. False = it could not be sent. */
  send(pass: RoomPass, camera: MediaStreamTrack, light: boolean): Promise<boolean>;
  /** The assistant's side: the picture that comes from this seat, and from no other. */
  watch(pass: RoomPass, from: string): Promise<boolean>;
  mount(place: HTMLElement | null): void;
  close(): void;
}

const ENCODING = { maxBitrate: 400_000, maxFramerate: 15 };
/** For a learner on a weak line. */
const LIGHT_ENCODING = { maxBitrate: 120_000, maxFramerate: 8 };
/** The camera is not sent to a room with nobody in it for longer than this. */
const ALONE_MS = 20_000;

export class LookRoom implements LookLine {
  private readonly room: Room;
  private closed = false;
  private track: RemoteTrack | null = null;
  private el: HTMLMediaElement | null = null;
  private place: HTMLElement | null = null;
  /** A copy of the camera's picture: closing it leaves the learner's own picture alone. */
  private copy: MediaStreamTrack | null = null;
  private alone: ReturnType<typeof setTimeout> | null = null;

  constructor(private readonly events: LookEvents, makeRoom: () => Room = () => new Room({ singlePeerConnection: false })) {
    this.room = makeRoom();
    this.room.on(RoomEvent.Disconnected, () => this.over());
  }

  async send(pass: RoomPass, camera: MediaStreamTrack, light: boolean): Promise<boolean> {
    const copy = camera.clone();
    this.copy = copy;
    let sent: LocalTrackPublication | null = null;
    if (await this.connect(pass)) {
      sent = await this.room.localParticipant
        .publishTrack(copy, { source: Track.Source.Camera, simulcast: false, videoEncoding: light ? LIGHT_ENCODING : ENCODING })
        .catch(() => null);
    }
    if (sent && !this.closed) {
      this.room.on(RoomEvent.ParticipantConnected, this.whoIsThere);
      this.room.on(RoomEvent.ParticipantDisconnected, this.whoIsThere);
      this.whoIsThere();
      return true;
    }
    this.close();
    return false;
  }

  async watch(pass: RoomPass, from: string): Promise<boolean> {
    this.room.on(RoomEvent.TrackSubscribed, (track, _publication, participant) => {
      if (participant.identity === from && track.kind === Track.Kind.Video) this.show(track);
    });
    this.room.on(RoomEvent.TrackUnsubscribed, (track) => {
      if (track === this.track) this.show(null);
    });
    return this.connect(pass);
  }

  mount(place: HTMLElement | null): void {
    this.place = place;
    this.draw();
  }

  close(): void {
    if (this.closed) return;
    this.closed = true;
    if (this.alone !== null) clearTimeout(this.alone);
    this.show(null);
    this.copy?.stop();
    void this.room.disconnect().catch(() => undefined);
  }

  private async connect(pass: RoomPass): Promise<boolean> {
    try {
      await this.room.connect(pass.url, pass.token, pass.iceServers?.length ? { rtcConfig: { iceServers: pass.iceServers } } : {});
    } catch {
      return false;
    }
    if (this.closed) void this.room.disconnect().catch(() => undefined); // closed while it was connecting
    return !this.closed;
  }

  /** The learner's side: whatever went wrong for the one who asked, the camera does not stay on for them. */
  private whoIsThere = (): void => {
    if (this.closed) return;
    if (this.alone !== null) clearTimeout(this.alone);
    this.alone = this.room.remoteParticipants.size > 0 ? null : setTimeout(() => this.over(), ALONE_MS);
  };

  private over(): void {
    if (this.closed) return;
    this.close();
    this.events.onOver();
  }

  private show(track: RemoteTrack | null): void {
    if (track === this.track) return;
    this.undraw();
    this.track = track;
    this.draw();
    this.events.onPicture?.(track !== null);
  }

  private undraw(): void {
    if (!this.el) return;
    this.track?.detach(this.el);
    this.el.remove();
    this.el = null;
  }

  private draw(): void {
    if (this.el && this.el.parentElement !== this.place) this.undraw();
    if (!this.track || !this.place || this.el) return;
    const el = this.track.attach();
    el.autoplay = true;
    el.muted = true;
    el.setAttribute("playsinline", "");
    el.className = "size-full object-contain";
    this.place.appendChild(el);
    this.el = el;
  }
}
