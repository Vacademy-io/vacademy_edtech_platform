import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { DisconnectReason, RoomEvent, Track, type Room } from "livekit-client";

import { ClassRoom, type ClassRoomEvents } from "./room";

interface FakeElement {
  parentElement: unknown;
  autoplay?: boolean;
  className?: string;
  remove: ReturnType<typeof vi.fn>;
  setAttribute: ReturnType<typeof vi.fn>;
}
const element = (): FakeElement => {
  const el: FakeElement = { parentElement: null, remove: vi.fn(() => void (el.parentElement = null)), setAttribute: vi.fn() };
  return el;
};
const place = () => {
  const box = { held: [] as FakeElement[], appendChild: (el: FakeElement) => void (box.held.push(el), (el.parentElement = box)) };
  return box;
};
/** A sound or a picture somebody sends into the room. */
const track = (kind: "audio" | "video" | "screen") => {
  const made: FakeElement[] = [];
  return {
    kind: kind === "audio" ? Track.Kind.Audio : Track.Kind.Video,
    source: kind === "audio" ? Track.Source.Microphone : kind === "screen" ? Track.Source.ScreenShare : Track.Source.Camera,
    isMuted: false,
    made,
    attach: vi.fn(() => (made.push(element()), made.at(-1)!)),
    detach: vi.fn(() => []),
    /** Played or shown right now. */
    get playing() {
      return made.length > 0 && made.length > this.detach.mock.calls.length;
    },
  };
};

/** The parts of a LiveKit room this app touches for the assistant's voice and camera, driven by hand. */
class FakeRoom {
  state = "disconnected";
  canPlaybackAudio = true;
  remoteParticipants = new Map<string, { identity: string }>([["teacher", { identity: "teacher" }]]);
  handlers = new Map<string, ((...args: unknown[]) => void)[]>();
  refuse: "mic" | "camera" | "screen" | null = null;
  own = track("video");
  localParticipant = {
    isMicrophoneEnabled: false,
    isCameraEnabled: false,
    isScreenShareEnabled: false,
    setScreenShareEnabled: vi.fn(async (on: boolean, _capture?: unknown, _publish?: unknown) => {
      if (on && this.refuse === "screen") throw new Error("NotAllowedError");
      this.localParticipant.isScreenShareEnabled = on;
    }),
    publishData: async () => undefined,
    setMicrophoneEnabled: vi.fn(async (on: boolean) => {
      if (on && this.refuse === "mic") throw new Error("NotAllowedError");
      this.localParticipant.isMicrophoneEnabled = on;
    }),
    setCameraEnabled: vi.fn(async (on: boolean) => {
      if (on && this.refuse === "camera") throw new Error("NotAllowedError");
      this.localParticipant.isCameraEnabled = on;
    }),
    getTrackPublication: (source: Track.Source) =>
      source === Track.Source.Camera && this.localParticipant.isCameraEnabled ? { track: this.own } : undefined,
  };
  on(event: string, handler: (...args: unknown[]) => void) {
    this.handlers.set(event, [...(this.handlers.get(event) ?? []), handler]);
  }
  registerTextStreamHandler() {
    /* not used here */
  }
  say(event: RoomEvent, ...args: unknown[]) {
    (this.handlers.get(event) ?? []).forEach((h) => h(...args));
  }
  async startAudio() {
    /* allowed */
  }
  async connect() {
    this.state = "connected";
  }
  async disconnect() {
    this.state = "disconnected";
    this.say(RoomEvent.Disconnected, DisconnectReason.CLIENT_INITIATED);
  }
  sends(identity: string, sent: ReturnType<typeof track>) {
    this.say(RoomEvent.TrackSubscribed, sent, {}, { identity });
  }
  stops(identity: string, sent: ReturnType<typeof track>) {
    this.say(RoomEvent.TrackUnsubscribed, sent, {}, { identity });
  }
}

const PASS = { url: "wss://x", token: "pass" };

describe("ClassRoom, with staff who speak to the class", () => {
  let fake: FakeRoom;
  let body: ReturnType<typeof place>;
  let events: { [K in keyof ClassRoomEvents]-?: ReturnType<typeof vi.fn> };
  let room: ClassRoom;

  beforeEach(async () => {
    vi.useFakeTimers();
    body = place();
    vi.stubGlobal("document", { body });
    vi.spyOn(console, "warn").mockImplementation(() => undefined);
    events = {
      onEvent: vi.fn(), onConnected: vi.fn(), onReconnecting: vi.fn(), onLost: vi.fn(), onTeacherSeat: vi.fn(), onSpeaking: vi.fn(),
      onSoundBlocked: vi.fn(), onFaceTrouble: vi.fn(), onSpeakerVideo: vi.fn(), onSpeakerScreen: vi.fn(), onPublishing: vi.fn(), isOver: vi.fn(() => false),
    };
    fake = new FakeRoom();
    room = new ClassRoom(events as unknown as ClassRoomEvents, () => fake as unknown as Room);
    await room.connect(PASS, null);
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("never plays a seat the teacher has not named", () => {
    const [voice, picture] = [track("audio"), track("video")];
    room.mountSpeaker(place() as never);
    fake.sends("u_learner", voice);
    fake.sends("u_learner", picture);
    expect([voice.playing, picture.playing]).toEqual([false, false]);
    // Naming somebody else does not play this one either.
    room.setSpeaker("u_ravi");
    expect([voice.playing, picture.playing]).toEqual([false, false]);
    expect(body.held).toHaveLength(0);
  });

  it("plays the named speaker, sound and picture, and stops the moment they are no longer named", () => {
    const [voice, picture, screen] = [track("audio"), track("video"), place()];
    room.mountSpeaker(screen as never);
    room.setSpeaker("u_ravi");
    expect(events.onSpeakerVideo).toHaveBeenLastCalledWith(false);
    fake.sends("u_ravi", voice);
    fake.sends("u_ravi", picture);
    expect([voice.playing, picture.playing]).toEqual([true, true]);
    expect(screen.held).toEqual([picture.made[0]]);
    expect(events.onSpeakerVideo).toHaveBeenLastCalledWith(true);

    room.setSpeaker(null);
    expect([voice.playing, picture.playing]).toEqual([false, false]);
    expect(voice.made[0]!.remove).toHaveBeenCalled();
    expect(picture.made[0]!.remove).toHaveBeenCalled();
    expect(events.onSpeakerVideo).toHaveBeenLastCalledWith(false);
  });

  it("plays a speaker who was already sending when they were named, and follows their camera", () => {
    const [voice, picture, screen] = [track("audio"), track("video"), place()];
    fake.sends("u_ravi", voice);
    fake.sends("u_ravi", picture);
    room.setSpeaker("u_ravi");
    expect(voice.playing).toBe(true);
    // The picture waits for a place on the screen.
    expect(picture.playing).toBe(false);
    room.mountSpeaker(screen as never);
    expect(picture.playing).toBe(true);
    fake.stops("u_ravi", picture);
    expect(picture.playing).toBe(false);
    expect(events.onSpeakerVideo).toHaveBeenLastCalledWith(false);
    expect(voice.playing).toBe(true);
  });

  it("sends this person's microphone and camera, and says what the browser really gave", async () => {
    expect(await room.publish({ mic: true, camera: true })).toEqual({ mic: true, camera: true, screen: false, problem: null });
    expect(events.onPublishing).toHaveBeenLastCalledWith({ mic: true, camera: true, screen: false, problem: null });
    const mirror = place();
    room.mountOwn(mirror as never);
    expect(mirror.held).toEqual([fake.own.made[0]]);
    expect(await room.publish({ mic: false, camera: false })).toEqual({ mic: false, camera: false, screen: false, problem: null });
    expect(fake.own.playing).toBe(false);

    fake.refuse = "camera";
    expect(await room.publish({ mic: true, camera: true })).toEqual({ mic: true, camera: false, screen: false, problem: "camera" });
    await room.publish({ mic: false, camera: false });
    fake.refuse = "mic";
    expect(await room.publish({ mic: true, camera: false })).toMatchObject({ mic: false, problem: "mic" });
  });

  it("shows the named speaker's shared screen in its own place, whole, beside their camera", () => {
    const [camera, shared, tile, stage] = [track("video"), track("screen"), place(), place()];
    room.mountSpeaker(tile as never);
    room.mountScreen(stage as never);
    // Somebody the teacher has not named shares a screen: it is never shown.
    fake.sends("u_learner", track("screen"));
    expect(stage.held).toHaveLength(0);
    room.setSpeaker("u_ravi");
    fake.sends("u_ravi", camera);
    expect(events.onSpeakerScreen).toHaveBeenLastCalledWith(false);
    fake.sends("u_ravi", shared);
    expect(events.onSpeakerScreen).toHaveBeenLastCalledWith(true);
    expect(stage.held).toEqual([shared.made[0]]);
    expect((shared.made[0] as { className?: string }).className).toContain("object-contain");
    // The camera keeps its own tile: the screen did not take its place.
    expect(tile.held).toEqual([camera.made[0]]);
    expect(events.onSpeakerVideo).toHaveBeenLastCalledWith(true);

    fake.stops("u_ravi", shared);
    expect(shared.playing).toBe(false);
    expect(events.onSpeakerScreen).toHaveBeenLastCalledWith(false);
    expect(camera.playing).toBe(true);

    fake.sends("u_ravi", shared);
    room.setSpeaker(null);
    expect([shared.playing, camera.playing]).toEqual([false, false]);
    expect(events.onSpeakerScreen).toHaveBeenLastCalledWith(false);
  });

  it("shares this person's screen, stops it when they hand the class back, and says when the browser stopped it", async () => {
    await room.publish({ mic: true, camera: false });
    expect(await room.shareScreen(true)).toEqual({ mic: true, camera: false, screen: true, problem: null });
    // The picture only, sharp, and light enough for a big class.
    expect(fake.localParticipant.setScreenShareEnabled).toHaveBeenLastCalledWith(
      true, expect.objectContaining({ audio: false, contentHint: "detail" }),
      { screenShareEncoding: { maxBitrate: 1_500_000, maxFramerate: 10 } },
    );
    expect(events.onPublishing).toHaveBeenLastCalledWith({ mic: true, camera: false, screen: true, problem: null });

    // The browser's own "Stop sharing".
    fake.localParticipant.isScreenShareEnabled = false;
    fake.say(RoomEvent.LocalTrackUnpublished, { source: Track.Source.ScreenShare });
    expect(events.onPublishing).toHaveBeenLastCalledWith({ mic: true, camera: false, screen: false, problem: null });

    await room.shareScreen(true);
    expect(await room.publish({ mic: false, camera: false })).toEqual({ mic: false, camera: false, screen: false, problem: null });
    expect(fake.localParticipant.setScreenShareEnabled).toHaveBeenLastCalledWith(false);
  });

  it("says so when the browser gave no screen, and goes on speaking", async () => {
    await room.publish({ mic: true, camera: true });
    fake.refuse = "screen";
    expect(await room.shareScreen(true)).toEqual({ mic: true, camera: true, screen: false, problem: "screen" });
    fake.refuse = null;
    expect(await room.shareScreen(true)).toEqual({ mic: true, camera: true, screen: true, problem: null });
    expect(await room.shareScreen(false)).toEqual({ mic: true, camera: true, screen: false, problem: null });
  });

  it("sends nothing once it has left", async () => {
    await room.publish({ mic: true, camera: true });
    await room.leave();
    fake.localParticipant.setMicrophoneEnabled.mockClear();
    expect(await room.publish({ mic: true, camera: true })).toEqual({ mic: false, camera: false, screen: false, problem: null });
    expect(fake.localParticipant.setMicrophoneEnabled).not.toHaveBeenCalled();
  });

  it("plays a learner who has a turn beside the speaker: sound only, and only while they are named", () => {
    const [ravi, voice, picture, other, screen] = [track("audio"), track("audio"), track("video"), track("audio"), place()];
    room.mountSpeaker(screen as never);
    room.setSpeaker("u_ravi");
    fake.sends("u_ravi", ravi);
    fake.sends("u_divya", voice);
    fake.sends("u_divya", picture);
    fake.sends("u_other", other);
    expect(voice.playing).toBe(false);
    room.setGuest("u_divya");
    expect([ravi.playing, voice.playing, picture.playing, other.playing]).toEqual([true, true, false, false]);
    expect(screen.held).toHaveLength(0);
    room.setGuest(null);
    expect([ravi.playing, voice.playing]).toEqual([true, false]);
    expect(voice.made[0]!.remove).toHaveBeenCalled();
    // Named first, sending later; and it goes quiet when they stop sending.
    const later = track("audio");
    room.setGuest("u_other2");
    fake.sends("u_other2", later);
    expect(later.playing).toBe(true);
    fake.stops("u_other2", later);
    expect(later.playing).toBe(false);
  });
});
