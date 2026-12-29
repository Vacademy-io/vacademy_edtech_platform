import type { SubjectType } from "@/stores/study-library/use-study-library-store";
import type { Chapter, ModuleWithChapters } from "@/types/course-structure";
import type { Slide } from "@/hooks/study-library/use-slides";
import type { DripConditionEvaluation } from "@/utils/drip-conditions";
import { isItemLocked, shouldFilterItem } from "@/components/drip-conditions/helpers";
import { slideKind } from "../fun/course-outline";

/**
 * Coaching: the course outline as lists that open one inside the other
 * (subjects, then chapters, then lessons), instead of one tree. It is built
 * from what the outline has loaded and follows the same rules on what is
 * hidden or locked, depth by depth.
 */
export type Evaluations = Record<string, DripConditionEvaluation>;

export interface OutlineData {
  /** Levels the course shows: 5 subject to slide, down to 2 slides only. */
  depth: number;
  /** A depth-2 course whose one chapter is a placeholder: its slides are the list. */
  flat: boolean;
  subjects: SubjectType[];
  modulesBySubject: Record<string, ModuleWithChapters[] | undefined>;
  subjectEvaluations: Evaluations;
  moduleEvaluations: Evaluations;
  chapterEvaluations: Evaluations;
  slideEvaluations: Evaluations;
}

export interface ChapterEntry {
  subject: SubjectType;
  mod: ModuleWithChapters;
  chapter: Chapter;
  /** Its place in the list it is shown in, from 1. */
  number: number;
  locked: boolean;
  unlockMessage?: string | null;
}

export interface ModuleGroup {
  subject: SubjectType;
  mod: ModuleWithChapters;
  /** Its name is printed over its chapters. */
  named: boolean;
  locked: boolean;
  unlockMessage?: string | null;
  chapters: ChapterEntry[];
}

const isPlaceholder = (name: string | null | undefined): boolean => {
  const text = (name ?? "").trim().toLowerCase();
  return text === "" || text === "default";
};

/** Depth 5 reads subject, module and slide locks. The flat list reads slide locks. Depths 3 and 4 read the chapter's only. */
export const readsSlideLocks = (data: Pick<OutlineData, "depth" | "flat">): boolean => data.depth === 5 || data.flat;

/** The chapters of one subject, or of the whole course when it has no subject level, under their modules. */
export function moduleGroups(data: OutlineData, subjectId: string | null): ModuleGroup[] {
  const moduleLocks = data.depth === 5;
  const groups: ModuleGroup[] = [];
  let number = 0;
  for (const subject of data.subjects) {
    if (subjectId !== null && subject.id !== subjectId) continue;
    for (const mod of data.modulesBySubject[subject.id] ?? []) {
      const moduleEval = moduleLocks ? data.moduleEvaluations[mod.module.id] : undefined;
      if (shouldFilterItem(moduleEval)) continue;
      const locked = isItemLocked(moduleEval);
      const chapters: ChapterEntry[] = [];
      for (const chapter of mod.chapters ?? []) {
        const chapterEval = data.chapterEvaluations[chapter.id];
        if (shouldFilterItem(chapterEval)) continue;
        number += 1;
        chapters.push({
          subject,
          mod,
          chapter,
          number,
          locked: locked || isItemLocked(chapterEval),
          unlockMessage: (locked ? moduleEval : chapterEval)?.unlockMessage,
        });
      }
      groups.push({
        subject,
        mod,
        named: data.depth >= 4 && !isPlaceholder(mod.module.module_name),
        locked,
        unlockMessage: moduleEval?.unlockMessage,
        chapters,
      });
    }
  }
  return groups;
}

/** A chapter's slides as this learner may see them listed. */
export function listedSlides(data: OutlineData, slides: Slide[] | undefined): Slide[] {
  if (!slides) return [];
  return readsSlideLocks(data) ? slides.filter((slide) => !shouldFilterItem(data.slideEvaluations[slide.id])) : slides;
}

export const slideLock = (
  data: OutlineData,
  entry: ChapterEntry,
  slide: Slide,
): { locked: boolean; unlockMessage?: string | null } => {
  const slideEval = readsSlideLocks(data) ? data.slideEvaluations[slide.id] : undefined;
  const locked = entry.locked || isItemLocked(slideEval);
  return { locked, unlockMessage: locked ? (slideEval?.unlockMessage ?? entry.unlockMessage) : null };
};

/** Reading material: a PDF, a document or a presentation. */
export const isMaterial = (slide: Slide): boolean => {
  const kind = slideKind(slide);
  return kind === "pdf" || kind === "doc" || kind === "presentation";
};

export type OutlineView =
  | { level: "root" }
  | { level: "subject"; subject: SubjectType }
  | { level: "chapter"; entry: ChapterEntry };

/**
 * What the address opens (`at` is the id of a subject or a chapter). Null when
 * it names nothing this learner can open: hidden, locked or not in the course.
 */
export function resolveView(data: OutlineData, at: string | null | undefined): OutlineView | null {
  if (!at) return { level: "root" };
  if (data.flat) return null;
  if (data.depth === 5) {
    const subject = data.subjects.find((item) => item.id === at);
    if (subject) {
      const subjectEval = data.subjectEvaluations[subject.id];
      return shouldFilterItem(subjectEval) || isItemLocked(subjectEval) ? null : { level: "subject", subject };
    }
  }
  for (const subject of data.subjects) {
    if (data.depth === 5) {
      const subjectEval = data.subjectEvaluations[subject.id];
      if (shouldFilterItem(subjectEval) || isItemLocked(subjectEval)) continue;
    }
    // Numbered as in the list it was opened from.
    for (const group of moduleGroups(data, data.depth === 5 ? subject.id : null)) {
      const entry = group.chapters.find((item) => item.chapter.id === at);
      if (entry) return entry.locked ? null : { level: "chapter", entry };
    }
  }
  return null;
}
