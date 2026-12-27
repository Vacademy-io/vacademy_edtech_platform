import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { LookEvents } from "./look";
import type { ClassOutgoing } from "./protocol";
import { OwnSight, WALL_SHUT, WallSight, type WallShown } from "./sight";

const WATCHED = { to: ["u_asha"], every_s: 20, spread_s: 4 };
const SERVER = { url: "wss://x", iceServers: [] };
const JPEG = new Uint8Array(200).fill(1);
JPEG.set([0xff, 0xd8, 0xff]);
const wait = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
const camera = (id = "cam") => ({ id, getVideoTracks: () => [{ id }] }) as unknown as MediaStream;

/** One camera on its way to an assistant, driven by hand. */
const fakeLine = (events: LookEvents) => ({
  events, send: vi.fn(async () => true), watch: vi.fn(async () => true), mount: vi.fn(), close: vi.fn(),
});
type FakeLine = ReturnType<typeof fakeLine>;

let page: { visibilityState: string };
let said: ClassOutgoing[];
let lines: FakeLine[];
let order: string[];
const link = () => ({
  say: (message: ClassOutgoing) => void said.push(message),
  server: () => SERVER,
  makeLook: (events: LookEvents) => (lines.push(fakeLine(events)), lines.at(-1)!),
});
const of = (type: string) => said.filter((m) => m.type === type);

beforeEach(() => {
  vi.useFakeTimers({ now: 1_000_000 });
  vi.spyOn(Math, "random").mockReturnValue(0.5);
  page = { visibilityState: "visible" };
  vi.stubGlobal("document", page);
  vi.stubGlobal("navigator", {});
  [said, lines, order] = [[], [], []];
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("a learner, seen by whoever runs the class", () => {
  let photos: string[][];
  let eyes: { photo: ReturnType<typeof vi.fn>; someoneThere: ReturnType<typeof vi.fn>; close: ReturnType<typeof vi.fn> }[];
  let there: boolean | null;
  let light: boolean;
  let own: OwnSight;
  beforeEach(() => {
    [photos, eyes, there, light] = [[], [], true, false];
    own = new OwnSight({
      ...link(),
      sendPhoto: (to) => void photos.push(to),
      light: () => light,
      onSeen: (seen) => void order.push(`seen ${seen}`),
      openEye: () => {
        eyes.push({ photo: vi.fn(async () => JPEG), someoneThere: vi.fn(async () => there), close: vi.fn() });
        return eyes.at(-1) as never;
      },
    });
  });

  it("sends a photo only while somebody looks, only to them: the first at a moment of its own, then one every 20 seconds", async () => {
    own.setCamera(camera());
    own.follow(true, null);
    await wait(60_000);
    expect([photos, eyes]).toEqual([[], []]);
    own.follow(true, WATCHED);
    await wait(1_900);
    expect(photos).toEqual([]);
    await wait(200);
    expect(photos).toEqual([["u_asha"]]);
    await wait(40_000);
    expect(photos).toHaveLength(3);
    // Somebody else looks too: they wait no longer for their first than the one before did.
    own.follow(true, { ...WATCHED, to: ["u_asha", "u_ravi"] });
    await wait(2_100);
    expect(photos.at(-1)).toEqual(["u_asha", "u_ravi"]);
    own.follow(true, null);
    expect(eyes[0]!.close).toHaveBeenCalled();
    await wait(60_000);
    expect(photos).toHaveLength(4);
  });

  it("sends none while the camera is shut, the line is down or the class is off the screen", async () => {
    own.follow(true, WATCHED);
    await wait(30_000);
    own.setCamera(camera());
    own.follow(false, WATCHED);
    await wait(30_000);
    expect(photos).toEqual([]);
    own.follow(true, WATCHED);
    page.visibilityState = "hidden";
    await wait(30_000);
    expect(photos).toEqual([]);
    page.visibilityState = "visible";
    await wait(20_000);
    expect(photos).toHaveLength(1);
    own.setCamera(null);
    await wait(60_000);
    expect(photos).toHaveLength(1);
  });

  it("never sends a photo to nobody (which would be everybody) when they stop looking while it is taken", async () => {
    let taken!: (jpeg: Uint8Array) => void;
    own.setCamera(camera());
    own.follow(true, WATCHED);
    eyes[0]!.photo.mockReturnValue(new Promise((resolve) => (taken = resolve)));
    await wait(2_100);
    own.follow(true, null);
    taken(JPEG);
    await wait();
    expect(photos).toEqual([]);
  });

  it("says whether the class is on the screen and somebody sits there: once each time it changes, and again when asked anew", async () => {
    own.setCamera(camera());
    own.follow(true, null);
    own.follow(true, null);
    expect(of("here")).toEqual([{ type: "here", screen: true, face: null }]);
    page.visibilityState = "hidden";
    own.screenChanged();
    page.visibilityState = "visible";
    own.screenChanged();
    expect(of("here").slice(1)).toEqual([{ type: "here", screen: false, face: null }, { type: "here", screen: true, face: null }]);
    there = false;
    own.follow(true, WATCHED);
    await wait(2_100);
    expect(of("here").at(-1)).toEqual({ type: "here", screen: true, face: false });
    own.sayAgain();
    expect(of("here")).toHaveLength(5);
    // Nobody looks any more: nothing is known of the camera, and that is said too.
    own.follow(true, null);
    expect(of("here").at(-1)).toEqual({ type: "here", screen: true, face: null });
  });

  it("does not look for a face on a weak line or a weak device", async () => {
    light = true;
    own.setCamera(camera());
    own.follow(true, WATCHED);
    await wait(2_100);
    [light] = [false];
    vi.stubGlobal("navigator", { deviceMemory: 2 });
    await wait(20_000);
    expect(photos).toHaveLength(2);
    expect(eyes[0]!.someoneThere).not.toHaveBeenCalled();
  });

  it("is told before their camera is sent live, and when it is over", async () => {
    own.setCamera(camera("mine"));
    own.follow(true, null);
    own.onLook({ type: "look", t: 1, id: "L1", on: true, token: "pass-1" });
    expect(order).toEqual(["seen true"]);
    expect(lines[0]!.send).toHaveBeenCalledWith({ ...SERVER, token: "pass-1" }, { id: "mine" }, false);
    await wait();
    expect(of("look")).toEqual([{ type: "look", id: "L1", on: true }]);
    own.onLook({ type: "look", t: 1, id: "L1", on: true, token: "pass-1" }); // said twice
    own.onLook({ type: "look", t: 2, id: "L0", on: false }); // an earlier one
    expect(lines).toHaveLength(1);
    own.onLook({ type: "look", t: 2, id: "L1", on: false });
    expect(order).toEqual(["seen true", "seen false"]);
    expect(lines[0]!.close).toHaveBeenCalled();
    expect(of("look")).toHaveLength(1);
  });

  it.each([
    ["the camera could not be sent", async () => { lines[0]!.send.mockResolvedValue(false); }],
    ["the room was shut", async () => { await wait(); lines[0]!.events.onOver(); }],
    ["the line to the class is down", async () => { await wait(); own.follow(false, null); }],
  ])("stops being seen, and says so, when %s", async (_name, happens) => {
    own.setCamera(camera());
    own.follow(true, null);
    const makes = own as unknown as { link: { makeLook(e: LookEvents): FakeLine } };
    const make = makes.link.makeLook;
    makes.link.makeLook = (events) => {
      const line = make(events);
      if (_name.startsWith("the camera")) line.send.mockResolvedValue(false);
      return line;
    };
    own.onLook({ type: "look", t: 1, id: "L1", on: true, token: "p" });
    await happens();
    await wait();
    expect(order).toEqual(["seen true", "seen false"]);
    expect(lines[0]!.close).toHaveBeenCalled();
    expect(of("look").at(-1)).toEqual({ type: "look", id: "L1", on: false });
  });

  it("cannot be seen without an open camera; shutting it ends a look at once", async () => {
    own.follow(true, null);
    own.onLook({ type: "look", t: 1, id: "L1", on: true, token: "p" });
    expect([of("look"), lines, order]).toEqual([[{ type: "look", id: "L1", on: false }], [], []]);
    own.setCamera(camera());
    own.onLook({ type: "look", t: 1, id: "L2", on: true, token: "p" });
    await wait();
    own.setCamera(null);
    expect(order).toEqual(["seen true", "seen false"]);
    expect(lines[0]!.close).toHaveBeenCalled();
  });
});

describe("an assistant, looking at the class", () => {
  let shown: WallShown;
  let wall: WallSight;
  const asked = () => of("control").map((said) => ({ ...said, type: undefined }));
  const opened = (id: string, identity: string) =>
    wall.onLooking({ type: "looking", t: 1, id, identity, name: "x", token: `pass-${id}` });
  const closed = (id: string | null, reason: string | null) => wall.onLooking({ type: "looking", t: 1, id, identity: null, reason });

  beforeEach(() => {
    vi.stubGlobal("URL", { createObjectURL: vi.fn(() => "blob:1"), revokeObjectURL: vi.fn() });
    shown = WALL_SHUT;
    wall = new WallSight({
      ...link(), sendPhoto: () => undefined, onChange: (next) => void (shown = next),
      nameOf: (identity) => ({ u_amit: "Amit", u_bela: "Bela" })[identity] ?? null,
    });
    wall.follow(true, null, "u_asha");
  });

  it("asks for the photos while they are on the screen, and again when the class forgot", () => {
    wall.setOpen(true);
    wall.follow(true, null, "u_asha");
    wall.follow(true, WATCHED, "u_asha");
    expect(asked()).toEqual([{ action: "watch", on: true }]);
    // The class moved to another server, which knows of nobody looking.
    wall.follow(false, null, "u_asha");
    wall.follow(true, null, "u_asha");
    wall.follow(true, null, "u_asha");
    expect(asked()).toHaveLength(2);
    wall.follow(true, WATCHED, "u_asha");
    wall.setOpen(false);
    wall.follow(true, null, "u_asha");
    expect(asked().slice(1)).toEqual([{ action: "watch", on: true }, { action: "watch", on: false }]);
  });

  it("asks for no more photos when they were closed while the line was down", () => {
    wall.setOpen(true);
    wall.follow(true, WATCHED, "u_asha");
    wall.follow(false, WATCHED, "u_asha");
    wall.setOpen(false);
    expect(asked()).toHaveLength(1);
    // The same seat comes back, and the class still sends to it.
    wall.follow(true, WATCHED, "u_asha");
    wall.follow(true, WATCHED, "u_asha");
    wall.follow(true, null, "u_asha");
    expect(asked().slice(1)).toEqual([{ action: "watch", on: false }]);
  });

  it("keeps photos only while it looks, and lets go of one that nothing has replaced for a minute", () => {
    wall.onPhoto("u_amit", JPEG);
    expect(wall.photos.get("u_amit")).toBeNull();
    wall.setOpen(true);
    wall.onPhoto("u_amit", JPEG);
    expect(wall.photos.get("u_amit")).toMatchObject({ url: "blob:1" });
    vi.setSystemTime(Date.now() + 66_000);
    wall.follow(true, WATCHED, "u_asha");
    expect(wall.photos.get("u_amit")).toBeNull();
    wall.onPhoto("u_amit", JPEG);
    wall.setOpen(false);
    expect(wall.photos.get("u_amit")).toBeNull();
  });

  it("opens one learner's camera, shows it once it arrives, and closes it", async () => {
    wall.setOpen(true);
    const place = {} as HTMLElement;
    wall.lookAt("u_amit");
    expect(shown.look).toEqual({ identity: "u_amit", name: "Amit", on: false });
    wall.mount(place);
    opened("L1", "u_amit");
    expect(lines[0]!.watch).toHaveBeenCalledWith({ ...SERVER, token: "pass-L1" }, "u_amit");
    expect(lines[0]!.mount).toHaveBeenLastCalledWith(place);
    lines[0]!.events.onPicture?.(true);
    expect(shown.look?.on).toBe(true);
    await wait(60_000); // it has come: nobody waits for it any more
    expect(shown).toMatchObject({ look: { on: true }, problem: null });
    wall.lookAt(null);
    expect(lines[0]!.close).toHaveBeenCalled();
    expect(shown).toMatchObject({ look: null, problem: null });
    expect(asked()).toEqual([{ action: "watch", on: true }, { action: "look", identity: "u_amit" }, { action: "look", identity: null }]);
  });

  it.each([
    ["left", () => closed("L1", "left"), "left"],
    ["shut their camera", () => closed("L1", "camera_off"), "camera_off"],
  ])("says why, when the learner %s", (_name, happens, reason) => {
    wall.setOpen(true);
    wall.lookAt("u_amit");
    opened("L1", "u_amit");
    lines[0]!.events.onPicture?.(true);
    happens();
    expect(shown).toMatchObject({ look: null, problem: { name: "Amit", reason } });
    expect(lines[0]!.close).toHaveBeenCalled();
    // Asking for somebody else puts the old trouble away.
    wall.follow(true, WATCHED, "u_asha");
    wall.lookAt("u_bela");
    expect(shown).toMatchObject({ look: { name: "Bela" }, problem: null });
  });

  it.each([
    ["the picture is lost on the way", () => lines[0]!.events.onOver(), "again"],
    ["this person's own line goes", () => wall.follow(false, null, "u_asha"), "again"],
    ["the room cannot be reached from here", () => undefined, "failed"],
  ])("tells the class to let the learner go when %s", async (_name, happens, reason) => {
    const makes = wall as unknown as { link: { makeLook(e: LookEvents): FakeLine } };
    const make = makes.link.makeLook;
    makes.link.makeLook = (events) => {
      const line = make(events);
      if (reason === "failed") line.watch.mockResolvedValue(false);
      return line;
    };
    wall.setOpen(true);
    wall.lookAt("u_amit");
    opened("L1", "u_amit");
    happens();
    await wait();
    expect(shown).toMatchObject({ look: null, problem: { name: "Amit", reason } });
    expect(asked().at(-1)).toEqual({ action: "look", identity: null });
  });

  it("says so when the class refuses, or when nothing comes in time", async () => {
    wall.lookAt("u_amit");
    closed(null, "camera_off");
    expect(shown.problem).toEqual({ name: "Amit", reason: "camera_off" });
    wall.lookAt("u_bela");
    opened("L2", "u_bela");
    await wait(20_100);
    expect(shown).toMatchObject({ look: null, problem: { name: "Bela", reason: "no_answer" } });
    expect(asked().at(-1)).toEqual({ action: "look", identity: null });
  });

  it("follows the last tap: an earlier learner's pass is not used, and a newer one for the same learner is", () => {
    wall.lookAt("u_amit");
    wall.lookAt("u_bela");
    opened("L1", "u_amit");
    expect(lines).toHaveLength(0);
    opened("L2", "u_bela");
    wall.lookAt("u_amit");
    expect(lines[0]!.close).toHaveBeenCalled();
    closed("L2", null); // about the one before
    expect(shown.look?.identity).toBe("u_amit");
    opened("L1", "u_amit"); // from the first tap, still on its way
    opened("L3", "u_amit");
    expect(lines.map((line) => line.close.mock.calls.length)).toEqual([1, 1, 0]);
    lines[1]!.events.onOver(); // the room of the first tap goes
    expect(shown.look?.identity).toBe("u_amit");
  });
});
