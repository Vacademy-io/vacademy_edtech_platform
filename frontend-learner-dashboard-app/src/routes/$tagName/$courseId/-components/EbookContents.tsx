import React, { useMemo, useState } from "react";
import axios from "axios";
import { useQueries, useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import {
  BookOpenText,
  CaretDown,
  ClipboardText,
  FileText,
  ListChecks,
  Lock,
  PencilLine,
  PlayCircle,
  Stack,
} from "@phosphor-icons/react";
import { GET_SLIDES_PUBLIC, MODULES_WITH_CHAPTERS } from "@/constants/urls";
import { cn } from "@/lib/utils";
import type { FreePreviewRows } from "../../-components/CourseStructureDetails";
import { FreeTag } from "../../-components/free-preview/FreeTag";

/**
 * The ebook page's "What's inside" strip and table of contents, read from the
 * course's own outline through the open (no-login) study-library endpoints.
 * Shows titles and item types only: no slide content is requested, so nothing
 * is readable before purchase. Renders nothing for a course without chapters
 * (a single PDF), so other institutes' ebook pages look as before.
 */

interface RawChapter {
  id: string;
  chapter_name?: string | null;
  chapter_order?: number | null;
  status?: string | null;
  is_hidden?: boolean | null;
  video_count?: number | null;
  pdf_count?: number | null;
  doc_count?: number | null;
  question_slide_count?: number | null;
  assignment_slide_count?: number | null;
}

interface RawModuleWithChapters {
  module_order?: number | null;
  chapters?: RawChapter[] | null;
}

interface RawSlide {
  id: string;
  title?: string | null;
  source_type?: string | null;
  status?: string | null;
  slide_order?: number | null;
}

export interface EbookChapter {
  id: string;
  name: string;
  /** Counts from the chapter row, used until its items are loaded. */
  videos: number;
  sections: number;
  quizzes: number;
  assignments: number;
}

export interface EbookItem {
  id: string;
  title: string;
  kind: "video" | "section" | "quiz" | "assignment" | "other";
}

/** Above this many chapters, items load only when a chapter is opened. */
const EAGER_CHAPTERS = 30;

const kindOf = (sourceType?: string | null): EbookItem["kind"] => {
  switch ((sourceType || "").toUpperCase()) {
    case "VIDEO":
      return "video";
    case "DOCUMENT":
    case "PDF":
      return "section";
    case "QUIZ":
    case "QUESTION":
      return "quiz";
    case "ASSIGNMENT":
      return "assignment";
    default:
      return "other";
  }
};

const fetchChapters = async (subjectIds: string[], packageSessionId: string): Promise<EbookChapter[]> => {
  const lists = await Promise.all(
    subjectIds.map((subjectId) =>
      axios
        .get<RawModuleWithChapters[]>(MODULES_WITH_CHAPTERS, { params: { subjectId, packageSessionId } })
        .then((r) => (Array.isArray(r.data) ? r.data : []))
        .catch(() => [] as RawModuleWithChapters[]),
    ),
  );
  const out: EbookChapter[] = [];
  for (const modules of lists) {
    const sorted = [...modules].sort((a, b) => (a.module_order ?? 0) - (b.module_order ?? 0));
    for (const m of sorted) {
      const chapters = [...(m.chapters ?? [])]
        .filter((c) => c?.id && c.is_hidden !== true && (c.status ?? "ACTIVE") !== "DELETED")
        .sort((a, b) => (a.chapter_order ?? 0) - (b.chapter_order ?? 0));
      for (const c of chapters) {
        out.push({
          id: c.id,
          name: (c.chapter_name || "").trim(),
          videos: c.video_count ?? 0,
          sections: (c.doc_count ?? 0) + (c.pdf_count ?? 0),
          quizzes: c.question_slide_count ?? 0,
          assignments: c.assignment_slide_count ?? 0,
        });
      }
    }
  }
  return out;
};

const fetchItems = async (chapterId: string): Promise<EbookItem[]> => {
  const r = await axios.get<RawSlide[]>(GET_SLIDES_PUBLIC, { params: { chapterId } });
  const slides = Array.isArray(r.data) ? r.data : [];
  return slides
    .filter((s) => s?.id && (s.status ?? "PUBLISHED") === "PUBLISHED")
    .sort((a, b) => (a.slide_order ?? 0) - (b.slide_order ?? 0))
    .map((s) => ({ id: s.id, title: (s.title || "").trim(), kind: kindOf(s.source_type) }));
};

export interface EbookOutline {
  chapters: EbookChapter[];
  /** Items per chapter id, once loaded. */
  items: Record<string, EbookItem[] | undefined>;
  loading: boolean;
  totals: { chapters: number; sections: number; videos: number; quizzes: number; assignments: number };
  open: (chapterId: string) => void;
}

export const useEbookOutline = ({
  enabled,
  subjectIds,
  packageSessionId,
}: {
  enabled: boolean;
  subjectIds: string[];
  packageSessionId?: string | null;
}): EbookOutline => {
  const on = enabled && subjectIds.length > 0 && !!packageSessionId;
  const chaptersQuery = useQuery({
    queryKey: ["ebook-outline", packageSessionId, subjectIds.join(",")],
    queryFn: () => fetchChapters(subjectIds, packageSessionId as string),
    enabled: on,
    staleTime: 5 * 60_000,
  });
  const chapters = useMemo(() => chaptersQuery.data ?? [], [chaptersQuery.data]);
  const [opened, setOpened] = useState<Set<string>>(() => new Set());
  const eager = chapters.length > 0 && chapters.length <= EAGER_CHAPTERS;
  const itemQueries = useQueries({
    queries: chapters.map((c) => ({
      queryKey: ["ebook-outline-items", c.id],
      queryFn: () => fetchItems(c.id),
      enabled: on && (eager || opened.has(c.id)),
      staleTime: 5 * 60_000,
    })),
  });
  const items: Record<string, EbookItem[] | undefined> = {};
  chapters.forEach((c, i) => {
    items[c.id] = itemQueries[i]?.data;
  });
  const allLoaded = chapters.length > 0 && chapters.every((c) => items[c.id]);
  const totals = { chapters: chapters.length, sections: 0, videos: 0, quizzes: 0, assignments: 0 };
  for (const c of chapters) {
    const list = allLoaded ? items[c.id] : undefined;
    if (list) {
      for (const it of list) {
        if (it.kind === "section") totals.sections += 1;
        else if (it.kind === "video") totals.videos += 1;
        else if (it.kind === "quiz") totals.quizzes += 1;
        else if (it.kind === "assignment") totals.assignments += 1;
      }
    } else {
      totals.sections += c.sections;
      totals.videos += c.videos;
      totals.quizzes += c.quizzes;
      totals.assignments += c.assignments;
    }
  }
  return {
    chapters,
    items,
    loading: on && (chaptersQuery.isLoading || (eager && !allLoaded && itemQueries.some((q) => q.isLoading))),
    totals,
    open: (id) =>
      setOpened((prev) => {
        if (prev.has(id)) return prev;
        const next = new Set(prev);
        next.add(id);
        return next;
      }),
  };
};

const KIND_ICON: Record<EbookItem["kind"], React.ElementType> = {
  video: PlayCircle,
  section: FileText,
  quiz: ListChecks,
  assignment: PencilLine,
  other: ClipboardText,
};

/** "5 chapters · 15 sections · 10 videos …" under the price. */
export const EbookInsideStrip: React.FC<{ outline: EbookOutline }> = ({ outline }) => {
  const { t } = useTranslation("coursePlayerB");
  const { totals } = outline;
  if (outline.loading && totals.chapters === 0) {
    return <div className="h-5 w-56 animate-pulse rounded-catalogue-md bg-catalogue-bg-muted" aria-hidden />;
  }
  if (totals.chapters === 0) return null;
  const word = (n: number, one: string, many: string, key: string) =>
    t(`courseDetails.ebook.inside.${key}${n === 1 ? "One" : ""}`, { count: n, defaultValue: n === 1 ? one : many });
  const parts = [
    { key: "chapters", icon: Stack, n: totals.chapters, text: word(totals.chapters, "{{count}} chapter", "{{count}} chapters", "chapters") },
    { key: "sections", icon: FileText, n: totals.sections, text: word(totals.sections, "{{count}} section", "{{count}} sections", "sections") },
    { key: "videos", icon: PlayCircle, n: totals.videos, text: word(totals.videos, "{{count}} video", "{{count}} videos", "videos") },
    { key: "quizzes", icon: ListChecks, n: totals.quizzes, text: word(totals.quizzes, "{{count}} quiz", "{{count}} quizzes", "quizzes") },
    {
      key: "assignments",
      icon: PencilLine,
      n: totals.assignments,
      text: word(totals.assignments, "{{count}} assignment", "{{count}} assignments", "assignments"),
    },
  ].filter((p) => p.n > 0);
  return (
    <ul
      aria-label={t("courseDetails.ebook.insideLabel", "What's inside")}
      className="flex flex-wrap gap-2"
    >
      {parts.map(({ key, icon: Icon, text }) => (
        <li
          key={key}
          className="inline-flex items-center gap-1.5 rounded-full border border-catalogue-border bg-catalogue-bg-subtle px-3 py-1 text-xs font-medium text-catalogue-text-secondary"
        >
          <Icon size={14} weight="duotone" className="text-primary-500" aria-hidden />
          {text}
        </li>
      ))}
    </ul>
  );
};

/** Chapters, each opening to its items (titles and types). Only free lessons open before purchase. */
export const EbookTableOfContents: React.FC<{ outline: EbookOutline; freePreview?: FreePreviewRows }> = ({ outline, freePreview }) => {
  const { t } = useTranslation("coursePlayerB");
  const [expanded, setExpanded] = useState<string | null>(null);
  const { chapters, items } = outline;
  if (outline.loading && chapters.length === 0) {
    return (
      <div className="space-y-3 rounded-2xl border border-catalogue-border bg-catalogue-bg p-6 sm:p-8" aria-hidden>
        <div className="h-5 w-40 animate-pulse rounded-catalogue-md bg-catalogue-bg-muted" />
        {[0, 1, 2].map((k) => (
          <div key={k} className="h-12 animate-pulse rounded-catalogue-md bg-catalogue-bg-muted" />
        ))}
      </div>
    );
  }
  if (chapters.length === 0) return null;
  return (
    <div className="rounded-2xl border border-catalogue-border bg-catalogue-bg p-6 sm:p-8">
      <div className="mb-4 flex items-center gap-2">
        <BookOpenText size={20} weight="duotone" className="text-primary-500" aria-hidden />
        <h2 className="text-lg font-semibold text-catalogue-text-primary">
          {t("courseDetails.ebook.tocTitle", "Table of contents")}
        </h2>
      </div>
      <ol className="divide-y divide-catalogue-border overflow-hidden rounded-catalogue-md border border-catalogue-border">
        {chapters.map((c, i) => {
          const isOpen = expanded === c.id;
          const list = items[c.id];
          const panelId = `ebook-toc-${c.id}`;
          return (
            <li key={c.id}>
              <button
                type="button"
                aria-expanded={isOpen}
                aria-controls={panelId}
                onClick={() => {
                  outline.open(c.id);
                  setExpanded(isOpen ? null : c.id);
                }}
                className="flex w-full items-center gap-3 bg-catalogue-bg px-4 py-3 text-start transition-colors hover:bg-catalogue-bg-subtle focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-primary-500"
              >
                <span className="flex size-7 shrink-0 items-center justify-center rounded-full bg-primary-50 text-xs font-semibold text-primary-500">
                  {i + 1}
                </span>
                <span className="min-w-0 flex-1">
                  <span className="block text-sm font-semibold text-catalogue-text-primary">{c.name}</span>
                  {list && (
                    <span className="block text-xs text-catalogue-text-muted">
                      {t(list.length === 1 ? "courseDetails.ebook.itemsOne" : "courseDetails.ebook.items", {
                        count: list.length,
                        defaultValue: list.length === 1 ? "{{count}} item" : "{{count}} items",
                      })}
                    </span>
                  )}
                </span>
                <CaretDown
                  size={16}
                  weight="bold"
                  aria-hidden
                  className={cn("shrink-0 text-catalogue-text-muted transition-transform", isOpen && "rotate-180")}
                />
              </button>
              {isOpen && (
                <div id={panelId} className="border-t border-catalogue-border bg-catalogue-bg-subtle px-4 py-2">
                  {!list ? (
                    <div className="space-y-2 py-2" aria-hidden>
                      {[0, 1, 2].map((k) => (
                        <div key={k} className="h-4 animate-pulse rounded-catalogue-md bg-catalogue-bg-muted" />
                      ))}
                    </div>
                  ) : list.length === 0 ? (
                    <p className="py-2 text-sm text-catalogue-text-muted">
                      {t("courseDetails.ebook.tocEmpty", "Coming soon")}
                    </p>
                  ) : (
                    <ul className="py-1">
                      {list.map((it) => {
                        const Icon = KIND_ICON[it.kind];
                        if (freePreview?.lessons.some((l) => l.slide_id === it.id)) {
                          return (
                            <li key={it.id}>
                              <button
                                type="button"
                                onClick={() => freePreview.onOpen(it.id)}
                                className="flex w-full items-center gap-3 rounded-catalogue-md py-1.5 text-start text-sm font-medium text-catalogue-text-primary hover:text-primary-500 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
                              >
                                <Icon size={16} weight="duotone" className="shrink-0 text-primary-500" aria-hidden />
                                <span className="min-w-0 flex-1 truncate">{it.title}</span>
                                <FreeTag />
                              </button>
                            </li>
                          );
                        }
                        return (
                          <li key={it.id} className="flex items-center gap-3 py-1.5 text-sm text-catalogue-text-secondary">
                            <Icon size={16} weight="duotone" className="shrink-0 text-primary-500" aria-hidden />
                            <span className="min-w-0 flex-1 truncate">{it.title}</span>
                            <Lock size={14} className="shrink-0 text-catalogue-text-muted" aria-hidden />
                          </li>
                        );
                      })}
                    </ul>
                  )}
                </div>
              )}
            </li>
          );
        })}
      </ol>
    </div>
  );
};
