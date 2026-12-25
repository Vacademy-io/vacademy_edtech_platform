import { useTranslation } from "react-i18next";
import { useNavigate } from "@tanstack/react-router";
import { CaretRight, ChalkboardSimple } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import {
  formatTaughtDay,
  parseTaughtAt,
} from "@/components/common/study-library/level-material/subject-material/module-material/chapter-material/slide-material/class-notes/class-notes-progress";
import { useSharedClassBoards } from "./use-class-boards";

interface ClassBoardsEntryCardProps {
  packageSessionId: string;
  /** Handed back to the course page when the learner leaves the board. */
  courseId?: string;
  selectedTab?: string;
}

/**
 * "Class boards" on the course page: the boards the batch's teacher has shared,
 * newest as the server lists them. Renders NOTHING — no card, no placeholder,
 * no space — unless the batch has at least one shared board (so also nothing
 * while loading, on any failure, and offline). Enrolment is checked by the
 * server; a learner who is not in the batch simply gets no boards.
 */
export function ClassBoardsEntryCard({ packageSessionId, courseId, selectedTab }: ClassBoardsEntryCardProps) {
  const { t, i18n } = useTranslation("classBoard");
  const navigate = useNavigate();
  const boards = useSharedClassBoards(packageSessionId);
  if (!boards.length) return null;

  const open = (boardId: string) =>
    navigate({
      to: "/study-library/class-board",
      search: { boardId, packageSessionId, courseId, selectedTab } as never,
    });

  return (
    <section
      aria-label={t("entry.title")}
      data-dflt-card=""
      className="mb-4 rounded-2xl border border-neutral-200 bg-white p-4"
    >
      <div className="flex items-center gap-3">
        <span className="flex size-10 shrink-0 items-center justify-center rounded-full bg-primary-50 text-primary-500">
          <ChalkboardSimple size={22} />
        </span>
        <div className="min-w-0">
          <h2 className="text-subtitle font-semibold text-neutral-700">{t("entry.title")}</h2>
          <p className="text-caption text-neutral-500">{t("entry.subtitle")}</p>
        </div>
      </div>
      <ul className="mt-3 divide-y divide-neutral-200">
        {boards.map((board) => {
          const updated = parseTaughtAt(board.updated_at);
          const name = (typeof board.name === "string" && board.name.trim()) || t("entry.untitled");
          return (
            <li key={board.id}>
              <MyButton
                buttonType="text"
                onClick={() => open(board.id)}
                aria-label={t("entry.open", { name })}
                className="h-auto min-h-12 w-full min-w-0 justify-between gap-3 rounded-lg px-2 py-2 text-start hover:bg-neutral-100 hover:text-neutral-700"
              >
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-body font-medium text-neutral-700">{name}</span>
                  {updated && (
                    <span className="block text-caption font-normal text-neutral-500">
                      {t("entry.updated", { date: formatTaughtDay(updated, i18n.language) })}
                    </span>
                  )}
                </span>
                <CaretRight size={18} className="shrink-0 text-neutral-400 rtl:rotate-180" />
              </MyButton>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
