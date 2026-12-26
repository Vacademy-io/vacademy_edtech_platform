import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { DisconnectReason, RoomEvent, type Room } from "livekit-client";

import type { ClassEvent } from "./protocol";
import { ClassRoom, type ClassRoomEvents } from "./room";

/** The parts of a LiveKit room this app touches, driven by hand. */
class FakeRoom {
  state = "disconnected";
  canPlaybackAudio = true;
  remoteParticipants = new Map<string, { identity: string }>();
  handlers = new Map<string, ((...args: never[]) => void)[]>();
  stream: ((reader: { readAll(): Promise<string> }, info: { identity: string }) => void) | null = null;
  published: { message: unknown; options: unknown }[] = [];
  refuses = false;
  localParticipant = { setMicrophoneEnabled: vi.fn(async () => undefined), setCameraEnabled: vi.fn(async () => undefined), setScreenShareEnabled: vi.fn(async () => undefined), getTrackPublication: () => undefined,
    publishData: async (data: Uint8Array, options: unknown) => {
      this.published.push({ message: JSON.parse(new TextDecoder().decode(data)), options });
    },
  };

  constructor(private log: string[], readonly name: string, seats: string[] = ["teacher", "spatius-avatar-agent", "u_other"]) {
    seats.forEach((identity) => this.remoteParticipants.set(identity, { identity }));
  }
  on(event: string, handler: (...args: never[]) => void) {
    this.handlers.set(event, [...(this.handlers.get(event) ?? []), handler]);
  }
  registerTextStreamHandler(_topic: string, handler: FakeRoom["stream"]) {
    this.stream = handler;
  }
  say(event: RoomEvent, ...args: unknown[]) {
    (this.handlers.get(event) ?? []).forEach((h) => (h as (...a: unknown[]) => void)(...args));
  }
  data(message: unknown, from: string | undefined = "teacher", topic = "class") {
    this.say(RoomEvent.DataReceived, new TextEncoder().encode(JSON.stringify(message)), from ? { identity: from } : undefined, 0, topic);
  }
  async startAudio() {
    this.log.push(`${this.name}: sound`);
  }
  async connect(url: string, token: string) {
    this.log.push(`${this.name}: connect ${url} ${token}`);
    if (this.refuses) throw new Error("no way in");
    this.state = "connected";
  }
  async disconnect() {
    if (this.state !== "disconnected") this.log.push(`${this.name}: leave`);
    this.state = "disconnected";
    this.say(RoomEvent.Disconnected, DisconnectReason.CLIENT_INITIATED);
  }
  seatLeaves(identity: string) {
    this.remoteParticipants.delete(identity);
    this.say(RoomEvent.ParticipantDisconnected, { identity });
  }
}

const PASS = { url: "wss://x", token: "pass" };
const people: ClassEvent = { type: "people", t: 1, seq: 1, count: 2 };

describe("ClassRoom", () => {
  let log: string[];
  let rooms: FakeRoom[];
  let events: { [K in keyof ClassRoomEvents]: ReturnType<typeof vi.fn> };
  let over: boolean;
  let refuseNext: boolean;
  const face = (name = "face") => ({
    attach: vi.fn(async (room: Room) => void log.push(`${name}: attach ${(room as unknown as FakeRoom).name}`)),
    detach: vi.fn(async () => void log.push(`${name}: detach`)),
  });
  const make = () =>
    new ClassRoom(events as unknown as ClassRoomEvents, () => {
      const room = new FakeRoom(log, `room${rooms.length + 1}`);
      room.refuses = refuseNext;
      rooms.push(room);
      return room as unknown as Room;
    });
  const settle = () => vi.advanceTimersByTimeAsync(10);

  beforeEach(() => {
    vi.useFakeTimers();
    vi.stubGlobal("document", { body: { appendChild: vi.fn() } });
    vi.spyOn(console, "warn").mockImplementation(() => undefined);
    [log, rooms, over, refuseNext] = [[], [], false, false];
    events = {
      onEvent: vi.fn(), onConnected: vi.fn(), onReconnecting: vi.fn(), onLost: vi.fn(), onTeacherSeat: vi.fn(), onSpeaking: vi.fn(),
      onSoundBlocked: vi.fn(), onFaceTrouble: vi.fn(), isOver: vi.fn(() => over),
    };
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("unlocks sound in the tap and attaches the face before connecting the same room", async () => {
    const room = make();
    room.prepare();
    expect(log).toEqual(["room1: sound"]);
    await room.connect(PASS, face());
    expect(log).toEqual(["room1: sound", "face: attach room1", "room1: connect wss://x pass"]);
    expect(events.onConnected).toHaveBeenCalledTimes(1);
    expect(events.onTeacherSeat).toHaveBeenLastCalledWith(true);
  });

  it("listens to the teacher only, on both ways a message can come", async () => {
    const room = make();
    await room.connect(PASS, null);
    rooms[0]!.data(people, "u_other");
    rooms[0]!.data(people, "");
    rooms[0]!.data(people, "teacher", "chat");
    const readAll = vi.fn(async () => JSON.stringify(people));
    rooms[0]!.stream!({ readAll }, { identity: "u_other" });
    await settle();
    expect(readAll).not.toHaveBeenCalled();
    expect(events.onEvent).not.toHaveBeenCalled();
    rooms[0]!.data(people);
    rooms[0]!.stream!({ readAll }, { identity: "teacher" });
    await settle();
    expect(events.onEvent.mock.calls).toEqual([[people], [people]]);
  });

  it("plays her voice and nobody else's", async () => {
    const room = make();
    await room.connect(PASS, null);
    const track = (kind = "audio") => ({ kind, attach: vi.fn(() => ({ remove: vi.fn() })), detach: vi.fn(() => []) });
    const [teacher, avatar, other, video] = [track(), track(), track(), track("video")];
    rooms[0]!.say(RoomEvent.TrackSubscribed, teacher, {}, { identity: "teacher" });
    rooms[0]!.say(RoomEvent.TrackSubscribed, avatar, {}, { identity: "spatius-avatar-agent" });
    rooms[0]!.say(RoomEvent.TrackSubscribed, other, {}, { identity: "u_other" });
    rooms[0]!.say(RoomEvent.TrackSubscribed, video, {}, { identity: "spatius-avatar-agent" });
    expect([teacher, avatar, other, video].map((t) => t.attach.mock.calls.length)).toEqual([1, 1, 0, 0]);
    expect(Object.keys(room)).not.toContain("publishTrack");
  });

  it("keeps one sound for her voice when her seat is taken again and the old track is never taken back", async () => {
    const room = make();
    await room.connect(PASS, null);
    const sound = () => {
      const el = { remove: vi.fn() };
      return { el, track: { kind: "audio", attach: vi.fn(() => el), detach: vi.fn(() => []) } };
    };
    const [first, second] = [sound(), sound()];
    rooms[0]!.say(RoomEvent.TrackSubscribed, first.track, {}, { identity: "teacher" });
    rooms[0]!.say(RoomEvent.TrackSubscribed, second.track, {}, { identity: "teacher" });
    expect(first.el.remove).toHaveBeenCalledTimes(1);
    expect(second.el.remove).not.toHaveBeenCalled();
    // the old track going, late, does not take the new sound away
    rooms[0]!.say(RoomEvent.TrackUnsubscribed, first.track);
    expect(second.el.remove).not.toHaveBeenCalled();
    rooms[0]!.say(RoomEvent.TrackUnsubscribed, second.track);
    expect(second.el.remove).toHaveBeenCalledTimes(1);
  });

  it("sends to the teacher only", async () => {
    const room = make();
    expect(await room.send({ type: "hello" })).toBe(false);
    await room.connect(PASS, null);
    expect(await room.send({ type: "hello" })).toBe(true);
    expect(rooms[0]!.published).toEqual([
      { message: { type: "hello" }, options: { reliable: true, destinationIdentities: ["teacher"], topic: "class" } },
    ]);
  });

  it("rebuilds the connection in the proven order when the face's seat leaves, and tells nobody it was lost", async () => {
    const room = make();
    await room.connect(PASS, face());
    log.length = 0;
    rooms[0]!.seatLeaves("spatius-avatar-agent");
    await settle();
    expect(log).toEqual(["face: detach", "room1: leave", "face: attach room2", "room2: connect wss://x pass"]);
    expect(events.onLost).not.toHaveBeenCalled();
    expect(events.onReconnecting).not.toHaveBeenCalled();
    expect(events.onConnected).toHaveBeenCalledTimes(2); // so that `hello` goes again
    expect(events.onSpeaking.mock.calls).toEqual([[false]]); // she was cut off: the sign of her voice goes out
    rooms[0]!.data(people); // nothing the old room says counts
    expect(events.onEvent).not.toHaveBeenCalled();
  });

  it("leaves the connection alone while a person has the room, and rebuilds once when they hand back", async () => {
    // On the devices that listen to them.
    const room = make();
    await room.connect(PASS, face());
    room.setSpeaker("u_ravi");
    for (let i = 0; i < 6; i++) {
      rooms[0]!.seatLeaves("spatius-avatar-agent");
      await settle();
    }
    expect(rooms).toHaveLength(1);
    room.setSpeaker(null);
    await settle();
    expect(rooms).toHaveLength(2);
    expect(events.onFaceTrouble).not.toHaveBeenCalled();
    // On their own, which names nobody to itself.
    const own = make();
    await own.connect(PASS, face());
    await own.publish({ mic: true, camera: false });
    rooms[2]!.seatLeaves("spatius-avatar-agent");
    await settle();
    expect(rooms).toHaveLength(3);
    await own.publish({ mic: false, camera: false });
    await settle();
    expect(rooms).toHaveLength(4);
  });

  it("does not rebuild twice at once, without a face, or once the class is over", async () => {
    const room = make();
    await room.connect(PASS, face());
    rooms[0]!.say(RoomEvent.ParticipantDisconnected, { identity: "spatius-avatar-agent" });
    rooms[0]!.seatLeaves("spatius-avatar-agent");
    await settle();
    expect(rooms).toHaveLength(2);
    over = true;
    rooms[1]!.seatLeaves("spatius-avatar-agent");
    await settle();
    expect(rooms).toHaveLength(2);

    over = false;
    const plain = make();
    await plain.connect(PASS, null);
    rooms[2]!.seatLeaves("spatius-avatar-agent");
    await settle();
    expect(rooms).toHaveLength(3);
  });

  it("takes the lost-connection path when a rebuild fails", async () => {
    const room = make();
    await room.connect(PASS, face());
    refuseNext = true;
    rooms[0]!.seatLeaves("spatius-avatar-agent");
    await settle();
    expect(events.onLost.mock.calls).toEqual([["dropped"]]);
  });

  it("gives the face up when its seat keeps changing", async () => {
    const room = make();
    await room.connect(PASS, face());
    for (let i = 0; i < 5; i++) {
      rooms.at(-1)!.seatLeaves("spatius-avatar-agent");
      await settle();
    }
    expect(events.onFaceTrouble).toHaveBeenCalledTimes(1);
    expect(rooms).toHaveLength(5);
    expect(room.connected).toBe(true); // her voice goes on
  });

  it("brings a face that is ready late in with a new connection, and lets one go without", async () => {
    const room = make();
    await room.connect(PASS, null);
    room.setPlayer(face());
    await settle();
    expect(log.slice(-3)).toEqual(["room1: leave", "face: attach room2", "room2: connect wss://x pass"]);
    room.setPlayer(null);
    await settle();
    expect(log.at(-1)).toBe("face: detach");
    expect(rooms).toHaveLength(2);
  });

  it("goes on without a face that cannot be attached", async () => {
    const room = make();
    const bad = { attach: vi.fn(async () => Promise.reject(new Error("no"))), detach: vi.fn(async () => undefined) };
    await room.connect(PASS, bad);
    expect(events.onFaceTrouble).toHaveBeenCalledTimes(1);
    expect(room.connected).toBe(true);
  });

  it("says when the teacher's seat goes, but not when it is this device's line", async () => {
    const room = make();
    await room.connect(PASS, face());
    events.onTeacherSeat.mockClear();
    // LiveKit's own full reconnect: everyone "leaves" first, then the state changes
    rooms[0]!.seatLeaves("teacher");
    rooms[0]!.seatLeaves("spatius-avatar-agent");
    rooms[0]!.state = "reconnecting";
    rooms[0]!.say(RoomEvent.Reconnecting);
    await settle();
    expect(events.onTeacherSeat).not.toHaveBeenCalled();
    expect(events.onReconnecting).toHaveBeenCalledTimes(1);
    expect(rooms).toHaveLength(1);
    // back: the teacher is there, and the face needs a connection of its own
    rooms[0]!.remoteParticipants.set("teacher", { identity: "teacher" });
    rooms[0]!.state = "connected";
    rooms[0]!.say(RoomEvent.Reconnected);
    expect(events.onTeacherSeat).toHaveBeenLastCalledWith(true);
    await settle();
    expect(rooms).toHaveLength(2);

    rooms[1]!.seatLeaves("teacher");
    await settle();
    expect(events.onTeacherSeat).toHaveBeenLastCalledWith(false);
    rooms[1]!.say(RoomEvent.ParticipantConnected, { identity: "teacher" });
    expect(events.onTeacherSeat).toHaveBeenLastCalledWith(true);
  });

  it("says when the line is gone for good, and why", async () => {
    const room = make();
    await room.connect(PASS, null);
    rooms[0]!.state = "disconnected";
    rooms[0]!.say(RoomEvent.Disconnected, DisconnectReason.SERVER_SHUTDOWN);
    expect(events.onLost.mock.calls).toEqual([["dropped"]]);
    await room.connect(PASS, null);
    rooms[1]!.state = "disconnected";
    rooms[1]!.say(RoomEvent.Disconnected, DisconnectReason.DUPLICATE_IDENTITY);
    expect(events.onLost).toHaveBeenLastCalledWith("elsewhere");
  });

  it("rejects, once, when the room cannot be reached", async () => {
    refuseNext = true;
    const room = make();
    await expect(room.connect(PASS, null)).rejects.toThrow("no way in");
    expect(events.onLost).not.toHaveBeenCalled();
  });

  it("leaves quietly, even in the middle of connecting", async () => {
    const room = make();
    const player = face();
    await room.connect(PASS, player);
    await room.leave();
    expect(log.slice(-2)).toEqual(["face: detach", "room1: leave"]);
    expect(events.onLost).not.toHaveBeenCalled();
    const other = make();
    const joining = other.connect(PASS, null);
    await other.leave();
    await joining;
    expect(rooms[1]?.state ?? "disconnected").toBe("disconnected");
  });
});
