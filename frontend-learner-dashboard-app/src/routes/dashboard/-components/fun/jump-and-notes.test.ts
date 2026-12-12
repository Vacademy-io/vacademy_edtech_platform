/**
 * @vitest-environment jsdom
 */
import { describe, expect, it } from "vitest";
import { jumpBackLessons } from "./FunContinueFold";
import { noteOpensLesson, noteSource, noteText } from "./FunNotesCard";
import type { DashboardSlide } from "../../-types/dashboard-data-types";
import type { LearnerNote } from "@/lib/notes/types";

const slide = (id: string) => ({ slide_id: id }) as DashboardSlide;

describe("jumpBackLessons", () => {
  it("lists the in-progress lessons except the one the hero offers, in order", () => {
    expect(jumpBackLessons([slide("a"), slide("b"), slide("c")], "b").map((s) => s.slide_id)).toEqual(["a", "c"]);
    expect(jumpBackLessons([slide("a"), slide("b")], null).map((s) => s.slide_id)).toEqual(["a", "b"]);
  });
});

describe("notes on the home", () => {
  it("shows the highlighted passage, else the learner's own words", () => {
    expect(noteText({ quote_text: " Mania is… ", note_text: "remember" })).toBe("Mania is…");
    expect(noteText({ quote_text: null, note_text: "remember this" })).toBe("remember this");
    expect(noteText({ quote_text: "", note_text: null })).toBe("");
  });
  it("names where the note was made, from what is known", () => {
    expect(noteSource({ slide_title: "Definitions", chapter_name: "Chapter 1" })).toBe("Definitions · Chapter 1");
    expect(noteSource({ slide_title: "Definitions", chapter_name: null })).toBe("Definitions");
    expect(noteSource({ slide_title: "The Cell", chapter_name: "The Cell" })).toBe("The Cell");
  });
  it("opens a lesson only with the whole path to it", () => {
    const full = { subject_id: "s", module_id: "m", chapter_id: "c", package_session_id: "p" } as LearnerNote;
    expect(noteOpensLesson(full)).toBe(true);
    expect(noteOpensLesson({ ...full, chapter_id: null })).toBe(false);
  });
});
