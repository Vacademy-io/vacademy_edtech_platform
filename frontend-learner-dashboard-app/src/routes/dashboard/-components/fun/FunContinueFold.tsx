import { useTranslation } from "react-i18next";
import { Link } from "@tanstack/react-router";
import type { Icon } from "@phosphor-icons/react";
import { BookOpen, FilePdf, FileText, Headphones, ListChecks, PlayCircle, PresentationChart } from "@phosphor-icons/react";
import type { DashbaordResponse, DashboardSlide } from "../../-types/dashboard-data-types";
import { ChevronIcon } from "./fun-icons";
import { foldCount } from "./home-state";
import { useHideSlideTypeLabels } from "@/hooks/use-hide-slide-type-labels";

/**
 * The Continue Learning widget in the Fun skin ("Jump back in"). The hero offers one
 * lesson; up to JUMP_BACK_ROWS of the others are listed under it, each resuming in
 * one tap, and any beyond that fold into a "See all" row. Without a resume handler
 * every other lesson folds into that one row, as before. The
 * hero's lesson is left out of the count only when the list has it (a lesson resumed
 * from this device may not be listed). Nothing to fold: nothing shown (the hero
 * already speaks for the first-run, caught-up and loading states). Saved widget
 * settings are untouched.
 */
export const JUMP_BACK_ROWS = 3;

const TYPE_ICON: Record<string, Icon> = {
  VIDEO: PlayCircle,
  DOCUMENT: FileText,
  PDF: FilePdf,
  QUIZ: ListChecks,
  ASSESSMENT: ListChecks,
  QUESTION: ListChecks,
  ASSIGNMENT: ListChecks,
  AUDIO: Headphones,
  PRESENTATION: PresentationChart,
};

/** The in-progress lessons other than the one the hero offers, in the list's order. */
export function jumpBackLessons(slides: DashboardSlide[], heroSlideId: string | null): DashboardSlide[] {
  return slides.filter((slide) => slide.slide_id !== heroSlideId);
}

export function FunContinueFold({
  data,
  isLoading,
  heroSlideId,
  onResumeClick,
}: {
  data: DashbaordResponse | null;
  isLoading: boolean;
  /** The lesson the hero offers, or null when it offers none. */
  heroSlideId: string | null;
  /** Opens a lesson where the learner left it; without it the lessons only fold. */
  onResumeClick?: (slide: DashboardSlide) => void;
}) {
  const { t } = useTranslation("funHome");
  const hideSlideTypeLabels = useHideSlideTypeLabels();
  if (isLoading || !data?.slides?.length) return null;
  const others = foldCount(
    data.slides.map((slide) => slide.slide_id),
    heroSlideId,
  );
  if (others <= 0) return null;
  const rows = onResumeClick ? jumpBackLessons(data.slides, heroSlideId).slice(0, JUMP_BACK_ROWS) : [];
  const folded = others - rows.length;
  const foldRow =
    folded > 0 ? (
      <Link to="/study-library/courses" className="fun-row fun-row--fold">
        <span className="fun-row__words">
          <span className="fun-row__title">
            {rows.length > 0
              ? t("fold.more", { count: folded })
              : heroSlideId
                ? t("fold.more", { count: others })
                : t("fold.inProgress", { count: others })}
          </span>
        </span>
        <span className="fun-link fun-row__link">{t("fold.seeAll")}</span>
        <ChevronIcon className="fun-row__chevron" />
      </Link>
    ) : null;
  if (rows.length === 0) return foldRow;
  return (
    <section className="fun-jump" aria-labelledby="fun-jump-title">
      <h2 id="fun-jump-title" className="fun-section-title">
        {t("jump.title")}
      </h2>
      <ul className="fun-jump__list">
        {rows.map((slide) => {
          const TypeIcon = TYPE_ICON[slide.source_type] ?? BookOpen;
          const typeKey = `hero.type.${slide.source_type}`;
          const typeName = t(typeKey) !== typeKey ? t(typeKey) : null;
          const type = hideSlideTypeLabels ? null : typeName;
          return (
            <li key={slide.slide_id}>
              <button type="button" className="fun-row fun-row--link fun-jump__row" onClick={() => onResumeClick!(slide)}>
                <span className="fun-row__icon fun-jump__icon" aria-hidden="true">
                  <TypeIcon weight="bold" />
                </span>
                <span className="fun-row__words">
                  <span className="fun-row__title fun-clamp-2">
                    {/* Labels hidden: an untitled lesson still goes by its type. */}
                    <bdi>{slide.slide_title || (hideSlideTypeLabels ? typeName : null)}</bdi>
                  </span>
                  {type && <span className="fun-row__meta fun-jump__meta">{type}</span>}
                </span>
                <ChevronIcon className="fun-row__chevron" />
              </button>
            </li>
          );
        })}
      </ul>
      {foldRow}
    </section>
  );
}
