import { Card, CardContent } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { CaretRight, ArrowRight } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";
import { cn } from "@/lib/utils";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { useCleanerPlayTheme } from "@/hooks/use-cleaner-play-theme";
import { useCorporateTheme } from "@/hooks/use-corporate-theme";
import { useDefaultTheme } from "@/hooks/use-default-theme";
import { VIVID_CARD_FORCED, type PlayTone } from "@/components/design-system/play/tones";

export const StatCardSkeleton = () => (
    <Card className="h-full">
        <CardContent className="p-card sm:p-5 flex flex-col justify-between h-full space-y-4">
            <div className="flex items-center justify-between">
                <Skeleton className="h-10 w-10 rounded-lg" />
                <Skeleton className="h-5 w-5 rounded-full" />
            </div>
            <div className="space-y-2">
                <Skeleton className="h-8 w-16" />
                <Skeleton className="h-4 w-24" />
            </div>
        </CardContent>
    </Card>
);

/**
 * "stack" is the tile used when stat cards sit side by side in a row of two or
 * three. "row" is for the case where the institute's display settings left only
 * ONE stat visible: a lone tile stretched across the full column reads as a
 * mostly-empty box, so it lays out horizontally (icon | text | chevron) and
 * becomes a banner instead.
 */
export type StatCardLayout = "stack" | "row";

export const StatCard = ({
    title,
    count,
    icon: Icon,
    onClick,
    isLoading = false,
    className,
    iconClassName,
    cleanerIllustrationSrc,
    emptyActionLabel,
    layout = "stack",
    tone,
}: {
    title: string;
    count: number | undefined;
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    icon: any;
    onClick: () => void;
    isLoading?: boolean;
    className?: string;
    iconClassName?: string;
    /** Play + Cleaner Play — a shared raster (webp) icon illustration, since
     *  both skins' art is generated imagery, not an SVG component. */
    cleanerIllustrationSrc?: string;
    /** Shown instead of the title when the count is genuinely 0, turning the
     *  card into an invitation (e.g. "Browse Courses") rather than a dead zero. */
    emptyActionLabel?: string;
    /** See {@link StatCardLayout}. Defaults to the side-by-side tile. */
    layout?: StatCardLayout;
    /** Play proper only: the hue this tile is tinted in (see play/tones.ts). */
    tone?: PlayTone;
}) => {
    const { t } = useTranslation("dashboard");
    const isPlay = usePlayTheme();
    const isCleanerPlay = useCleanerPlayTheme();
    // Corporate: an empty figure keeps its label ("Live sessions") and offers
    // its action on the figure line, so three tiles read the same way.
    const isCorporate = useCorporateTheme();
    const isDefaultLook = useDefaultTheme();
    // Label above the figure, as a tile of figures reads: Corporate and the default look.
    const figureTile = isCorporate || isDefaultLook;
    const isRow = layout === "row";

    // Skeleton while loading — covers the count-not-yet-known (undefined/null) case
    if (isLoading) return <StatCardSkeleton />;

    const isEmpty = (count ?? 0) === 0;
    const showAction = isEmpty && !!emptyActionLabel;
    const subtitleText = showAction ? emptyActionLabel : title;
    const cardAriaLabel = showAction
        ? t("statCard.ariaAction", { title, action: emptyActionLabel })
        : t("statCard.ariaView", { title, count: count ?? 0 });

    if (isCleanerPlay) {
        return (
            <button
                type="button"
                onClick={onClick}
                aria-label={cardAriaLabel}
                className={cn(
                    "cp-card group flex h-full w-full gap-3 p-4 text-start transition-transform duration-base ease-out-soft hover:-translate-y-0.5",
                    isRow
                        ? "flex-row items-center sm:gap-4"
                        : "flex-col items-start"
                )}
            >
                <div
                    className={cn(
                        "flex items-center",
                        isRow ? "shrink-0" : "w-full justify-between"
                    )}
                >
                    {cleanerIllustrationSrc ? (
                        <img
                            src={cleanerIllustrationSrc}
                            alt=""
                            aria-hidden="true"
                            className="h-11 w-11 object-contain"
                        />
                    ) : (
                        <span className="flex h-11 w-11 items-center justify-center rounded-xl bg-cp-sage-tint text-cp-sage">
                            <Icon size={20} weight="duotone" />
                        </span>
                    )}
                    {!isRow && (
                        <CaretRight
                            size={16}
                            className="cp-muted transition-transform duration-300 group-hover:translate-x-0.5"
                        />
                    )}
                </div>
                <div
                    className={cn(
                        "flex flex-col",
                        isRow ? "min-w-0 flex-1 gap-1" : "gap-3"
                    )}
                >
                    {showAction ? (
                        <span className="cp-heading inline-flex flex-wrap items-center gap-1 text-h3 sm:text-h2">
                            {t("statCard.getStarted")}
                            <ArrowRight size={16} weight="bold" />
                        </span>
                    ) : (
                        <span className="cp-heading block text-h3 tabular-nums sm:text-h2">
                            {(count ?? 0).toLocaleString()}
                        </span>
                    )}
                    <span className="cp-muted block text-caption font-medium">
                        {subtitleText}
                    </span>
                </div>
                {isRow && (
                    <CaretRight
                        size={16}
                        className="cp-muted shrink-0 transition-transform duration-300 group-hover:translate-x-0.5"
                    />
                )}
            </button>
        );
    }

    return (
        <Card
            onClick={onClick}
            // data-lift: in the default look a card that is a link rises a
            // little under the pointer (styles/default-theme.css).
            data-lift=""
            className={cn(
                "group relative overflow-hidden cursor-pointer transition-all duration-base ease-out-soft hover:shadow-md hover:border-primary/20 h-full",
                // Corporate: a figure tile. The label reads first, the figure
                // under it, the icon small and neutral in the corner.
                "corp:hover:border-primary/30 dflt:hover:border-primary/30 corp:hover:shadow-sm",
                // Vibrant: card stays white unless the caller passes the
                // primary-50 wash + top-rail via className (tenant grammar)
                // Play Mode Styles — the Dashboard's quiet card-sm chrome
                // (12px radius, hairline border, near-flat shadow). These
                // !important utilities are the single source of truth for
                // stat-card border/radius/shadow; play-theme.css's
                // .stat-card-* rules only contribute the pastel background.
                "[.ui-play_&]:!rounded-play-card [.ui-play_&]:!border [.ui-play_&]:!border-play-line [.ui-play_&]:!bg-white [.ui-play_&]:!shadow-play-lip",
                "[.ui-play_&]:hover:-translate-y-0.5 [.ui-play_&]:active:translate-y-0.5 [.ui-play_&]:active:!shadow-none motion-reduce:[.ui-play_&]:transform-none",
                // Play proper: the whole tile is tinted in its own hue.
                VIVID_CARD_FORCED,
                className
            )}
            data-tone={tone}
            tabIndex={0}
            role="button"
            aria-label={cardAriaLabel}
            onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") {
                    e.preventDefault();
                    onClick();
                }
            }}
        >
            {/* Play mode: a white tile you can press. The icon sits on its own
                tinted square, the figure and its label under it (beside it when
                a lone tile runs the full width). The figure line has one fixed
                height, so a number tile and a "get started" tile keep their
                labels on the same line. */}
            {isPlay ? (
                <div
                    className={cn(
                        "flex h-full p-3 sm:p-4",
                        isRow
                            ? "flex-row items-center gap-3 sm:gap-4"
                            : // A tile left alone on a phone row lies flat: icon,
                              // text, chevron (its icon row dissolves into the tile).
                              "flex-col gap-3 max-sm:[.play-stat-span_&]:flex-row max-sm:[.play-stat-span_&]:items-center"
                    )}
                >
                    <div
                        className={cn(
                            "flex items-center",
                            isRow ? "shrink-0" : "justify-between max-sm:[.play-stat-span_&]:contents"
                        )}
                    >
                        <span className="play-stat-tile flex size-11 shrink-0 items-center justify-center rounded-play-card-sm vivid:!bg-white vivid:shadow-play-lip-tone-sm">
                            {cleanerIllustrationSrc ? (
                                <img
                                    src={cleanerIllustrationSrc}
                                    alt=""
                                    aria-hidden="true"
                                    className="size-8 object-contain"
                                />
                            ) : (
                                <Icon size={22} weight="fill" className={iconClassName} />
                            )}
                        </span>
                        {!isRow && (
                            <CaretRight
                                size={16}
                                weight="bold"
                                className="text-play-ink/30 transition-all duration-300 group-hover:translate-x-0.5 group-hover:text-play-ink/70 rtl:-scale-x-100 vivid:text-play-tone-ink vivid:group-hover:text-play-tone-ink max-sm:[.play-stat-span_&]:order-last max-sm:[.play-stat-span_&]:shrink-0"
                            />
                        )}
                    </div>
                    <div
                        className={cn(
                            isRow
                                ? "min-w-0 flex-1"
                                : "max-sm:[.play-stat-span_&]:min-w-0 max-sm:[.play-stat-span_&]:flex-1"
                        )}
                    >
                        <div className="flex h-8 items-end">
                            {showAction ? (
                                <span className="inline-flex items-center gap-1 text-subtitle font-black leading-tight text-play-brand-ink vivid:text-play-tone-ink">
                                    {t("statCard.getStarted")}
                                    <ArrowRight
                                        size={14}
                                        weight="bold"
                                        className="shrink-0 transition-transform duration-300 group-hover:translate-x-0.5 rtl:-scale-x-100"
                                    />
                                </span>
                            ) : (
                                <span className="text-display-sm font-black leading-none tracking-tight text-play-ink tabular-nums">
                                    {(count ?? 0).toLocaleString()}
                                </span>
                            )}
                        </div>
                        <div className="mt-1 text-caption font-bold uppercase tracking-wide text-play-ink/60 vivid:text-play-tone-ink">
                            {subtitleText}
                        </div>
                    </div>
                    {isRow && (
                        <CaretRight
                            size={16}
                            weight="bold"
                            className="shrink-0 text-play-ink/30 transition-all duration-300 group-hover:translate-x-0.5 group-hover:text-play-ink/70 rtl:-scale-x-100 vivid:text-play-tone-ink vivid:group-hover:text-play-tone-ink"
                        />
                    )}
                </div>
            ) : (
                /* Default / Vibrant layout */
                <>
                    <CardContent className={cn(
                        "p-3 sm:p-4 flex h-full relative z-10",
                        isRow
                            ? "flex-row items-center gap-3 sm:gap-4"
                            : "flex-col justify-between corp:flex-row-reverse dflt:flex-row-reverse corp:items-start dflt:items-start corp:gap-3 dflt:gap-3 corp:p-4 dflt:p-4 corp:sm:px-5 dflt:sm:px-5"
                    )}>
                        <div className={cn(
                            "flex items-center",
                            isRow ? "shrink-0" : "justify-between mb-3 corp:mb-0 dflt:mb-0"
                        )}>
                            <div className={cn(
                                "p-2 bg-primary/10 rounded-md text-primary ring-1 ring-primary/20 transition-colors group-hover:bg-primary/20",
                                "[.ui-vibrant_&]:ring-0",
                                "corp:rounded-lg corp:bg-muted corp:text-muted-foreground corp:ring-0 corp:group-hover:bg-primary/10 corp:group-hover:text-primary",
                                // Default look: the tile keeps the institute's colour, without the ring.
                                "dflt:rounded-lg dflt:bg-primary-50 dflt:text-primary-500 dflt:ring-0 dflt:group-hover:bg-primary-100",
                                iconClassName
                            )}>
                                <Icon size={20} weight="duotone" className="w-5 h-5 sm:w-6 sm:h-6 corp:size-4 dflt:size-4 corp:sm:size-4 dflt:sm:size-4" />
                            </div>
                            {!isRow && (
                                <CaretRight size={16}
                                    className="text-muted-foreground group-hover:text-primary transition-all duration-300 group-hover:translate-x-0.5 corp:hidden dflt:hidden"
                                />
                            )}
                        </div>
                        <div className={cn("space-y-1", isRow ? "min-w-0 flex-1" : "corp:flex dflt:flex corp:min-w-0 dflt:min-w-0 corp:flex-1 dflt:flex-1 corp:flex-col-reverse dflt:flex-col-reverse corp:gap-1 dflt:gap-1 corp:space-y-0 dflt:space-y-0")}>
                            {showAction ? (
                                // Empty: a "Get started" invitation, never a dead "0".
                                <div className="inline-flex items-center gap-1 text-lg sm:text-xl font-bold tracking-tight text-primary corp:min-h-8 dflt:min-h-8 corp:text-sm dflt:text-sm corp:sm:min-h-10 dflt:sm:min-h-10 corp:sm:text-base dflt:whitespace-nowrap dflt:sm:text-sm">
                                    {figureTile ? emptyActionLabel : t("statCard.getStarted")}
                                    <ArrowRight
                                        size={16}
                                        weight="bold"
                                        className="transition-transform duration-300 group-hover:translate-x-0.5 rtl:-scale-x-100"
                                    />
                                </div>
                            ) : (
                                <div className="text-xl sm:text-2xl font-bold tracking-tight text-foreground corp:text-h2 corp:tabular-nums dflt:tabular-nums corp:sm:text-h1">
                                    {(count ?? 0).toLocaleString()}
                                </div>
                            )}
                            <div className={cn(
                                "text-sm font-medium text-muted-foreground group-hover:text-foreground transition-colors line-clamp-1 corp:text-sm corp:sm:text-sm",
                                "[.ui-vibrant_&]:text-primary/70 [.ui-vibrant_&]:group-hover:text-primary",
                                showAction && "text-muted-foreground font-medium"
                            )}>
                                {figureTile ? title : subtitleText}
                            </div>
                        </div>
                        {isRow && (
                            <CaretRight size={16}
                                className="shrink-0 text-muted-foreground group-hover:text-primary transition-all duration-300 group-hover:translate-x-0.5"
                            />
                        )}
                    </CardContent>
                    {/* Vibrant Decorator */}
                    <div className="absolute -bottom-6 -end-6 w-24 h-24 bg-primary/5 rounded-full blur-2xl hidden [.ui-vibrant_&]:block group-hover:scale-150 transition-transform duration-500 pointer-events-none" />
                </>
            )}
        </Card>
    );
};
