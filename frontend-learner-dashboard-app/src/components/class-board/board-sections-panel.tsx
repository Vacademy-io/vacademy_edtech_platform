import { useTranslation } from "react-i18next";
import {
  Cards,
  FileDoc,
  FileHtml,
  FilePdf,
  FrameCorners,
  ListChecks,
  PresentationChart,
  Question,
  Sparkle,
  SpeakerHigh,
  Square,
  VideoCamera,
  X,
  YoutubeLogo,
  type Icon,
} from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { cn } from "@/lib/utils";
import type { BoardSection } from "./board-sections";

const KIND_ICON: Record<BoardSection["kind"], Icon> = {
  frame: FrameCorners,
  deck: PresentationChart,
  pdf: FilePdf,
  video: VideoCamera,
  html: FileHtml,
  doc: FileDoc,
  youtube: YoutubeLogo,
  ai_video: Sparkle,
  audio: SpeakerHigh,
  question: Question,
  quiz: ListChecks,
  card: Cards,
  item: Square,
};

/** The label of a section: the teacher's name for it, or a plain numbered one. */
export function useSectionLabel() {
  const { t } = useTranslation("classBoard");
  return (section: BoardSection): string =>
    // An unnamed frame is drawn on the board as "Frame"; the list says the same.
    section.title || t(`sections.kind.${section.kind}`);
}

interface BoardSectionsPanelProps {
  sections: readonly BoardSection[];
  current: number;
  onJump: (index: number) => void;
  onClose: () => void;
  className?: string;
}

/** "On this board": every section in reading order; tap one to glide there. */
export function BoardSectionsPanel({ sections, current, onJump, onClose, className }: BoardSectionsPanelProps) {
  const { t } = useTranslation("classBoard");
  const label = useSectionLabel();
  return (
    <nav
      aria-label={t("sections.title")}
      className={cn("flex h-full w-72 max-w-full flex-col border-e border-neutral-200 bg-white", className)}
    >
      <div className="flex items-center justify-between gap-2 border-b border-neutral-200 py-2 pe-2 ps-4">
        <h2 className="text-subtitle font-semibold text-neutral-700">{t("sections.title")}</h2>
        <MyButton
          layoutVariant="icon"
          scale="large"
          buttonType="text"
          onClick={onClose}
          aria-label={t("sections.close")}
        >
          <X size={20} className="text-neutral-600" />
        </MyButton>
      </div>
      <ol className="min-h-0 flex-1 overflow-y-auto p-2">
        {sections.map((section, index) => {
          const IconCmp = KIND_ICON[section.kind];
          const active = index === current;
          return (
            <li key={section.id}>
              <MyButton
                buttonType="text"
                onClick={() => onJump(index)}
                aria-current={active ? "true" : undefined}
                className={cn(
                  "h-auto min-h-11 w-full min-w-0 justify-start gap-3 rounded-lg px-3 py-2 text-start text-body",
                  active
                    ? "bg-primary-50 font-semibold text-primary-500 hover:bg-primary-50 hover:text-primary-500"
                    : "font-normal text-neutral-600 hover:bg-neutral-100 hover:text-neutral-700"
                )}
              >
                <IconCmp size={20} className="shrink-0" />
                <span className="min-w-0 flex-1 truncate">{label(section)}</span>
              </MyButton>
            </li>
          );
        })}
      </ol>
    </nav>
  );
}
