import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ConnectionQuality, DisconnectReason, RoomEvent, Track, VideoQuality, type Room } from "livekit-client";

import { chooseDevices } from "./devices";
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
    unpublishTrack: vi.fn(async () => void (this.localParticipant.isCameraEnabled = false)),
    isMicrophoneEnabled: false,
    isCameraEnabled: false,
    isScreenShareEnabled: false,
    setScreenShareEnabled: vi.fn(async (on: boolean, _capture?: unknown, _publish?: unknown) => {
      if (on && this.refuse === "screen") throw new Error("NotAllowedError");
      this.localParticipant.isScreenShareEnabled = on;
    }),
    publishData: vi.fn(async () => undefined),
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
  switchActiveDevice = vi.fn(async () => true);
  registerTextStreamHandler() {
    /* not used here */
  }
  say(event: RoomEvent, ...args: unknown[]) {
    (this.handlers.get(event) ?? []).forEach((h) => h(...args));
  }
  async startAudio() {
    /* allowed */
  }
  connectedWith: unknown = null;
  async connect(_url?: string, _token?: string, options?: unknown) {
    this.connectedWith = options;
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
      onSoundBlocked: vi.fn(), onFaceTrouble: vi.fn(), onSpeakerVideo: vi.fn(), onSpeakerScreen: vi.fn(), onPublishing: vi.fn(), onLine: vi.fn(), onPhoto: vi.fn(), isOver: vi.fn(() => false),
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

  it("sends a learner's photo to the seats that are named, and to no seat at all rather than to everyone", () => {
    const jpeg = new Uint8Array([1]);
    room.sendPhoto([], jpeg);
    expect(fake.localParticipant.publishData).not.toHaveBeenCalled();
    room.sendPhoto(["u_asha"], jpeg);
    expect(fake.localParticipant.publishData).toHaveBeenCalledWith(jpeg, { reliable: false, destinationIdentities: ["u_asha"], topic: "class.photo" });
  });

  it("hands over a photo with whose seat it came from, and never takes one for a word of the teacher", () => {
    const bytes = new TextEncoder().encode('{"type":"people","t":1,"seq":4,"count":3}');
    fake.say(RoomEvent.DataReceived, bytes, { identity: "u_amit" }, 1, "class.photo");
    fake.say(RoomEvent.DataReceived, bytes, { identity: "teacher" }, 1, "class.photo");
    fake.say(RoomEvent.DataReceived, bytes, undefined, 1, "class.photo");
    expect(events.onPhoto.mock.calls).toEqual([["u_amit", bytes], ["teacher", bytes]]);
    expect(events.onEvent).not.toHaveBeenCalled();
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
      expect.objectContaining({ screenShareEncoding: { maxBitrate: 1_500_000, maxFramerate: 10 } }),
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

  describe("on a weak line, and with chosen devices", () => {
    const publication = (source: Track.Source, kind = Track.Kind.Video) => {
      const pub = { source, kind, isDesired: true, setSubscribed: vi.fn((on: boolean) => void (pub.isDesired = on)), setVideoQuality: vi.fn() };
      return pub;
    };
    const sends = (identity: string, ...pubs: ReturnType<typeof publication>[]) =>
      fake.remoteParticipants.set(identity, { identity, trackPublications: new Map(pubs.map((p, i) => [String(i), p])) } as never);
    afterEach(() => chooseDevices({ light: false, micId: null, cameraId: null, speakerId: null, studioSound: false }));

    it("takes no camera and no face in the light form, a small screen, and every voice", async () => {
      const face = publication(Track.Source.Camera);
      const [cam, screen, voice] = [publication(Track.Source.Camera), publication(Track.Source.ScreenShare), publication(Track.Source.Microphone, Track.Kind.Audio)];
      sends("avatar", face);
      sends("u_ravi", cam, screen, voice);
      chooseDevices({ light: true });
      await room.devicesChanged();
      expect([face.isDesired, cam.isDesired, screen.isDesired, voice.isDesired]).toEqual([false, false, true, true]);
      expect(screen.setVideoQuality).toHaveBeenLastCalledWith(VideoQuality.LOW);
      const late = publication(Track.Source.Camera);
      fake.say(RoomEvent.TrackPublished, late, { identity: "u_ravi" });
      expect(late.isDesired).toBe(false);
      chooseDevices({ light: false });
      await room.devicesChanged();
      expect([face.isDesired, cam.isDesired]).toEqual([true, true]);
      expect(screen.setVideoQuality).toHaveBeenLastCalledWith(VideoQuality.HIGH);
      expect(voice.setSubscribed).not.toHaveBeenCalled();
    });

    it("plays through the chosen speaker, and opens the chosen microphone", async () => {
      chooseDevices({ speakerId: "headset", micId: "usb", studioSound: true });
      await room.devicesChanged();
      expect(fake.switchActiveDevice).toHaveBeenCalledWith("audiooutput", "headset");
      expect(fake.localParticipant.setMicrophoneEnabled).not.toHaveBeenCalled(); // nobody asked to speak
      await room.publish({ mic: true, camera: false });
      const [, wish] = fake.localParticipant.setMicrophoneEnabled.mock.calls.at(-1) as unknown as [boolean, object];
      expect(wish).toMatchObject({ deviceId: { ideal: "usb" }, noiseSuppression: false });
    });

    it("opens a camera that was off anew when another one was chosen meanwhile", async () => {
      await room.publish({ mic: true, camera: true });
      fake.own.isMuted = true;
      chooseDevices({ cameraId: "desk" });
      await room.publish({ mic: true, camera: true });
      expect(fake.localParticipant.unpublishTrack).toHaveBeenCalledWith(fake.own);
      const [, wish] = fake.localParticipant.setCameraEnabled.mock.calls.at(-1) as unknown as [boolean, object];
      expect(wish).toMatchObject({ deviceId: { ideal: "desk" } });
    });

    it("hands a relay to the connection when the class gave one", async () => {
      expect(fake.connectedWith).toEqual({ subscriberAllowPause: true });
      const iceServers = [{ urls: ["turns:relay.test:443"], username: "u", credential: "c" }];
      await room.connect({ ...PASS, iceServers }, null);
      expect(fake.connectedWith).toEqual({ subscriberAllowPause: true, rtcConfig: { iceServers } });
    });

    it("says how this device's line is, and the speaker's, and nobody else's", () => {
      room.setSpeaker("u_ravi");
      events.onLine.mockClear();
      fake.say(RoomEvent.ConnectionQualityChanged, ConnectionQuality.Poor, fake.localParticipant);
      fake.say(RoomEvent.ConnectionQualityChanged, ConnectionQuality.Lost, { identity: "u_ravi" });
      fake.say(RoomEvent.ConnectionQualityChanged, ConnectionQuality.Poor, { identity: "u_other" });
      expect(events.onLine.mock.calls).toEqual([["own", true], ["speaker", true]]);
    });
  });
});
