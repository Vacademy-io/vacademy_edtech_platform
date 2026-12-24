import { useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import {
    DashbaordResponse,
    DashboardSlide,
} from "../-types/dashboard-data-types";
import {
    getTerminology,
    getTerminologyPlural,
} from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { Play, Target, BookOpen, CaretRight, Sparkle } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { readableSlideDescription } from "../-lib/slide-description";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { useCleanerPlayTheme } from "@/hooks/use-cleaner-play-theme";
import iconContinue from "@/assets/cleaner-play/icon-continue.webp";
import emptyLearningIllustration from "@/assets/cleaner-play/empty-learning.webp";
import { useFunTheme } from "@/hooks/use-fun-theme";
import { FunContinueFold } from "./fun/FunContinueFold";
import { VIVID_BUTTON, VIVID_CARD, VIVID_INSET } from "@/components/design-system/play/tones";

// Skeleton mirroring the card layout to avoid layout shift while loading
const ContinueLearningCardSkeleton = () => (
    <Card
        className={cn(
            "h-full",
            "cp-card",
            "[.ui-play_&]:rounded-play-card [.ui-play_&]:border-play-line [.ui-play_&]:bg-white [.ui-play_&]:shadow-play-card"
        )}
    >
        <CardHeader className="pb-3 px-4 sm:px-6 flex flex-row items-center justify-between space-y-0">
            <div className="flex items-center gap-3">
                <Skeleton className="h-9 w-9 rounded-md" />
                <div className="space-y-1.5">
                    <Skeleton className="h-5 w-36" />
                    <Skeleton className="h-3 w-24" />
                </div>
            </div>
            <Skeleton className="h-5 w-16 rounded-full" />
        </CardHeader>
        <CardContent className="pt-0 px-4 sm:px-6 space-y-2">
            <Skeleton className="h-12 w-full rounded-lg" />
            <Skeleton className="h-12 w-full rounded-lg" />
            <Skeleton className="h-9 w-full rounded-md" />
        </CardContent>
    </Card>
);

// Enhanced Continue Learning Card
export const ContinueLearningCard = ({
    data,
    onResumeClick,
    isLoading = false,
    hasAnyProgress = false,
    heroOffersResume = false,
    heroSlideId = null,
}: {
    data: DashbaordResponse | null;
    onResumeClick: (slide: DashboardSlide) => void;
    isLoading?: boolean;
    /** Whether the learner has made any progress at all — splits the empty
     *  state into first-run ("start your first lesson") vs genuinely done. */
    hasAnyProgress?: boolean;
    /** The hero already offers a lesson, so its button is the page's one primary
     *  action. Only this card's colours answer to that: the answer can land while
     *  a finger is on its way to a course below, so nothing here changes size. */
    heroOffersResume?: boolean;
    /** Fun only: the lesson the hero offers, so the fold counts the others. */
    heroSlideId?: string | null;
}) => {
    const { t } = useTranslation("dashboard");
    const navigate = useNavigate();
    const isPlay = usePlayTheme();
    const isCleanerPlay = useCleanerPlayTheme();
    // Institutes rename Slide (e.g. "Lesson"/"Topic") — keep the empty-state
    // copy in the same vocabulary as the "N slides in progress" counter.
    const slideTerm = getTerminology(ContentTerms.Slides, SystemTerms.Slides).toLocaleLowerCase();
    const coursesPluralTerm = getTerminologyPlural(ContentTerms.Course, SystemTerms.Course);
    const slidesPluralTerm = getTerminologyPlural(ContentTerms.Slides, SystemTerms.Slides);
    const isFun = useFunTheme();

    // Fun: the hero offers the first lesson; this folds the rest into one row.
    if (isFun) {
        return <FunContinueFold data={data} isLoading={isLoading} heroSlideId={heroSlideId} onResumeClick={onResumeClick} />;
    }

    if (isLoading) {
        return <ContinueLearningCardSkeleton />;
    }

    if (!data?.slides || data.slides.length === 0) {
        const isFirstRun = !hasAnyProgress;

        if (isCleanerPlay) {
            return (
                <div className="cp-card flex h-full flex-col items-center justify-center gap-4 p-6 text-center">
                    <img
                        src={emptyLearningIllustration}
                        alt=""
                        aria-hidden="true"
                        className="h-32 w-auto sm:h-36"
                    />
                    <div className="space-y-1">
                        <h3 className="cp-heading text-h3">
                            {isFirstRun ? t("continueLearning.startLearningTitle") : t("continueLearning.allCaughtUpTitle")}
                        </h3>
                        <p className="cp-muted mx-auto max-w-xs text-body">
                            {isFirstRun
                                ? t("continueLearning.browsePrompt", {
                                      courses: coursesPluralTerm,
                                      slide: slideTerm,
                                  })
                                : t("continueLearning.allCompletePrompt", {
                                      slides: slidesPluralTerm,
                                  })}
                        </p>
                    </div>
                    <button
                        type="button"
                        onClick={() => navigate({ to: "/study-library/courses" })}
                        className="inline-flex items-center gap-2 rounded-full bg-primary px-6 py-3 text-body font-semibold text-primary-foreground shadow-sm transition-transform active:translate-y-0.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40 focus-visible:ring-offset-2"
                    >
                        {isFirstRun ? (
                            <Play weight="fill" size={16} />
                        ) : (
                            <BookOpen weight="fill" size={16} />
                        )}
                        {isFirstRun ? t("continueLearning.startFirstSlideButton", { slide: slideTerm }) : t("continueLearning.exploreContentButton")}
                    </button>
                </div>
            );
        }

        if (isPlay) {
            return (
                // The arrangement follows the room the page has (the pw-*
                // bands, see usePlayContentBand): stacked and centred in a
                // phone's width, the picture beside the words with the button
                // under them from 600px, and one row once there is room for it.
                // Play proper: green when everything is done, blue as an
                // invitation to start.
                <div
                    data-tone={isFirstRun ? "sky" : "mint"}
                    className={cn(
                        "flex h-full flex-col items-center gap-4 rounded-play-card border border-play-line bg-white p-5 text-center shadow-play-card pw-md:flex-row pw-md:gap-5 pw-md:text-start",
                        VIVID_CARD
                    )}
                >
                    <span className="flex size-24 shrink-0 items-end justify-center overflow-hidden rounded-full bg-play-brand-soft vivid:bg-white pw-md:size-28">
                        <img
                            src={emptyLearningIllustration}
                            alt=""
                            aria-hidden="true"
                            className="h-24 w-auto pw-md:h-28"
                        />
                    </span>
                    <div className="flex min-w-0 flex-col items-center gap-4 pw-md:flex-1 pw-md:items-start pw-md:gap-3 pw-xl:flex-row pw-xl:items-center pw-xl:gap-5">
                        <div className="min-w-0 space-y-1 pw-xl:flex-1">
                            <h3 className="text-h3 font-black text-play-ink vivid:text-play-tone-ink">
                                {isFirstRun ? t("continueLearning.startLearningTitle") : t("continueLearning.allCaughtUpTitle")}
                            </h3>
                            <p className="text-body font-medium text-play-ink/70">
                                {isFirstRun
                                    ? t("continueLearning.browsePrompt", {
                                          courses: coursesPluralTerm,
                                          slide: slideTerm,
                                      })
                                    : t("continueLearning.allCompletePrompt", {
                                          slides: slidesPluralTerm,
                                      })}
                            </p>
                        </div>
                        {/* The hero already carries the one filled button, so this
                            one is the quieter white button with a lip. */}
                        <button
                            type="button"
                            onClick={() => navigate({ to: "/study-library/courses" })}
                            className={cn(
                                "inline-flex h-11 shrink-0 items-center gap-2 rounded-play-btn border border-play-line bg-white px-5 text-body font-black uppercase tracking-wide text-play-brand-ink shadow-play-lip transition-transform active:translate-y-0.5 active:shadow-none focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-play-ink/30",
                                VIVID_BUTTON
                            )}
                        >
                            {isFirstRun ? (
                                <Play weight="fill" size={16} />
                            ) : (
                                <BookOpen weight="fill" size={16} />
                            )}
                            {isFirstRun ? t("continueLearning.startFirstSlideButton", { slide: slideTerm }) : t("continueLearning.exploreContentButton")}
                        </button>
                    </div>
                </div>
            );
        }

        return (
            <Card className="continue-learning-card-empty h-full border-dashed bg-muted/40 shadow-none hover:shadow-none transition-none corp:border-solid dflt:border-solid corp:bg-card dflt:bg-card">
                <CardContent className="p-card-lg text-center flex flex-col items-center justify-center h-full space-y-4 relative overflow-hidden corp:flex-row dflt:flex-row corp:flex-wrap dflt:flex-wrap corp:justify-start dflt:justify-start corp:gap-4 dflt:gap-4 corp:space-y-0 dflt:space-y-0 corp:p-5 dflt:p-5 corp:text-start dflt:text-start">
                    <div className="p-3 bg-primary/10 rounded-full text-primary ring-1 ring-primary/20 corp:rounded-lg dflt:rounded-lg corp:bg-muted dflt:bg-muted corp:p-2.5 dflt:p-2.5 corp:text-muted-foreground dflt:text-muted-foreground corp:ring-0 dflt:ring-0">
                        {isFirstRun ? (
                            <BookOpen weight="duotone" size={24} />
                        ) : (
                            <Target weight="duotone" size={24} />
                        )}
                    </div>
                    <div className="space-y-1 corp:min-w-0 dflt:min-w-0 corp:flex-1 dflt:flex-1 corp:basis-56 dflt:basis-56">
                        <h3 className="text-lg font-semibold tracking-tight corp:text-base">
                            {isFirstRun ? t("continueLearning.startLearningTitle") : t("continueLearning.allCaughtUpTitle")}
                        </h3>
                        <p className="text-sm text-muted-foreground max-w-xs mx-auto corp:mx-0 dflt:mx-0 corp:max-w-none dflt:max-w-none">
                            {isFirstRun
                                ? t("continueLearning.browsePrompt", {
                                      courses: coursesPluralTerm,
                                      slide: slideTerm,
                                  })
                                : t("continueLearning.allCompletePrompt", {
                                      slides: slidesPluralTerm,
                                  })}
                        </p>
                    </div>
                    <Button
                        onClick={() => navigate({ to: "/study-library/courses" })}
                        variant="outline"
                        className="gap-2"
                    >
                        {isFirstRun ? (
                            <Play weight="fill" size={16} />
                        ) : (
                            <BookOpen weight="fill" size={16} />
                        )}
                        {isFirstRun ? t("continueLearning.startFirstSlideButton", { slide: slideTerm }) : t("continueLearning.exploreContentButton")}
                    </Button>
                </CardContent>
            </Card>
        );
    }

    if (isCleanerPlay) {
        return (
            <div className="cp-card flex h-full flex-col gap-4 p-4 sm:p-5">
                <div className="flex items-center justify-between">
                    <div className="flex items-center gap-3">
                        <img
                            src={iconContinue}
                            alt=""
                            aria-hidden="true"
                            className="h-11 w-11 object-contain"
                        />
                        <div>
                            <p className="cp-heading text-body">{t("continueLearning.title")}</p>
                            <p className="cp-muted text-caption">
                                {t("continueLearning.slidesInProgress", {
                                    count: data.slides.length,
                                    slide: (data.slides.length === 1
                                        ? getTerminology(ContentTerms.Slides, SystemTerms.Slides)
                                        : getTerminologyPlural(
                                              ContentTerms.Slides,
                                              SystemTerms.Slides
                                          )
                                    ).toLocaleLowerCase(),
                                })}
                            </p>
                        </div>
                    </div>
                    <span className="inline-flex items-center gap-1 rounded-full bg-cp-terracotta-tint px-2.5 py-1 text-caption font-semibold text-cp-terracotta">
                        <Sparkle size={10} weight="fill" /> {t("membership.statusActive")}
                    </span>
                </div>

                <div className="flex-1 space-y-2">
                    {data.slides.slice(0, 3).map((slide, index) => (
                        <button
                            type="button"
                            key={slide.slide_id}
                            onClick={() => onResumeClick(slide)}
                            className="flex w-full cursor-pointer items-center gap-3 rounded-xl border border-cp-border p-2.5 text-start transition-colors hover:bg-cp-bg-deep focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                        >
                            <span
                                className={cn(
                                    "flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-xs font-semibold",
                                    index === 0
                                        ? "bg-primary text-primary-foreground"
                                        : "bg-cp-bg-deep text-cp-muted"
                                )}
                            >
                                {index + 1}
                            </span>
                            <div className="min-w-0 flex-1">
                                <h4 className="cp-heading truncate text-caption font-semibold">
                                    {slide.slide_title}
                                </h4>
                                <p className="cp-muted truncate text-3xs">
                                    {readableSlideDescription(slide.slide_description, slide.source_type) || t("continueLearning.continueFromWhereLeftOff")}
                                </p>
                            </div>
                            <CaretRight size={14} weight="bold" className="cp-muted shrink-0" />
                        </button>
                    ))}
                </div>

                <button
                    type="button"
                    onClick={() => data.slides[0] && onResumeClick(data.slides[0])}
                    className={cn(
                        "flex w-full items-center justify-center gap-2 rounded-full py-3 text-body font-semibold transition-transform active:translate-y-0.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40 focus-visible:ring-offset-2",
                        heroOffersResume
                            ? "text-foreground ring-1 ring-inset ring-border"
                            : "bg-primary text-primary-foreground shadow-sm"
                    )}
                >
                    <Play weight="fill" size={16} />
                    {t("continueLearning.resumeLearningButton")}
                </button>
            </div>
        );
    }

    if (isPlay) {
        return (
            // Play proper: lessons are blue, like the courses they belong to.
            <div
                data-tone="sky"
                className={cn(
                    "flex h-full flex-col gap-4 rounded-play-card border border-play-line bg-white p-4 shadow-play-card sm:p-5",
                    VIVID_CARD
                )}
            >
                <div className="flex items-center justify-between">
                    <div className="flex items-center gap-3">
                        <span className="flex size-11 shrink-0 items-center justify-center rounded-play-card-sm bg-play-info-soft vivid:bg-white vivid:shadow-play-lip-tone-sm">
                            <img
                                src={iconContinue}
                                alt=""
                                aria-hidden="true"
                                className="size-8 object-contain"
                            />
                        </span>
                        <div>
                            <p className="text-body font-black uppercase tracking-wide text-play-ink vivid:text-play-tone-ink">{t("continueLearning.title")}</p>
                            <p className="text-caption font-bold text-play-ink/60 vivid:text-play-tone-ink">
                                {t("continueLearning.slidesInProgress", {
                                    count: data.slides.length,
                                    slide: (data.slides.length === 1
                                        ? getTerminology(ContentTerms.Slides, SystemTerms.Slides)
                                        : getTerminologyPlural(
                                              ContentTerms.Slides,
                                              SystemTerms.Slides
                                          )
                                    ).toLocaleLowerCase(),
                                })}
                            </p>
                        </div>
                    </div>
                    <span className="inline-flex items-center gap-1 rounded-full bg-play-success-soft px-2.5 py-1 text-3xs font-black uppercase tracking-wide text-play-success-soft-ink vivid:bg-white">
                        <Sparkle size={10} weight="fill" /> {t("membership.statusActive")}
                    </span>
                </div>

                <div className="flex-1 space-y-2">
                    {data.slides.slice(0, 3).map((slide, index) => (
                        <button
                            type="button"
                            key={slide.slide_id}
                            onClick={() => onResumeClick(slide)}
                            className={cn(
                                "flex w-full cursor-pointer items-center gap-3 rounded-play-card-sm bg-play-brand-soft p-2.5 text-start transition-colors hover:bg-play-brand-tint focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-play-ink/30",
                                VIVID_INSET
                            )}
                        >
                            <span
                                className={cn(
                                    "flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-xs font-black",
                                    index === 0
                                        ? "bg-play-brand text-play-brand-fg vivid:bg-play-tone vivid:text-play-tone-fg"
                                        : "bg-white text-play-ink/60 vivid:bg-play-tone-soft vivid:text-play-tone-ink"
                                )}
                            >
                                {index + 1}
                            </span>
                            <div className="min-w-0 flex-1">
                                <h4 className="truncate text-caption font-bold text-play-ink">
                                    {slide.slide_title}
                                </h4>
                                <p className="truncate text-3xs text-play-ink/60">
                                    {readableSlideDescription(slide.slide_description, slide.source_type) || t("continueLearning.continueFromWhereLeftOff")}
                                </p>
                            </div>
                            <CaretRight size={14} weight="bold" className="shrink-0 text-play-ink/50 rtl:-scale-x-100" />
                        </button>
                    ))}
                </div>

                <button
                    type="button"
                    onClick={() => data.slides[0] && onResumeClick(data.slides[0])}
                    className={cn(
                        "flex w-full items-center justify-center gap-2 rounded-play-btn py-3 text-body font-black uppercase tracking-wide transition-transform active:translate-y-0.5 active:shadow-none focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-play-ink/30",
                        heroOffersResume
                            ? "border border-play-line bg-white text-play-brand-ink shadow-play-lip-sm vivid:border-play-tone-line vivid:text-play-tone-ink vivid:shadow-play-lip-tone-sm vivid:active:shadow-none"
                            : cn("bg-play-brand text-play-brand-fg shadow-play-3d-brand", VIVID_BUTTON)
                    )}
                >
                    <Play weight="fill" size={16} />
                    {t("continueLearning.resumeLearningButton")}
                </button>
            </div>
        );
    }

    return (
        <Card className={cn(
            "continue-learning-card h-full flex flex-col shadow-sm hover:shadow-md transition-all duration-300 group relative overflow-hidden corp:hover:shadow-xs dflt:hover:shadow-xs",
            // Vibrant: tenant-primary wash + top rail (no fixed hues)
            "[.ui-vibrant_&]:bg-primary-50 [.ui-vibrant_&]:border-primary-100",
            "[.ui-vibrant_&]:border-t-4 [.ui-vibrant_&]:border-t-primary-300",
            // Default look: the card to pick up from is the one the eye should
            // land on, so it alone carries a soft wash of the institute's colour.
            "dflt:border-primary-100 dflt:bg-gradient-to-br dflt:from-primary-50 dflt:to-card dflt:to-60%"
        )}>
            <div>
            <CardHeader className="pb-3 px-4 sm:px-6 flex flex-row items-center justify-between space-y-0 corp:min-h-16 dflt:min-h-16 corp:px-5 dflt:px-5 corp:py-4 dflt:py-4 corp:pe-40 dflt:pe-40 corp:sm:px-5 dflt:sm:px-5 corp:sm:pe-44 dflt:sm:pe-44">
                <div className="flex items-center space-x-3 max-sm:dflt:space-x-0">
                    <div className={cn(
                        "p-2 bg-primary/10 rounded-md text-primary",
                        "[.ui-vibrant_&]:bg-primary-100 [.ui-vibrant_&]:text-primary-500",
                        "corp:hidden",
                        // Default look, phone: the title needs the room the button takes.
                        "max-sm:dflt:hidden"
                    )}>
                        <Play weight="duotone" size={20} />
                    </div>
                    <div>
                        <CardTitle className="text-lg font-bold corp:text-base max-sm:dflt:text-base">
                            {t("continueLearning.title")}
                        </CardTitle>
                        <p className="text-xs text-muted-foreground mt-0.5">
                            {t("continueLearning.slidesInProgress", {
                                count: data.slides.length,
                                slide: (data.slides.length === 1
                                    ? getTerminology(ContentTerms.Slides, SystemTerms.Slides)
                                    : getTerminologyPlural(
                                          ContentTerms.Slides,
                                          SystemTerms.Slides
                                      )
                                ).toLocaleLowerCase(),
                            })}
                        </p>
                    </div>
                </div>
                <Badge variant="secondary" className={cn(
                    "bg-primary/10 text-primary border-primary/20 gap-1",
                    "[.ui-vibrant_&]:bg-white/50 [.ui-vibrant_&]:border-primary/30",
                    // Corporate and the default look: the button takes this corner (see below).
                    "corp:hidden dflt:hidden"
                )}>
                    <Sparkle size={10} weight="fill" /> {t("membership.statusActive")}
                </Badge>
            </CardHeader>

            <CardContent className="pt-0 px-4 sm:px-6 flex-1 flex flex-col gap-4 corp:px-2 dflt:px-2 corp:pb-2 dflt:pb-2 corp:sm:px-2 dflt:sm:px-2">
                <div className="space-y-2 flex-1 corp:space-y-0 dflt:space-y-0 corp:border-t dflt:border-t corp:border-border dflt:border-border corp:pt-2 dflt:pt-2">
                    {data.slides.slice(0, 3).map((slide, index) => (
                        <button
                            type="button"
                            key={slide.slide_id}
                            onClick={() => onResumeClick(slide)}
                            className={cn(
                                "group/item flex w-full items-center gap-3 p-2.5 rounded-lg text-start hover:bg-muted/80 transition-colors cursor-pointer border border-transparent hover:border-border corp:px-3 dflt:px-3 corp:py-2.5 dflt:py-2.5 corp:hover:border-transparent dflt:hover:border-transparent corp:hover:bg-muted/70 dflt:hover:bg-muted/70",
                                "focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                                "[.ui-vibrant_&]:hover:bg-white/60 [.ui-vibrant_&]:hover:border-primary/20"
                            )}
                        >
                            <div className="flex-shrink-0">
                                <span className={cn(
                                    "flex items-center justify-center w-6 h-6 rounded-md text-xs font-medium corp:tabular-nums dflt:tabular-nums",
                                    index === 0
                                        ? "bg-primary text-primary-foreground shadow-sm [.ui-vibrant_&]:bg-gradient-to-br [.ui-vibrant_&]:from-primary [.ui-vibrant_&]:to-primary/80 corp:bg-primary/10 dflt:bg-primary/10 corp:text-primary dflt:text-primary corp:shadow-none dflt:shadow-none"
                                        : "bg-muted text-muted-foreground"
                                )}>
                                    {index + 1}
                                </span>
                            </div>
                            <div className="flex-1 min-w-0">
                                <h4 className="font-medium text-sm truncate group-hover/item:text-primary transition-colors">
                                    {slide.slide_title}
                                </h4>
                                <p className="text-xs text-muted-foreground truncate">
                                    {readableSlideDescription(slide.slide_description, slide.source_type) || t("continueLearning.continueFromWhereLeftOff")}
                                </p>
                            </div>
                            <CaretRight size={14} weight="bold" className="text-muted-foreground group-hover/item:text-primary transition-colors" />
                        </button>
                    ))}
                </div>

                <Button
                    variant={heroOffersResume ? "outline" : "default"}
                    onClick={() => data.slides[0] && onResumeClick(data.slides[0])}
                    className={cn(
                        "w-full gap-2 font-semibold",
                        // Corporate: a compact button in the card's top corner,
                        // so the list is the body of the card.
                        "corp:absolute dflt:absolute corp:end-5 dflt:end-5 corp:top-4 dflt:top-4 corp:h-8 dflt:h-8 corp:w-auto dflt:w-auto corp:px-3 dflt:px-3 corp:text-caption",
                        !heroOffersResume &&
                            "[.ui-vibrant_&]:bg-gradient-to-r [.ui-vibrant_&]:from-primary [.ui-vibrant_&]:to-primary/90 [.ui-vibrant_&]:shadow-lg [.ui-vibrant_&]:shadow-primary/20"
                    )}
                >
                    <Play weight="fill" size={16} />
                    {t("continueLearning.resumeLearningButton")}
                </Button>
            </CardContent>
            </div>
        </Card>
    );
};
