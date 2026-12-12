import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { Brain } from "@phosphor-icons/react";
import { getInstituteId } from "@/constants/helper";
import { fetchDueCount, fetchNotebook } from "@/lib/notes/api";
import { hasUsedNotes } from "@/lib/notes/outbox";
import type { LearnerNote } from "@/lib/notes/types";
import { useNotesAllowed } from "@/components/notebook/LessonNotesHost";
import { ChevronIcon } from "./fun-icons";

const LESSON_ROUTE = "/study-library/courses/course-details/subjects/modules/chapters/slides";

/** How many of the latest notes and highlights the card shows. */
export const NOTES_ON_HOME = 3;

/** What a note says on the card: the passage it highlights, else the learner's own words. */
export function noteText(note: Pick<LearnerNote, "quote_text" | "note_text">): string {
  return (note.quote_text || note.note_text || "").trim();
}

/** Where the note was made: "Lesson · Chapter", whichever are known, a name said once. */
export function noteSource(note: Pick<LearnerNote, "slide_title" | "chapter_name">): string {
  const parts = [note.slide_title, note.chapter_name].map((part) => (part ?? "").trim()).filter(Boolean);
  return parts.filter((part, i) => parts.findIndex((p) => p.toLowerCase() === part.toLowerCase()) === i).join(" · ");
}

/** A note can open its lesson only when it carries the whole path to it. */
export function noteOpensLesson(note: LearnerNote): boolean {
  return Boolean(note.subject_id && note.module_id && note.chapter_id && note.package_session_id);
}

/**
 * "My notes" on the Fun home (the NOTEBOOK_REVIEW block): the learner's latest
 * highlights and notes, each opening its lesson at the spot, and how many are
 * due to revise. Shows nothing, and asks the server nothing, on a device where
 * the learner has never made a note, or when notes are off for them.
 */
export function FunNotesCard() {
  const { t } = useTranslation("funHome");
  const navigate = useNavigate();
  const [instituteId, setInstituteId] = useState<string | null>(null);
  const allowed = useNotesAllowed();
  const used = hasUsedNotes() && allowed;

  useEffect(() => {
    if (used) void getInstituteId().then((id) => setInstituteId(id ?? null));
  }, [used]);

  const latest = useQuery({
    queryKey: ["fun-home-notes", instituteId],
    enabled: used && !!instituteId,
    queryFn: () => fetchNotebook({ instituteId: instituteId as string, page: 0, size: NOTES_ON_HOME }),
  });
  const due = useQuery({
    queryKey: ["notebook-due-count", instituteId],
    enabled: used && !!instituteId,
    queryFn: () => fetchDueCount(instituteId as string),
  });

  const notes = (latest.data?.content ?? []).filter((note) => noteText(note)).slice(0, NOTES_ON_HOME);
  const dueCount = due.data ?? 0;
  if (notes.length === 0 && dueCount === 0) return null;

  const open = (note: LearnerNote) =>
    void navigate({
      to: LESSON_ROUTE,
      search: {
        courseId: note.course_id ?? "",
        levelId: note.level_id ?? undefined,
        subjectId: note.subject_id ?? "",
        moduleId: note.module_id ?? "",
        chapterId: note.chapter_id ?? "",
        slideId: note.slide_id,
        sessionId: note.package_session_id ?? "",
        ...(note.page_index !== null && note.page_index !== undefined ? { page: note.page_index + 1 } : {}),
        ...(note.time_ms ? { t: Math.floor(note.time_ms / 1000) } : {}),
      } as never,
    });

  return (
    <section className="fun-notes" aria-labelledby="fun-notes-title">
      <div className="fun-notes__head">
        <h2 id="fun-notes-title" className="fun-section-title">
          {t("notes.title")}
        </h2>
        <Link to="/notebook" className="fun-link">
          {t("notes.open")}
        </Link>
      </div>
      {dueCount > 0 && (
        <Link to="/notebook" className="fun-row fun-row--link fun-notes__due">
          <span className="fun-row__icon fun-notes__due-icon" aria-hidden="true">
            <Brain weight="bold" />
          </span>
          <span className="fun-row__words">
            <span className="fun-row__title">{t("notes.due", { count: dueCount })}</span>
          </span>
          <ChevronIcon className="fun-row__chevron" />
        </Link>
      )}
      {notes.length > 0 && (
        <ul className="fun-notes__list">
          {notes.map((note) => {
            const source = noteSource(note);
            const body = (
              <>
                <span className={note.quote_text ? "fun-notes__quote" : "fun-notes__text"}>
                  <bdi>{noteText(note)}</bdi>
                </span>
                {source && (
                  <span className="fun-notes__source">
                    <bdi>{source}</bdi>
                  </span>
                )}
              </>
            );
            return (
              <li key={note.id}>
                {noteOpensLesson(note) ? (
                  <button type="button" className="fun-notes__item" onClick={() => open(note)}>
                    {body}
                  </button>
                ) : (
                  <div className="fun-notes__item">{body}</div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
