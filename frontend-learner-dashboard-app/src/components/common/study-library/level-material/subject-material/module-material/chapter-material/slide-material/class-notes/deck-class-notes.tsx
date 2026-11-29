import { useTranslation } from "react-i18next";
import { PencilSimpleLine, PencilSimpleSlash } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { cn } from "@/lib/utils";
import {
  coveredInfo,
  coveredProgressPercent,
  formatTaughtDay,
  parseTaughtAt,
} from "./class-notes-progress";
import type { ClassNotes } from "./use-class-notes";

/**
 * The deck player's class-notes pieces, kept here so the player itself only
 * mounts them. Every piece renders nothing when `notes` is null, which is the
 * case for any deck whose class notes are not shared with this learner.
 */

interface CoveredChipProps {
  notes: ClassNotes | null;
  /** Slides in the open deck. */
  slideCount: number;
  /** Follows the player's controls, so the line never sits on the slide for good. */
  visible: boolean;
}

/** "Covered in class up to slide 20 of 30 · 28 Nov" */
export function ClassNotesCoveredChip({ notes, slideCount, visible }: CoveredChipProps) {
  const { t, i18n } = useTranslation("libraryCommonA");
  if (!notes) return null;
  const covered = coveredInfo(notes.maxSlideReached, notes.totalSlides, slideCount);
  if (!covered) return null;
  const taughtAt = parseTaughtAt(notes.lastTaughtAt);
  const label = taughtAt
    ? t("deckPlayer.classNotes.coveredWithDate", {
        slide: covered.slideNo,
        total: covered.total,
        date: formatTaughtDay(taughtAt, i18n.language),
      })
    : t("deckPlayer.classNotes.covered", { slide: covered.slideNo, total: covered.total });
  return (
    <div
      className={cn(
        "pointer-events-none absolute inset-x-3 top-3 flex transition-opacity duration-300",
        visible ? "opacity-100" : "opacity-0"
      )}
    >
      <p className="max-w-full truncate rounded-full bg-neutral-900/70 px-3 py-1 text-caption text-neutral-50 backdrop-blur-sm">
        {label}
      </p>
    </div>
  );
}

interface ProgressMarkerProps {
  notes: ClassNotes | null;
  /** The player's flat build steps, in order. */
  steps: readonly { slideIndex: number }[];
}

/** A tick on the deck progress bar at the point the class got up to. */
export function ClassNotesProgressMarker({ notes, steps }: ProgressMarkerProps) {
  if (!notes || notes.maxSlideReached === null) return null;
  const percent = coveredProgressPercent(
    steps.map((s) => s.slideIndex),
    notes.maxSlideReached
  );
  if (percent === null) return null;
  return (
    <span
      aria-hidden
      className="absolute -top-1 h-2 w-0.5 rounded-full bg-neutral-50 ring-1 ring-neutral-900/40"
      // Position along the bar is a runtime value; logical inset so it mirrors in RTL.
      style={{ insetInlineStart: `min(${percent}%, calc(100% - 2px))` }}
    />
  );
}

interface ToggleProps {
  notes: ClassNotes | null;
  on: boolean;
  onToggle: () => void;
}

/** Shows or hides the ink. Lives in the player's control pill. */
export function ClassNotesToggle({ notes, on, onToggle }: ToggleProps) {
  const { t } = useTranslation("libraryCommonA");
  if (!notes) return null;
  return (
    <MyButton
      layoutVariant="icon"
      scale="medium"
      buttonType="text"
      className="rounded-full hover:bg-neutral-50/10"
      onClick={onToggle}
      aria-pressed={on}
      aria-label={t("deckPlayer.classNotes.toggle")}
      title={on ? t("deckPlayer.classNotes.hide") : t("deckPlayer.classNotes.show")}
    >
      {on ? (
        <PencilSimpleLine size={18} className="text-neutral-50" />
      ) : (
        <PencilSimpleSlash size={18} className="text-neutral-50/60" />
      )}
    </MyButton>
  );
}
