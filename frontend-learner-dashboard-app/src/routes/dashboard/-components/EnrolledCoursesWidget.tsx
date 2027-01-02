import React, { useCallback, useEffect, useState } from "react";
import { useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import {
  ArrowRight,
  BookOpen,
  CaretRight,
  CheckCircle,
  Clock,
  GraduationCap,
  Play,
  Sparkle,
} from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { cn } from "@/lib/utils";
import { getInstituteId } from "@/constants/helper";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { useCleanerPlayTheme } from "@/hooks/use-cleaner-play-theme";
import { useCorporateTheme } from "@/hooks/use-corporate-theme";
import { useDefaultTheme } from "@/hooks/use-default-theme";
import { useCoachingTheme } from "@/hooks/use-coaching-theme";
import { CoachingCourseRows, CoachingCoursesFrame } from "./coaching/CoachingCourseRows";
import { getPublicUrlWithoutLogin } from "@/services/upload_file";
import {
  fetchEnrolledCourses,
  type EnrolledCourse,
} from "@/services/enrolled-courses";
import {
  getResumeForCourse,
  resumeSearchParams,
  RESUME_ROUTE,
  useResumeScope,
} from "@/services/resume-thread";
import { formatMinutesHuman } from "@/utils/courseTime";
import { getTerminologyPlural } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import LocalStorageUtils from "@/utils/localstorage";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import emptyLearning from "@/assets/cleaner-play/empty-learning.webp";
import { useFunTheme } from "@/hooks/use-fun-theme";
import { VIVID_BUTTON, VIVID_CARD, playListTone } from "@/components/design-system/play/tones";
import { FunCourseTiles, type FunTilesHero } from "./fun/FunCourseTiles";
import type { DashboardSlide } from "../-types/dashboard-data-types";

/**
 * How many courses get their own widget before the rest go behind "View all".
 * Each course is a full-width dashboard widget now, so this is a vertical-space
 * budget: a learner enrolled in twenty courses must not push every other widget
 * off the page.
 */
const MAX_WIDGETS = 4;

/**
 * The dashboard's own inter-widget rhythm. These course widgets are siblings of
 * the real dashboard widgets, so they have to breathe exactly like them —
 * see the main column in routes/dashboard/index.tsx.
 */
const COLUMN_RHYTHM = "space-y-4 lg:space-y-6";

/**
 * Play only: the row follows the room the page has (the pw-* bands, see
 * usePlayContentBand) instead of the window. With the side menu open a tablet
 * leaves the list a phone's width, and the `sm:` row squeezed the course name
 * down to a letter.
 *
 * - Under 600px of room on a phone, the card stacks under its full-width
 *   cover, as before.
 * - Under 600px of room on a wider window (a tablet beside the side menu),
 *   a small cover sits beside the name and the progress line runs under
 *   both, so four courses are not four banners.
 * - From 600px it is the row, with the cover and the progress column a size
 *   smaller than the `sm:` ones: the room goes to the course name, which was
 *   being cut short beside them even on a 1440px laptop.
 *
 * On every other skin these classes match nothing.
 */
const ROW_BANDS =
  "pw-compact:flex-col pw-compact:items-stretch pw-compact:gap-3 sm:pw-compact:flex-row sm:pw-compact:flex-wrap sm:pw-compact:items-center pw-md:flex-row pw-md:items-center pw-md:gap-4";
const COVER_BANDS = "pw-compact:w-full sm:pw-compact:w-28 pw-md:w-36";
const RAIL_BANDS =
  "pw-compact:w-auto pw-compact:border-l-0 pw-compact:border-t pw-compact:pl-0 pw-compact:pt-3 sm:pw-compact:w-full sm:pw-compact:flex-row sm:pw-compact:items-center sm:pw-compact:gap-3 pw-md:w-44 pw-md:shrink-0 pw-md:border-l pw-md:border-t-0 pw-md:pl-4 pw-md:pt-0";

type Skin = "play" | "cleanerPlay" | "corporate" | "default";

/**
 * Per-course colour. `thumbBg`/`thumbInk` are stated separately from `fill`
 * because the progress colour is not always legible as a tile background — the
 * gold roles in both play skins wash out a white initial.
 */
interface Tint {
  surface: string;
  ink: string;
  fill: string;
  thumbBg: string;
  thumbInk: string;
}

interface SkinTokens {
  /**
   * Outer chrome of a STANDALONE widget — matched to AttendanceWidget, which is
   * the house reference for a hand-built dashboard widget in each skin.
   */
  shell: string;
  /**
   * Whether `surface` may be applied to the shell. Cleaner Play's `.cp-card`
   * rule sets `background` at specificity 0-2-0, which beats any Tailwind
   * `bg-*` utility (0-1-0) whatever the layer order — a tint there would be
   * silently dropped, so that skin carries colour on the cover tile and
   * progress bar instead.
   */
  tintShell: boolean;
  name: string;
  chip: string;
  divider: string;
  track: string;
  percent: string;
  cta: string;
  cover: string;
  coverText: string;
  emptyText: string;
  viewAll: string;
  /** Neutral block colour for the loading placeholder. */
  skeletonFill: string;
  palette: ReadonlyArray<Tint>;
  completed: Tint;
}

const SKINS: Record<Skin, SkinTokens> = {
  play: {
    // A white card you can press: hairline, big radius, a lip under it. The
    // colour is carried by the cover, the progress bar and the button, never by
    // the whole card, so four courses in a row read as one list.
    //
    // Play proper (the vivid: classes) gives each course a hue of its own
    // instead: the card is tinted in it, the bar and the button are filled
    // with it, the chips and the track turn white. The hue comes from the
    // row's data-tone (see renderCourseWidget).
    shell: cn(
      "rounded-play-card border border-play-line bg-white p-3 shadow-play-lip sm:p-4",
      VIVID_CARD,
    ),
    tintShell: false,
    name: "line-clamp-2 break-words text-title font-black leading-snug text-play-ink",
    chip: "inline-flex items-center gap-1 rounded-full bg-play-brand-soft px-2.5 py-1 text-3xs font-bold uppercase tracking-wide text-play-ink/70 vivid:bg-white vivid:text-play-tone-ink",
    divider: "border-play-line vivid:border-play-tone-line",
    track: "h-3 overflow-hidden rounded-full bg-play-line vivid:bg-white",
    percent: "text-body font-black tabular-nums vivid:text-play-tone-ink",
    cta: cn(
      "inline-flex h-9 items-center justify-center gap-1.5 rounded-play-btn border border-play-brand-tint bg-play-brand-soft px-3 text-caption font-black uppercase tracking-wide shadow-play-lip-sm active:translate-y-0.5 active:shadow-none",
      VIVID_BUTTON,
    ),
    cover: "rounded-play-card-sm",
    coverText: "text-h1",
    emptyText: "text-body font-black leading-tight text-play-ink",
    viewAll:
      "inline-flex items-center gap-1 rounded-full px-3 py-1.5 text-caption font-black uppercase tracking-wide text-play-brand-ink transition-colors hover:bg-play-brand-soft",
    skeletonFill: "bg-play-ink/5",
    // Bar, percent and button are the institute's colour on every row; the
    // per-course colour is kept for the letter tile a course without a cover gets.
    palette: [
      { surface: "", ink: "text-play-brand-ink", fill: "bg-play-brand vivid:bg-play-tone", thumbBg: "bg-play-info-soft-ink vivid:bg-white", thumbInk: "text-white vivid:text-play-tone-ink" },
      { surface: "", ink: "text-play-brand-ink", fill: "bg-play-brand vivid:bg-play-tone", thumbBg: "bg-play-accent-soft-ink vivid:bg-white", thumbInk: "text-white vivid:text-play-tone-ink" },
      { surface: "", ink: "text-play-brand-ink", fill: "bg-play-brand vivid:bg-play-tone", thumbBg: "bg-play-gold-soft-ink vivid:bg-white", thumbInk: "text-white vivid:text-play-tone-ink" },
      { surface: "", ink: "text-play-brand-ink", fill: "bg-play-brand vivid:bg-play-tone", thumbBg: "bg-play-navy-soft-ink vivid:bg-white", thumbInk: "text-white vivid:text-play-tone-ink" },
    ],
    completed: {
      surface: "",
      ink: "text-play-success-soft-ink",
      fill: "bg-play-success",
      thumbBg: "bg-play-success-soft-ink vivid:bg-white",
      thumbInk: "text-white vivid:text-play-tone-ink",
    },
  },
  cleanerPlay: {
    shell: "cp-card p-4",
    tintShell: false,
    name: "line-clamp-2 break-words text-h3 font-semibold leading-snug text-cp-ink",
    chip: "inline-flex items-center gap-1 rounded-full bg-cp-bg-deep px-2.5 py-1 text-3xs font-medium text-cp-muted",
    divider: "border-cp-border",
    track: "h-2 overflow-hidden rounded-full bg-cp-bg-deep",
    percent: "text-caption font-semibold tabular-nums",
    cta: "inline-flex items-center justify-center gap-1.5 rounded-full border border-cp-border px-3 py-1.5 text-3xs font-semibold uppercase tracking-wide",
    cover: "rounded-xl",
    coverText: "text-h1",
    emptyText: "text-body font-semibold text-cp-ink",
    viewAll:
      "inline-flex items-center gap-1 text-3xs font-semibold uppercase tracking-wide text-cp-terracotta",
    skeletonFill: "bg-cp-bg-deep",
    palette: [
      { surface: "", ink: "text-cp-sage", fill: "bg-cp-sage", thumbBg: "bg-cp-sage", thumbInk: "text-white" },
      { surface: "", ink: "text-cp-terracotta", fill: "bg-cp-terracotta", thumbBg: "bg-cp-terracotta", thumbInk: "text-white" },
      // cp-gold (#D9A441) is too light to carry a white initial — dark letter. design-lint-ignore: documents the token value, not a used colour.
      { surface: "", ink: "text-cp-gold", fill: "bg-cp-gold", thumbBg: "bg-cp-gold", thumbInk: "text-cp-ink" },
      { surface: "", ink: "text-cp-sage", fill: "bg-cp-sage", thumbBg: "bg-cp-sage", thumbInk: "text-white" },
    ],
    completed: {
      surface: "",
      ink: "text-cp-sage",
      fill: "bg-cp-sage",
      thumbBg: "bg-cp-sage",
      thumbInk: "text-white",
    },
  },
  corporate: {
    // Rows of ONE card (see the frame in the component): the row itself has no
    // chrome. A small cover, the name, then the bar, the percent and a quiet
    // button: on one line where the column is wide (xl and up), under the
    // name everywhere else so the name is never squeezed. The institute's
    // colour is on the bar only.
    shell:
      "flex-row flex-wrap items-center gap-x-4 gap-y-3 px-4 py-3.5 transition-colors hover:translate-y-0 hover:bg-muted/50 sm:px-5 xl:flex-nowrap",
    tintShell: false,
    name: "line-clamp-2 break-words text-sm font-semibold leading-snug text-foreground",
    chip: "inline-flex items-center gap-1 text-caption text-muted-foreground",
    divider:
      "w-full flex-row items-center gap-3 border-t-0 pt-0 sm:w-full sm:border-l-0 sm:pl-0 xl:w-64 2xl:w-72",
    track: "h-1.5 overflow-hidden rounded-full bg-muted",
    percent: "w-9 text-end text-caption font-semibold tabular-nums",
    cta: "inline-flex h-8 shrink-0 items-center justify-center gap-1.5 rounded-md border border-border bg-card px-3 text-caption font-medium shadow-xs hover:bg-muted",
    cover: "w-20 rounded-md sm:w-28",
    coverText: "text-title",
    emptyText: "text-sm text-muted-foreground",
    viewAll:
      "inline-flex items-center gap-1 rounded-md px-2 py-1 text-caption font-medium text-primary hover:bg-primary/5",
    skeletonFill: "bg-muted",
    palette: [
      { surface: "", ink: "text-foreground", fill: "bg-primary", thumbBg: "bg-primary/10", thumbInk: "text-primary" },
    ],
    completed: {
      surface: "",
      ink: "text-success-600",
      fill: "bg-success-500",
      thumbBg: "bg-success-50",
      thumbInk: "text-success-600",
    },
  },
  default: {
    // The shadcn <Card> class list, inlined: keeping the chrome on the shell
    // (rather than wrapping in <Card>) means the hover lift moves the card.
    // These rows are what Vibrant draws. The default look (no skin picked)
    // shares the entry for its palette only: its courses are the cover cards
    // of renderDefaultCard below, in every state.
    shell: "rounded-xl border bg-card text-card-foreground shadow p-4",
    tintShell: false,
    name: "line-clamp-2 break-words text-base font-semibold leading-snug text-neutral-700",
    chip: "inline-flex items-center gap-1 rounded-full bg-neutral-100 px-2.5 py-1 text-xs text-neutral-500",
    divider: "border-neutral-100",
    track: "h-2 overflow-hidden rounded-full bg-neutral-100",
    percent: "text-sm font-semibold tabular-nums",
    cta: "inline-flex items-center justify-center gap-1.5 text-xs font-medium",
    cover: "rounded-lg",
    coverText: "text-h1",
    emptyText: "text-caption text-neutral-500",
    viewAll:
      "inline-flex items-center gap-1 text-xs font-medium text-primary-600 hover:text-primary-700",
    skeletonFill: "bg-neutral-100",
    palette: [
      { surface: "", ink: "text-primary-600", fill: "bg-primary-500", thumbBg: "bg-primary-500", thumbInk: "text-white" },
    ],
    completed: {
      surface: "",
      ink: "text-success-600",
      fill: "bg-success-500",
      thumbBg: "bg-success-500",
      thumbInk: "text-white",
    },
  },
};

/** Loads and caches the signed preview-image URLs for the listed courses. */
function useCourseThumbnails(courses: EnrolledCourse[]) {
  const [urls, setUrls] = useState<Record<string, string>>({});
  // Joined into a primitive so the effect doesn't re-run on every render of a
  // freshly-mapped (but identical) array.
  const idKey = courses.map((c) => c.previewImageId).join(",");

  useEffect(() => {
    let alive = true;
    const ids = Array.from(
      new Set(courses.map((c) => c.previewImageId).filter(Boolean)),
    );
    if (ids.length === 0) return;

    Promise.all(
      ids.map(async (id) => {
        try {
          return [id, await getPublicUrlWithoutLogin(id)] as const;
        } catch {
          // A missing/expired media id just means "render the fallback tile".
          return [id, ""] as const;
        }
      }),
    ).then((pairs) => {
      if (!alive) return;
      setUrls((prev) => {
        const next = { ...prev };
        for (const [id, url] of pairs) if (url) next[id] = url;
        return next;
      });
    });

    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [idKey]);

  return urls;
}

/**
 * Learner dashboard: ONE STANDALONE WIDGET PER ENROLLED COURSE.
 *
 * There is deliberately no container card around these — four enrolled courses
 * render as four separate widgets sitting directly in the dashboard flow,
 * spaced on the column's own rhythm so they are indistinguishable from the
 * other first-class widgets around them. The only wrapper is an unstyled
 * spacing div, which paints nothing.
 */
export const EnrolledCoursesWidget: React.FC<{
  className?: string;
  /**
   * The widget sits in a narrow side column (a builder home that places it in
   * the rail). Default look only: its cover cards go one to a row there.
   */
  narrow?: boolean;
  /** Fun skin only: the lessons the dashboard lists in progress (FunCourseTiles). */
  funServerSlides?: readonly DashboardSlide[];
  /** Fun skin only: what the hero card is decided from (FunCourseTiles). */
  funHero?: FunTilesHero;
}> = ({ funServerSlides, funHero, ...props }) =>
  // The Fun skin draws the courses as coloured tiles (FunCourseTiles); every other
  // skin keeps this widget exactly as it was.
  useFunTheme() ? <FunCourseTiles serverSlides={funServerSlides} hero={funHero} /> : <ClassicEnrolledCoursesWidget {...props} />;

const ClassicEnrolledCoursesWidget: React.FC<{ className?: string; narrow?: boolean }> = ({
  className,
  narrow = false,
}) => {
  const { t } = useTranslation("dashboard");
  const navigate = useNavigate();
  const resumeScope = useResumeScope();
  const isPlay = usePlayTheme();
  const isCleanerPlay = useCleanerPlayTheme();
  const isCorporate = useCorporateTheme();
  // No skin picked: the courses are a grid of cover cards under one heading.
  // Vibrant shares the "default" tokens below but keeps the row layout.
  const isDefaultLook = useDefaultTheme();
  // Coaching carries Corporate's class too, so it is asked for first below.
  const isCoaching = useCoachingTheme();
  const skin: Skin = isPlay
    ? "play"
    : isCleanerPlay
      ? "cleanerPlay"
      : isCorporate
        ? "corporate"
        : "default";
  const s = SKINS[skin];

  const [courses, setCourses] = useState<EnrolledCourse[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [failed, setFailed] = useState(false);
  // Student Display Settings → allCourses.showAllEnrolledOnDashboard: every
  // enrolled course instead of the first MAX_WIDGETS. Off by default.
  const [showAll, setShowAll] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    let alive = true;

    (async () => {
      try {
        const instituteId = await getInstituteId();
        if (!instituteId) throw new Error("no institute");
        const settings = await getStudentDisplaySettings(false).catch(() => null);
        const all = settings?.allCourses?.showAllEnrolledOnDashboard === true;
        const rows = await fetchEnrolledCourses(instituteId, controller.signal, { all });
        if (alive) {
          setShowAll(all);
          setCourses(rows);
        }
      } catch {
        // Widget-level failure is silent: the dashboard keeps rendering and
        // these cards take themselves off the page rather than showing an
        // error box.
        if (alive) setFailed(true);
      } finally {
        if (alive) setIsLoading(false);
      }
    })();

    return () => {
      alive = false;
      controller.abort();
    };
  }, []);

  const visible = showAll ? courses : courses.slice(0, MAX_WIDGETS);
  const thumbnails = useCourseThumbnails(visible);

  const coursesLabel = getTerminologyPlural(
    ContentTerms.Course,
    SystemTerms.Course,
  );

  // The course page: the Content Structure cards a learner picks a module or
  // chapter from. The card itself always lands here, started or not, so the
  // structure stays one tap away once a course is under way.
  const openCourseDetails = useCallback(
    (course: EnrolledCourse) => {
      try {
        // Course details reads this as a fallback when its own percentage
        // fetch hasn't landed yet — same handoff the catalogue cards use.
        LocalStorageUtils.set(`COURSE_PCT_${course.id}`, {
          value: course.percentComplete,
          ts: Date.now(),
        });
      } catch {
        // Storage full / private mode: the details page falls back to its own
        // fetch.
      }

      navigate({
        to: "/study-library/courses/course-details",
        search: {
          courseId: course.id,
          packageSessionId: course.packageSessionId,
          selectedTab: course.state === "COMPLETED" ? "COMPLETED" : "PROGRESS",
          percentageCompleted: course.percentComplete,
        },
      });
    },
    [navigate],
  );

  // The Continue / Start / Review button: straight into the last-visited slide
  // when this device has a thread for the course; otherwise the course page.
  const openCourse = useCallback(
    (course: EnrolledCourse) => {
      const resume = getResumeForCourse(resumeScope, course.id);
      if (resume && course.state !== "COMPLETED") {
        navigate({
          to: RESUME_ROUTE,
          search: resumeSearchParams(resume) as {
            courseId: string;
            levelId?: string;
            subjectId: string;
            moduleId: string;
            chapterId: string;
            slideId: string;
            sessionId: string;
          },
        });
        return;
      }
      openCourseDetails(course);
    },
    [navigate, resumeScope, openCourseDetails],
  );

  const viewAll = useCallback(() => {
    navigate({ to: "/study-library/courses" });
  }, [navigate]);

  /** One course = one standalone dashboard widget. */
  const renderCourseWidget = (course: EnrolledCourse, i: number) => {
    const tint =
      course.state === "COMPLETED"
        ? s.completed
        : s.palette[i % s.palette.length];
    const url = thumbnails[course.previewImageId];
    const ctaLabel =
      course.state === "COMPLETED"
        ? t("enrolledCourses.cta.review")
        : course.state === "IN_PROGRESS"
          ? t("enrolledCourses.cta.continue")
          : t("enrolledCourses.cta.start");
    const CtaIcon =
      course.state === "COMPLETED"
        ? CheckCircle
        : course.state === "NOT_STARTED"
          ? Sparkle
          : Play;

    // Detail chips: only the ones this course actually has. The level is
    // already stripped of the platform's "DEFAULT" scaffold name upstream, so
    // an empty string here means "this course has no meaningful level".
    // Deliberately no instructor chip — the user asked for the author name out.
    const chips: Array<{ key: string; icon: typeof Clock; label: string }> = [];
    if (course.levelName)
      chips.push({ key: "level", icon: GraduationCap, label: course.levelName });
    if (course.readTimeInMinutes > 0)
      chips.push({
        key: "time",
        icon: Clock,
        label: formatMinutesHuman(course.readTimeInMinutes),
      });

    const body = (
      <>
        {/* Cover: the institute's uploaded artwork, shown whole. 16:9 box +
            object-contain so nothing is cropped no matter what ratio was
            uploaded; a full-width banner on phones, a media panel on desktop. */}
        {url ? (
          <img
            src={url}
            alt=""
            aria-hidden="true"
            className={cn(
              "aspect-video w-full shrink-0 bg-white object-contain ring-1 ring-black/5 sm:w-44",
              COVER_BANDS,
              s.cover,
            )}
          />
        ) : (
          <span
            aria-hidden="true"
            className={cn(
              "flex aspect-video w-full shrink-0 items-center justify-center font-black uppercase sm:w-44",
              COVER_BANDS,
              s.cover,
              s.coverText,
              tint.thumbBg,
              tint.thumbInk,
            )}
          >
            {course.name.trim().charAt(0) || "?"}
          </span>
        )}

        <span className="flex min-w-0 flex-1 flex-col gap-2">
          <span className={s.name}>{course.name}</span>
          {chips.length > 0 && (
            <span className="flex flex-wrap items-center gap-1.5">
              {chips.map(({ key, icon: Icon, label }) => (
                <span key={key} className={cn(s.chip, "max-w-full")}>
                  <Icon size={12} weight="bold" className="shrink-0" />
                  <span className="truncate">{label}</span>
                </span>
              ))}
            </span>
          )}
        </span>

        {/* Progress + action rail: under the text on phones, a fixed column on
            desktop so the bar never stretches into a hairline across the full
            width of the main column. */}
        <span
          className={cn(
            "flex flex-col gap-2 border-t pt-3 sm:w-52 sm:shrink-0 sm:border-l sm:border-t-0 sm:pl-4 sm:pt-0",
            RAIL_BANDS,
            s.divider,
          )}
        >
          <span className={cn("flex items-center gap-2 sm:pw-compact:flex-1", skin === "corporate" && "min-w-0 flex-1")}>
            <span className={cn("flex-1", s.track)}>
              <span
                className={cn("block h-full rounded-full", tint.fill)}
                /* design-lint-ignore: dynamic progress percentage */
                style={{ width: `${course.percentComplete}%` }}
              />
            </span>
            <span className={cn(s.percent, tint.ink)}>
              {course.percentComplete}%
            </span>
          </span>
          {/* Above the card's own button (z-10), so this one resumes while a
              tap anywhere else on the card opens the course page. */}
          <button
            type="button"
            onClick={() => openCourse(course)}
            aria-label={t("enrolledCourses.ctaAria", {
              action: ctaLabel,
              course: course.name,
            })}
            className={cn(
              s.cta,
              tint.ink,
              "relative z-10 transition-opacity hover:opacity-80",
              skin === "corporate" && "transition-colors hover:opacity-100",
            )}
          >
            {skin !== "corporate" && <CtaIcon size={13} weight="fill" />}
            {ctaLabel}
            <ArrowRight size={13} weight="bold" className="rtl:-scale-x-100" />
          </button>
        </span>
      </>
    );

    const ariaLabel = t("enrolledCourses.cardAria", {
      course: course.name,
      percent: course.percentComplete,
      action: t("enrolledCourses.viewDetails"),
    });

    const shellClass = cn(
      "flex w-full flex-col items-stretch gap-3 text-start transition-transform duration-200 hover:-translate-y-0.5 sm:flex-row sm:items-center sm:gap-4",
      ROW_BANDS,
      s.shell,
      s.tintShell && tint.surface,
    );

    // Two controls, siblings rather than nested (a <button> inside a <button>
    // is invalid and hides from screen readers): a card-sized button stretched
    // over the widget opens the course page, and the CTA in the rail sits above
    // it and resumes.
    return (
      <div
        key={course.packageSessionId || course.id}
        // Play proper: a finished course is green, the others take the list
        // hues in turn. The attribute does nothing on any other skin.
        data-tone={course.state === "COMPLETED" ? "mint" : playListTone(i)}
        className={cn(shellClass, "relative")}
      >
        <button
          type="button"
          onClick={() => openCourseDetails(course)}
          aria-label={ariaLabel}
          className="absolute inset-0 rounded-xl"
        />
        {body}
      </div>
    );
  };

  // Nothing loaded and nothing to say — stay off the page entirely.
  if (failed && courses.length === 0) return null;

  /**
   * Default look: one course = one cover card. From `sm` up the cover leads
   * and the cards sit two to a row; on a phone the cover sits beside the name
   * so four courses still fit a screen and a half. Every label is in ink; the
   * institute's colour is on the bar, the icon and the soft button.
   */
  const renderDefaultCard = (course: EnrolledCourse) => {
    const done = course.state === "COMPLETED";
    const url = thumbnails[course.previewImageId];
    const ctaLabel = done
      ? t("enrolledCourses.cta.review")
      : course.state === "IN_PROGRESS"
        ? t("enrolledCourses.cta.continue")
        : t("enrolledCourses.cta.start");
    const CtaIcon = done ? CheckCircle : course.state === "NOT_STARTED" ? Sparkle : Play;
    return (
      <div
        key={course.packageSessionId || course.id}
        data-dflt-card=""
        data-lift=""
        className="relative flex gap-3 bg-card p-3 text-start sm:flex-col sm:gap-0 sm:p-2.5"
      >
        <button
          type="button"
          onClick={() => openCourseDetails(course)}
          aria-label={t("enrolledCourses.cardAria", {
            course: course.name,
            percent: course.percentComplete,
            action: t("enrolledCourses.viewDetails"),
          })}
          className="absolute inset-0 rounded-2xl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        />
        {url ? (
          <img
            src={url}
            alt=""
            aria-hidden="true"
            className="aspect-video w-28 shrink-0 self-start rounded-xl bg-white object-contain ring-1 ring-border sm:w-full"
          />
        ) : (
          <span
            aria-hidden="true"
            className="flex aspect-video w-28 shrink-0 items-center justify-center self-start rounded-xl bg-gradient-to-br from-primary-100 to-primary-50 text-h2 font-semibold uppercase text-primary-500 sm:w-full sm:text-h1"
          >
            {course.name.trim().charAt(0) || "?"}
          </span>
        )}
        <span className="flex min-w-0 flex-1 flex-col gap-2 sm:px-1.5 sm:pb-1.5 sm:pt-3">
          <span className="line-clamp-2 break-words text-base font-semibold leading-snug text-foreground sm:min-h-11">
            {course.name}
          </span>
          {/* A phone keeps the level (two enrolments of one course differ
              only by it) and drops the reading time. */}
          {(course.levelName || course.readTimeInMinutes > 0) && (
            <span className={cn("flex flex-wrap items-center gap-1.5", !course.levelName && "max-sm:hidden")}>
              {course.levelName && (
                <span className="inline-flex max-w-full items-center gap-1 rounded-full bg-muted px-2.5 py-1 text-xs text-muted-foreground">
                  <GraduationCap size={12} weight="bold" className="shrink-0" />
                  <span className="truncate">{course.levelName}</span>
                </span>
              )}
              {course.readTimeInMinutes > 0 && (
                <span className="inline-flex max-w-full items-center gap-1 rounded-full bg-muted px-2.5 py-1 text-xs text-muted-foreground max-sm:hidden">
                  <Clock size={12} weight="bold" className="shrink-0" />
                  <span className="truncate">{formatMinutesHuman(course.readTimeInMinutes)}</span>
                </span>
              )}
            </span>
          )}
          <span className="mt-auto flex items-center gap-3 sm:pt-1">
            <span className="h-1.5 flex-1 overflow-hidden rounded-full bg-muted">
              <span
                className={cn("block h-full rounded-full", done ? "bg-success-500" : "bg-primary-500")}
                style={{ width: `${course.percentComplete}%` }} /* design-lint-ignore: dynamic progress percentage */
              />
            </span>
            <span className="text-sm font-semibold tabular-nums text-foreground">
              {course.percentComplete}%
            </span>
          </span>
          {/* Above the card's own button, so this one resumes while a tap
              anywhere else on the card opens the course page. */}
          <button
            type="button"
            onClick={() => openCourse(course)}
            aria-label={t("enrolledCourses.ctaAria", { action: ctaLabel, course: course.name })}
            className="relative z-10 inline-flex h-8 w-full items-center justify-center gap-1.5 rounded-lg bg-primary-50 px-3 text-sm font-semibold text-foreground transition-colors hover:bg-primary-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring sm:h-9"
          >
            <CtaIcon size={14} weight="fill" className={done ? "text-success-600" : "text-primary-500"} />
            {ctaLabel}
            <ArrowRight size={14} weight="bold" className="rtl:-scale-x-100" />
          </button>
        </span>
      </div>
    );
  };

  // `cards`: the cover cards, laid two to a row from `sm` (one to a row in a
  // narrow side column). `single`: one full-width box instead (no courses yet).
  const defaultFrame = (cards: React.ReactNode, single = false) => (
    <section className={cn("flex flex-col gap-3", className)}>
      <header className="flex items-end justify-between gap-3 px-1">
        <h2 className="text-title font-semibold tracking-tight text-foreground">{coursesLabel}</h2>
        {courses.length > visible.length && (
          <button
            type="button"
            onClick={viewAll}
            className="inline-flex items-center gap-1 rounded-md text-sm font-medium text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            {t("enrolledCourses.viewAll", { courses: coursesLabel.toLocaleLowerCase() })}
            <CaretRight size={12} weight="bold" className="rtl:-scale-x-100" />
          </button>
        )}
      </header>
      {single ? cards : <div className={cn("grid grid-cols-1 gap-4", !narrow && "sm:grid-cols-2")}>{cards}</div>}
    </section>
  );
  const defaultGrid = skin === "default" && isDefaultLook;

  const viewAllLabel = t("enrolledCourses.viewAll", { courses: coursesLabel.toLocaleLowerCase() });
  // Coaching: a heading on the page, then outlined rows with room between them.
  const coachingFrame = (rows: React.ReactNode) => (
    <CoachingCoursesFrame title={coursesLabel} viewAllLabel={viewAllLabel}>
      {rows}
    </CoachingCoursesFrame>
  );

  // Corporate: the courses are rows of one titled card, not a card each.
  const corporateFrame = (rows: React.ReactNode) => (
    <section
      className={cn(
        "overflow-hidden rounded-xl border border-border bg-card shadow-xs",
        className,
      )}
    >
      <header className="flex min-h-14 items-center justify-between gap-3 border-b border-border px-4 py-2.5 sm:px-5">
        <h3 className="text-base font-semibold text-foreground">{coursesLabel}</h3>
        <button type="button" onClick={viewAll} className={s.viewAll}>
          {t("enrolledCourses.viewAll", {
            courses: coursesLabel.toLocaleLowerCase(),
          })}
          <CaretRight size={12} weight="bold" className="rtl:-scale-x-100" />
        </button>
      </header>
      <div className="divide-y divide-border">{rows}</div>
    </section>
  );

  if (isLoading) {
    // Content-shaped placeholder rather than one pulsing slab. It also keeps
    // `animate-pulse` OFF the card shell on purpose: play-theme.css forces
    // `.ui-play .animate-pulse` to the 14px BUTTON radius with !important, so a
    // pulsing shell would round differently from the card that replaces it.
    const block = cn("animate-pulse rounded-full", s.skeletonFill);
    const skeletonRows = (
      <>
        {Array.from({ length: 2 }, (_, i) => (
          <div
            key={i}
            className={cn(
              "flex w-full flex-col items-stretch gap-3 sm:flex-row sm:items-center sm:gap-4",
              ROW_BANDS,
              s.shell,
            )}
          >
            <div
              className={cn(
                "aspect-video w-full shrink-0 animate-pulse sm:w-44",
                COVER_BANDS,
                s.cover,
                s.skeletonFill,
              )}
            />
            <div className="flex min-w-0 flex-1 flex-col gap-2">
              <div className={cn(block, "h-5 w-2/3")} />
              <div className={cn(block, "h-4 w-1/3")} />
            </div>
            <div className="flex flex-col gap-2 sm:w-52 sm:shrink-0 pw-compact:w-auto sm:pw-compact:w-full pw-md:w-44">
              <div className={cn(block, "h-2.5 w-full")} />
              <div className={cn(block, "h-7 w-full")} />
            </div>
          </div>
        ))}
      </>
    );
    if (isCoaching)
      return coachingFrame(
        Array.from({ length: 3 }, (_, i) => (
          <div key={i} className="flex min-h-16 items-center gap-3 rounded-xl border border-border p-3 sm:px-4">
            <div className="size-12 shrink-0 animate-pulse rounded-lg bg-muted" />
            <div className="h-4 w-1/2 animate-pulse rounded bg-muted" />
          </div>
        )),
      );
    if (skin === "corporate") return corporateFrame(skeletonRows);
    if (defaultGrid)
      return defaultFrame(
        Array.from({ length: 2 }, (_, i) => (
          <div key={i} data-dflt-card="" className="flex gap-3 bg-card p-3 sm:flex-col sm:p-2.5">
            <div className="aspect-video w-28 shrink-0 animate-pulse rounded-xl bg-muted sm:w-full" />
            <div className="flex min-w-0 flex-1 flex-col gap-2 sm:px-1.5 sm:pb-1.5">
              <div className="h-5 w-2/3 animate-pulse rounded-full bg-muted" />
              <div className="h-2 w-full animate-pulse rounded-full bg-muted" />
              <div className="h-8 w-full animate-pulse rounded-lg bg-muted" />
            </div>
          </div>
        )),
      );
    return <div className={cn(COLUMN_RHYTHM, className)}>{skeletonRows}</div>;
  }

  if (courses.length === 0) {
    const empty = (
      <div className="flex flex-col items-center gap-stack py-2 text-center">
        {skin !== "default" && (
          <img
            src={emptyLearning}
            alt=""
            aria-hidden="true"
            className="h-24 w-24 object-contain"
          />
        )}
        <p className={s.emptyText}>
          {t("enrolledCourses.emptyTitle", { courses: coursesLabel })}
        </p>
        {skin === "play" ? (
          <button
            type="button"
            onClick={viewAll}
            className="inline-flex h-10 items-center gap-1.5 rounded-play-btn bg-play-brand px-4 text-caption font-black uppercase tracking-wide text-play-brand-fg shadow-play-3d-brand transition-transform active:translate-y-0.5 active:shadow-none"
          >
            <BookOpen size={16} weight="bold" />
            {t("enrolledCourses.browse", { courses: coursesLabel })}
          </button>
        ) : (
          <MyButton
            type="button"
            buttonType="primary"
            scale="small"
            onClick={viewAll}
          >
            <BookOpen size={16} />
            {t("enrolledCourses.browse", { courses: coursesLabel })}
          </MyButton>
        )}
      </div>
    );

    if (isCoaching)
      return coachingFrame(<div className="rounded-xl border border-border px-5 py-6">{empty}</div>);
    if (skin === "corporate") return corporateFrame(<div className="px-5 py-6">{empty}</div>);
    // Default look: the same heading as the loaded state, over one floating card.
    if (defaultGrid)
      return defaultFrame(
        <div data-dflt-card="" className="bg-card px-5 py-6">
          {empty}
        </div>,
        true,
      );
    return <section className={cn(s.shell, className)}>{empty}</section>;
  }

  if (isCoaching)
    return (
      <CoachingCourseRows
        title={coursesLabel}
        courses={visible}
        canResume={(course) => course.state !== "COMPLETED" && !!getResumeForCourse(resumeScope, course.id)}
        onOpen={openCourseDetails}
        onResume={openCourse}
        onViewAll={viewAll}
        viewAllLabel={viewAllLabel}
      />
    );
  if (skin === "corporate") return corporateFrame(visible.map(renderCourseWidget));
  if (defaultGrid) return defaultFrame(visible.map(renderDefaultCard));

  return (
    <div className={cn(COLUMN_RHYTHM, className)}>
      {visible.map(renderCourseWidget)}
      {courses.length > visible.length && (
        // Bare link, not a card: adding a box here would re-introduce exactly
        // the container the widgets were pulled out of.
        <div className="flex justify-end">
          <button type="button" onClick={viewAll} className={s.viewAll}>
            {t("enrolledCourses.viewAll", {
              courses: coursesLabel.toLocaleLowerCase(),
            })}
            <CaretRight size={12} weight="bold" />
          </button>
        </div>
      )}
    </div>
  );
};
