import { describe, expect, it } from "vitest";
import { embedCanInteract, embedControlGroup, linkedPlayerFor, readLinkedPlayerMessage } from "./board-kinds";
import { boardQuestionsOf, clampQuestionIndex, looksLikeHtml } from "./board-question";
import { parseBoardScene, readEmbedData, embedSourceKey } from "./board-scene";
import { sheetStyle } from "./board-background";
import { clampScroll, pageDocument, PAGE_HEIGHT_MESSAGE, readPageHeight } from "./board-page";

const WHITE = "#ffffff"; // design-lint-ignore: scene data

const placed = (id: string, vboard: unknown) => ({
  id,
  type: "embeddable",
  x: 0,
  y: 0,
  width: 400,
  height: 300,
  customData: { vboard },
});
const base = { slide_id: "s1", chapter_id: "c1", title: "T" };
const NEW_KINDS = [
  { ...base, kind: "html", source: {}, state: { y: 40 } },
  { ...base, kind: "doc", source: {}, state: { y: 0 } },
  { ...base, kind: "youtube", source: { url: "https://youtu.be/dQw4w9WgXcQ", source_type: "YOUTUBE" }, state: { t: 9 } },
  { ...base, kind: "ai_video", source: { video_id: "v1" }, state: {} },
  { ...base, kind: "audio", source: { url: "file-a", source_type: "FILE" }, state: { t: 2 } },
  { ...base, kind: "question", source: {}, state: { index: 0, revealed: true } },
  { ...base, kind: "quiz", source: {}, state: { index: 3, revealed: false } },
  { ...base, kind: "card", source: { slide_type: "ASSIGNMENT", doc_type: "" }, state: {} },
];

describe("kinds added after the first three", () => {
  it("reads each one exactly as the teacher's app saved it", () => {
    for (const data of NEW_KINDS) {
      const read = readEmbedData(placed(data.kind, data));
      expect(read).toEqual(data);
      expect(read && embedSourceKey(read)).toContain(data.kind);
    }
  });

  it("keeps a damaged or future item on the board as a titled placeholder", () => {
    const board = parseBoardScene(
      JSON.stringify({
        v: 1,
        elements: [
          placed("a", { kind: "html", title: "No slide" }),
          placed("b", { kind: "hologram", title: "From a newer app", source: { x: 1 } }),
          placed("c", NEW_KINDS[7]),
        ],
        app_state: {},
        files: {},
      })
    );
    expect(board.status).toBe("ok");
    expect(board.embeds.map((item) => [item.id, item.data?.kind ?? null, item.title])).toEqual([
      ["a", null, "No slide"],
      ["b", null, "From a newer app"],
      ["c", "card", "T"],
    ]);
  });

  it("knows which controls each kind gets", () => {
    expect(embedControlGroup("deck")).toBe("pager");
    expect(embedControlGroup("audio")).toBe("media");
    expect(embedControlGroup("youtube")).toBe("media");
    expect(embedControlGroup("doc")).toBe("scroll");
    expect(embedControlGroup("quiz")).toBe("question");
    expect(embedControlGroup("card")).toBe("none");
    expect(embedCanInteract("ai_video")).toBe(true);
    expect(embedCanInteract("pdf")).toBe(false);
  });
});

describe("linked videos", () => {
  it("builds the provider's player and reads its reports", () => {
    expect(linkedPlayerFor("https://youtu.be/dQw4w9WgXcQ", 30, "https://app.test")?.src).toContain("start=30");
    expect(linkedPlayerFor("https://vimeo.com/123", 0, "")?.provider).toBe("vimeo");
    expect(linkedPlayerFor("https://example.com/x", 0, "")).toBeNull();
    expect(
      readLinkedPlayerMessage("youtube", JSON.stringify({ event: "infoDelivery", info: { currentTime: 3, playerState: 2 } }))
    ).toEqual({ ready: true, time: 3, playing: false, ended: false });
    expect(readLinkedPlayerMessage("vimeo", "nonsense")).toBeNull();
  });
});

describe("pages and questions", () => {
  it("frames a page and follows only its own height", () => {
    expect(pageDocument("<p>Hi</p>")).toContain(PAGE_HEIGHT_MESSAGE);
    expect(readPageHeight({ type: PAGE_HEIGHT_MESSAGE, height: 300 })).toBe(300);
    expect(readPageHeight({ type: "other", height: 300 })).toBeNull();
    expect(clampScroll(900, 1000, 400)).toBe(600);
    expect(looksLikeHtml("<p>x</p>")).toBe(true);
    expect(looksLikeHtml("0a1b2c3d-1111-2222-3333-444455556666")).toBe(false);
  });

  it("shows questions without any answer key", () => {
    const [question] = boardQuestionsOf({
      source_type: "QUESTION",
      question_slide: {
        text_data: { content: "2 + 2?" },
        options: [{ id: "a", text: { content: "3" } }, { id: "b", text: { content: "4" } }],
      },
    });
    expect(question).toEqual({
      passageHtml: "",
      html: "2 + 2?",
      options: [
        { id: "a", html: "3" },
        { id: "b", html: "4" },
      ],
    });
    const quiz = boardQuestionsOf({
      source_type: "QUIZ",
      quiz_slide: {
        questions: [
          { question_order: 1, text: { content: "B" } },
          { question_order: 0, text: { content: "A" } },
          { question_order: 2, status: "DELETED", text: { content: "X" } },
        ],
      },
    });
    expect(quiz.map((item) => item.html)).toEqual(["A", "B"]);
    expect(boardQuestionsOf(null)).toEqual([]);
    expect(clampQuestionIndex(9, 2)).toBe(1);
  });
});

describe("the board's sheet", () => {
  const scene = (appState: Record<string, unknown>) =>
    JSON.stringify({ v: 1, elements: [placed("c", NEW_KINDS[7])], app_state: appState, files: {} });

  it("is a plain light sheet unless the board says otherwise", () => {
    expect(parseBoardScene(scene({}))).toMatchObject({ theme: "light", pattern: "plain" });
    expect(parseBoardScene(scene({ board_theme: "dark", board_pattern: "dots" }))).toMatchObject({
      theme: "dark",
      pattern: "dots",
    });
    expect(parseBoardScene(scene({ board_theme: "neon", board_pattern: 7 }))).toMatchObject({
      theme: "light",
      pattern: "plain",
    });
  });

  it("paints rules that follow the view", () => {
    const view = { scrollX: 0, scrollY: 0, zoom: 1 };
    expect(sheetStyle({ background: WHITE, theme: "light", pattern: "plain", view })).toEqual({
      backgroundColor: WHITE,
    });
    const dark = sheetStyle({ background: WHITE, theme: "dark", pattern: "grid", view });
    expect(dark.backgroundColor).not.toBe(WHITE);
    expect(dark.backgroundImage).toContain("linear-gradient");
  });
});
