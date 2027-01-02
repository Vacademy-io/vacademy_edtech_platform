import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { RoomEvent, Track, type Room } from "livekit-client";

import { LookRoom, type LookEvents } from "./look";

const PASS = { url: "wss://x", token: "pass", iceServers: [{ urls: "turn:t" }] };

class FakeRoom {
  handlers = new Map<string, (...args: unknown[]) => void>();
  connect = vi.fn(async (): Promise<void> => undefined);
  disconnect = vi.fn(async () => this.say(RoomEvent.Disconnected));
  localParticipant = { publishTrack: vi.fn(async () => ({})) };
  remoteParticipants = new Map<string, unknown>();
  on = (event: string, handler: (...args: unknown[]) => void) => void this.handlers.set(event, handler);
  say(event: RoomEvent, ...args: unknown[]) {
    this.handlers.get(event)?.(...args);
  }
}
const picture = () => {
  const el = { parentElement: null as unknown, remove: vi.fn(() => void (el.parentElement = null)), setAttribute: vi.fn(), className: "" };
  return { kind: Track.Kind.Video, el, attach: vi.fn(() => el), detach: vi.fn() };
};
const place = () => {
  const box = { appendChild: vi.fn((el: { parentElement: unknown }) => void (el.parentElement = box)) };
  return box;
};

describe("one learner's camera on its way to one assistant", () => {
  let fake: FakeRoom;
  let events: { onPicture: ReturnType<typeof vi.fn>; onOver: ReturnType<typeof vi.fn> };
  let line: LookRoom;
  beforeEach(() => {
    fake = new FakeRoom();
    events = { onPicture: vi.fn(), onOver: vi.fn() };
    line = new LookRoom(events as unknown as LookEvents, () => fake as unknown as Room);
  });

  describe("on the learner's side", () => {
    const copy = { stop: vi.fn() };
    const camera = { clone: () => copy, stop: vi.fn() };
    beforeEach(() => {
      copy.stop.mockClear();
      vi.useFakeTimers();
    });
    afterEach(() => void vi.useRealTimers());

    it("sends a copy of the picture, no sound, and closing it leaves their own picture alone", async () => {
      expect(await line.send(PASS, camera as never, true)).toBe(true);
      expect(fake.connect).toHaveBeenCalledWith("wss://x", "pass", { rtcConfig: { iceServers: PASS.iceServers } });
      expect(fake.localParticipant.publishTrack).toHaveBeenCalledWith(copy, expect.objectContaining({ source: Track.Source.Camera, simulcast: false }));
      line.close();
      line.close();
      expect(copy.stop).toHaveBeenCalledTimes(1);
      expect(camera.stop).not.toHaveBeenCalled();
      expect(fake.disconnect).toHaveBeenCalledTimes(1);
      expect(events.onOver).not.toHaveBeenCalled(); // they closed it themselves
    });

    it.each([
      ["the room cannot be reached", () => fake.connect.mockRejectedValue(new Error("no"))],
      ["the camera is not taken", () => fake.localParticipant.publishTrack.mockRejectedValue(new Error("no"))],
      ["it is closed while it connects", () => fake.connect.mockImplementation(async () => line.close())],
    ])("lets the camera go when %s", async (_name, happens) => {
      happens();
      expect(await line.send(PASS, camera as never, false)).toBe(false);
      expect(copy.stop).toHaveBeenCalledTimes(1);
      expect(fake.disconnect).toHaveBeenCalled();
    });

    it("says when the class shuts it", async () => {
      await line.send(PASS, camera as never, false);
      fake.say(RoomEvent.Disconnected);
      expect(events.onOver).toHaveBeenCalledTimes(1);
      expect(copy.stop).toHaveBeenCalledTimes(1);
    });

    it("does not go on sending to an empty room", async () => {
      const comes = () => (fake.remoteParticipants.set("u_asha", {}), fake.say(RoomEvent.ParticipantConnected));
      const goes = () => (fake.remoteParticipants.clear(), fake.say(RoomEvent.ParticipantDisconnected));
      const another = new LookRoom(events as unknown as LookEvents, () => new FakeRoom() as unknown as Room);
      await another.send(PASS, camera as never, false);
      await vi.advanceTimersByTimeAsync(20_000); // the one who asked never came
      expect([events.onOver.mock.calls.length, copy.stop.mock.calls.length]).toEqual([1, 1]);
      events.onOver.mockClear();
      copy.stop.mockClear();
      await line.send(PASS, camera as never, false);
      await vi.advanceTimersByTimeAsync(19_000);
      comes();
      await vi.advanceTimersByTimeAsync(600_000);
      goes();
      await vi.advanceTimersByTimeAsync(19_000);
      comes(); // back in time
      await vi.advanceTimersByTimeAsync(60_000);
      expect(events.onOver).not.toHaveBeenCalled();
      goes();
      await vi.advanceTimersByTimeAsync(20_000);
      expect(events.onOver).toHaveBeenCalledTimes(1);
      expect(copy.stop).toHaveBeenCalledTimes(1);
    });
  });

  it("shows an assistant the picture of the learner they asked for, and of nobody else", async () => {
    const [theirs, other, box, second] = [picture(), picture(), place(), place()];
    line.mount(box as never);
    expect(await line.watch({ url: "wss://x", token: "pass" }, "u_amit")).toBe(true);
    fake.say(RoomEvent.TrackSubscribed, other, {}, { identity: "u_bela" });
    expect(other.attach).not.toHaveBeenCalled();
    fake.say(RoomEvent.TrackSubscribed, theirs, {}, { identity: "u_amit" });
    expect(box.appendChild).toHaveBeenCalledWith(theirs.el);
    expect(events.onPicture).toHaveBeenLastCalledWith(true);
    line.mount(second as never);
    expect(second.appendChild).toHaveBeenCalled();
    fake.say(RoomEvent.TrackUnsubscribed, theirs);
    expect(events.onPicture).toHaveBeenLastCalledWith(false);
    expect(theirs.el.parentElement).toBeNull();
  });
});
