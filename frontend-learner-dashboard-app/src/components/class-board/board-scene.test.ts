import { describe, expect, it } from "vitest";
import {
  BOARD_BACKGROUND,
  initialDeckIndex,
  initialPdfPage,
  initialVideoTime,
  isHostedEmbed,
  isPlayableVideoSource,
  parseBoardScene,
  readBox,
  readEmbedData,
  safeBackground,
} from "./board-scene";

const NAVY = "#1e1e1e"; // design-lint-ignore: scene data
const CREAM = "#fdf6e3"; // design-lint-ignore: scene data

const embed = (id: string, vboard: unknown, box: Record<string, unknown> = {}) => ({
  id,
  type: "embeddable",
  x: 100,
  y: 200,
  width: 640,
  height: 360,
  angle: 0,
  strokeColor: "transparent",
  backgroundColor: "transparent",
  link: `https://board.vacademy.io/c/${id}`,
  customData: { vboard },
  ...box,
});
const deck = { kind: "deck", slide_id: "s1", chapter_id: "c1", title: "Forces", source: { base_url: "https://cdn/decks/1/" }, state: { index: 4 } };
const pdf = { kind: "pdf", slide_id: "s2", chapter_id: null, title: "Notes", source: { file_id: "file-9" }, state: { page: 2 } };
const video = { kind: "video", slide_id: "s3", chapter_id: "c1", title: "Demo", source: { url: "file-v", source_type: "FILE_ID" }, state: { t: 12.34 } };
const stroke = { id: "ink1", type: "freedraw", x: 0, y: 0, width: 50, height: 20, points: [[0, 0], [50, 20]], strokeColor: NAVY };

// Exactly the shape the teacher's app writes (its board-scene.ts serializeScene).
const saved = (elements: unknown[], appState: Record<string, unknown> = {}) =>
  JSON.stringify({
    v: 1,
    elements,
    app_state: { view_background_color: CREAM, scroll_x: -40, scroll_y: 25, zoom: 0.8, ...appState },
    files: { f1: { id: "f1", mimeType: "image/png", dataURL: "data:image/png;base64,AAAA" } },
  });

describe("parseBoardScene", () => {
  it("splits a saved board into the drawing, placed items and frames", () => {
    const board = parseBoardScene(
      saved([
        embed("e1", deck),
        embed("e2", pdf, { x: 900 }),
        embed("e3", video, { y: 900 }),
        { id: "fr1", type: "frame", x: 0, y: 0, width: 800, height: 600, name: " Newton's laws " },
        { id: "fr2", type: "frame", x: 0, y: 700, width: 800, height: 600, name: null },
        stroke,
        { id: "img", type: "image", x: 5, y: 5, width: 10, height: 10, fileId: "f1" },
      ])
    );
    expect(board.status).toBe("ok");
    expect(board.embeds.map((e) => [e.id, e.data?.kind, e.title])).toEqual([
      ["e1", "deck", "Forces"],
      ["e2", "pdf", "Notes"],
      ["e3", "video", "Demo"],
    ]);
    expect(board.embeds[0]).toMatchObject({ x: 100, y: 200, width: 640, height: 360, angle: 0 });
    expect(board.frames).toEqual([
      { id: "fr1", name: "Newton's laws", x: 0, y: 0, width: 800, height: 600, angle: 0 },
      { id: "fr2", name: null, x: 0, y: 700, width: 800, height: 600, angle: 0 },
    ]);
    // Placed items are never part of the drawing layer; frames are (they are drawn).
    expect(board.ink.map((e) => e.id)).toEqual(["fr1", "fr2", "ink1", "img"]);
    expect(board.background).toBe(CREAM);
    expect(board.savedView).toEqual({ scrollX: -40, scrollY: 25, zoom: 0.8 });
    expect(Object.keys(board.files)).toEqual(["f1"]);
  });

  it("treats a board that was never saved as empty", () => {
    for (const raw of [null, undefined, "", "   "]) {
      expect(parseBoardScene(raw).status).toBe("empty");
    }
    expect(parseBoardScene(saved([])).status).toBe("empty");
  });

  it("never throws, and calls anything else unreadable", () => {
    const bad: unknown[] = ["{not json", "null", "42", '"text"', "[]", "{}", '{"elements":"x"}', 42, {}, [], true];
    for (const raw of bad) {
      expect(() => parseBoardScene(raw)).not.toThrow();
      expect(parseBoardScene(raw).status).toBe("unreadable");
      expect(parseBoardScene(raw).ink).toEqual([]);
    }
  });

  it("drops broken elements and keeps the rest", () => {
    const board = parseBoardScene(
      saved([
        null,
        "x",
        42,
        { type: "rectangle" },
        { id: "", type: "rectangle" },
        { id: "gone", type: "rectangle", isDeleted: true },
        stroke,
        { ...stroke },
        embed("nobox", deck, { width: "wide" }),
        embed("flat", deck, { height: 0 }),
        embed("damaged", { kind: "deck", title: "Lost deck", source: {} }),
        embed("alien", { kind: "hologram", title: "?" }),
        { id: "yt", type: "embeddable", x: 0, y: 0, width: 10, height: 10, link: "https://youtube.com/x" },
      ])
    );
    expect(board.ink.map((e) => e.id)).toEqual(["ink1", "yt"]);
    // A placed item with a damaged reference keeps its box and shows as "not available".
    expect(board.embeds.map((e) => [e.id, e.data, e.title])).toEqual([
      ["damaged", null, "Lost deck"],
      ["alien", null, "?"],
    ]);
  });

  it("falls back for a missing view or colour", () => {
    const board = parseBoardScene(JSON.stringify({ v: 1, elements: [stroke], app_state: { zoom: 0 } }));
    expect(board.savedView).toBeNull();
    expect(board.background).toBe(BOARD_BACKGROUND);
    expect(parseBoardScene(JSON.stringify({ elements: [stroke] })).status).toBe("ok");
  });
});

describe("readEmbedData / readBox / isHostedEmbed", () => {
  it("reads each kind and normalises its saved position", () => {
    expect(readEmbedData(embed("a", deck))).toEqual(deck);
    expect(readEmbedData(embed("a", { ...deck, state: { index: -3 } }))?.state).toEqual({ index: 0 });
    expect(readEmbedData(embed("a", { ...pdf, state: { page: 2.9 } }))?.state).toEqual({ page: 2 });
    expect(readEmbedData(embed("a", video))?.state).toEqual({ t: 12.3 });
    expect(readEmbedData(embed("a", { ...video, state: {} }))?.state).toEqual({ t: 0 });
    expect(readEmbedData(embed("a", { ...deck, chapter_id: "" }))?.chapter_id).toBeNull();
  });

  it("returns null for anything that is not a readable placed item", () => {
    for (const el of [null, undefined, 1, "x", {}, { type: "embeddable" }, { type: "rectangle", customData: { vboard: deck } }]) {
      expect(readEmbedData(el)).toBeNull();
    }
    expect(readEmbedData(embed("a", { kind: "pdf", source: {} }))).toBeNull();
    expect(readEmbedData(embed("a", { kind: "video", source: { url: "" } }))).toBeNull();
  });

  it("recognises the board's own embeds the way the editor's guard does", () => {
    expect(isHostedEmbed(embed("a", deck))).toBe(true);
    expect(isHostedEmbed(embed("a", { kind: "anything" }))).toBe(true);
    expect(isHostedEmbed(embed("a", {}))).toBe(false);
    expect(isHostedEmbed({ type: "embeddable", link: "https://youtube.com" })).toBe(false);
    expect(isHostedEmbed({ type: "rectangle", customData: { vboard: deck } })).toBe(false);
  });

  it("normalises a box drawn backwards and rejects an unusable one", () => {
    expect(readBox({ x: 100, y: 50, width: -40, height: -10, angle: 0.5 })).toEqual({
      x: 60,
      y: 40,
      width: 40,
      height: 10,
      angle: 0.5,
    });
    expect(readBox({ x: 0, y: 0, width: 0, height: 10 })).toBeNull();
    expect(readBox({ x: Number.NaN, y: 0, width: 1, height: 1 })).toBeNull();
    expect(readBox(null)).toBeNull();
  });

  it("only paints with a plain colour", () => {
    expect(safeBackground(CREAM)).toBe(CREAM);
    expect(safeBackground("white")).toBe("white");
    expect(safeBackground("transparent")).toBe(BOARD_BACKGROUND);
    expect(safeBackground("url(javascript:alert(1))")).toBe(BOARD_BACKGROUND);
    expect(safeBackground(undefined)).toBe(BOARD_BACKGROUND);
  });
});

describe("saved position → where a player opens", () => {
  it("opens a deck on the saved step, inside the deck", () => {
    expect(initialDeckIndex({ index: 4 }, 10)).toBe(4);
    expect(initialDeckIndex({ index: 40 }, 10)).toBe(9);
    expect(initialDeckIndex({ index: -1 }, 10)).toBe(0);
    expect(initialDeckIndex({ index: 3 }, 0)).toBe(0);
  });

  it("opens a PDF on the saved page, inside the document", () => {
    expect(initialPdfPage({ page: 2 }, 8)).toBe(2);
    expect(initialPdfPage({ page: 99 }, 8)).toBe(7);
    expect(initialPdfPage({ page: Number.NaN }, 8)).toBe(0);
  });

  it("opens a video at the saved second, never past the end", () => {
    expect(initialVideoTime({ t: 12.3 }, 60)).toBe(12.3);
    expect(initialVideoTime({ t: 90 }, 60)).toBeCloseTo(59.95);
    expect(initialVideoTime({ t: -5 }, 60)).toBe(0);
    expect(initialVideoTime({ t: 7 }, Number.NaN)).toBe(7);
  });

  it("plays uploaded files, not links to other players", () => {
    expect(isPlayableVideoSource({ url: "f", source_type: "FILE_ID" })).toBe(true);
    expect(isPlayableVideoSource({ url: "https://x/y.mp4", source_type: "" })).toBe(true);
    expect(isPlayableVideoSource({ url: "abc", source_type: "YOUTUBE" })).toBe(false);
  });
});
