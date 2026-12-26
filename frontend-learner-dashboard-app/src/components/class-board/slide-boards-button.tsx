import { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "@tanstack/react-router";
import { CaretRight, ChalkboardSimple } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { Popover, PopoverAnchor, PopoverContent } from "@/components/ui/popover";
import {
  formatTaughtDay,
  parseTaughtAt,
} from "@/components/common/study-library/level-material/subject-material/module-material/chapter-material/slide-material/class-notes/class-notes-progress";
import { useLearnerBatchId } from "@/components/common/study-library/level-material/subject-material/module-material/chapter-material/slide-material/class-notes/use-class-notes";
import { useContentStore } from "@/stores/study-library/chapter-sidebar-store";
import { useSlideClassBoards } from "./use-class-boards";

/**
 * "2 class boards" next to the slide's tools: the boards from the learner's
 * batch that hold the open slide and are shared with them, most recently used
 * first. Renders nothing unless there is at least one (so also nothing while
 * loading, offline, or on any failure). Opening one goes to the board; its
 * Back returns to this slide.
 */
export function SlideBoardsButton() {
  const { t, i18n } = useTranslation("classBoard");
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const anchorRef = useRef<HTMLSpanElement>(null);
  const slideId = useContentStore((state) => state.activeItem?.id);
  const packageSessionId = useLearnerBatchId();
  const boards = useSlideClassBoards(packageSessionId, slideId);
  if (!boards.length || !packageSessionId) return null;

  const openBoard = (boardId: string) => {
    setOpen(false);
    navigate({
      to: "/study-library/class-board",
      search: { boardId, packageSessionId } as never,
    });
  };

  return (
    <Popover open={open} onOpenChange={setOpen}>
      {/* MyButton does not forward refs, so the popover anchors on a wrapper. */}
      <PopoverAnchor asChild>
        <span ref={anchorRef} className="inline-flex">
          <MyButton
            buttonType="secondary"
            scale="small"
            className="h-7 gap-1 px-2 text-caption font-medium"
            onClick={() => setOpen((on) => !on)}
            aria-haspopup="dialog"
            aria-expanded={open}
            title={t("slideBoards.title")}
          >
            <ChalkboardSimple size={14} className="text-primary-500" />
            <span>{t("slideBoards.button", { count: boards.length })}</span>
          </MyButton>
        </span>
      </PopoverAnchor>
      <PopoverContent
        align="end"
        className="w-80 max-w-full p-2"
        // A press on the button itself is handled by its own toggle.
        onPointerDownOutside={(e) => {
          if (anchorRef.current?.contains(e.target as Node)) e.preventDefault();
        }}
      >
        <p className="px-2 pb-1 pt-1 text-caption font-semibold text-neutral-500">
          {t("slideBoards.title")}
        </p>
        <ul className="max-h-80 divide-y divide-neutral-200 overflow-y-auto">
          {boards.map((board) => {
            const used = parseTaughtAt(board.updated_at);
            const name = (typeof board.name === "string" && board.name.trim()) || t("entry.untitled");
            return (
              <li key={board.id}>
                <MyButton
                  buttonType="text"
                  onClick={() => openBoard(board.id)}
                  aria-label={t("entry.open", { name })}
                  className="h-auto min-h-12 w-full min-w-0 justify-between gap-3 rounded-lg px-2 py-2 text-start hover:bg-neutral-100 hover:text-neutral-700"
                >
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-body font-medium text-neutral-700">{name}</span>
                    {used && (
                      <span className="block text-caption font-normal text-neutral-500">
                        {t("slideBoards.lastUsed", { date: formatTaughtDay(used, i18n.language) })}
                      </span>
                    )}
                  </span>
                  <CaretRight size={18} className="shrink-0 text-neutral-400 rtl:rotate-180" />
                </MyButton>
              </li>
            );
          })}
        </ul>
      </PopoverContent>
    </Popover>
  );
}
