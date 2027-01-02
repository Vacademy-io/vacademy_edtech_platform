import { useEffect, useMemo, useState } from "react";
import { useTranslation } from "react-i18next";
import { Link } from "@tanstack/react-router";
import {
  BookOpen,
  CalendarCheck,
  ChartBar,
  ChatsCircle,
  ClipboardText,
  DotsThree,
  Exam,
  Gift,
  LinkSimple,
  ListChecks,
  ListDashes,
  Notebook,
  UsersThree,
  VideoCamera,
  Wallet,
  type Icon,
} from "@phosphor-icons/react";
import {
  ENGAGEMENT_PLAN_FLAG_EVENT,
  getTerminologyPlural,
  readEngagementPlanFlag,
} from "@/components/common/layout-container/sidebar/utils";
import { useFeeDues } from "@/components/fees/use-fees";
import { useMySurveys } from "@/components/survey/use-my-surveys";
import { useChatEnabled } from "@/hooks/use-chat-enabled";
import { hasSyllabus, useMySyllabus } from "@/routes/syllabus-progress/-services/syllabus-progress-service";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import type { StudentSidebarTabConfig } from "@/types/student-display-settings";
import { cn } from "@/lib/utils";
import { menuPages, nameFromId, pageOf, tileColumns, toneOf, type CoachTone } from "./quick-tiles";

const ICON_BY_ROUTE: Record<string, Icon> = {
  "/study-library/courses": BookOpen,
  "/study-library/live-class": VideoCamera,
  "/assessment/examination": Exam,
  "/assessment/reports": ChartBar,
  "/learning-centre/attendance": CalendarCheck,
  "/chat": ChatsCircle,
  "/my-mentors": UsersThree,
  "/engagement": ListChecks,
  "/syllabus-progress": ListDashes,
  "/fees": Wallet,
  "/surveys": ClipboardText,
  "/referral": Gift,
  "/homework/list": Notebook,
  "/homework/reports": ChartBar,
};

/** Catalog keys of the built-in pages' names, by route. */
const NAME_BY_ROUTE: Record<string, string> = {
  "/assessment/examination": "pages.tests",
  "/assessment/reports": "pages.reports",
  "/learning-centre/attendance": "pages.attendance",
  "/chat": "pages.chat",
  "/my-mentors": "pages.mentors",
  "/engagement": "pages.dailyTasks",
  "/syllabus-progress": "pages.syllabus",
  "/fees": "pages.fees",
  "/surveys": "pages.surveys",
  "/referral": "pages.referral",
};

/** One of the home's three figures: it opens its page and says how many wait there. */
export interface QuickFigure {
  id: string;
  title: string;
  route: string;
  count: number | undefined;
  onOpen: () => void;
}

interface Tile {
  key: string;
  label: string;
  route: string;
  external: boolean;
  icon: Icon;
  tone: CoachTone;
  count?: number;
  onOpen?: () => void;
}

/** Two rows of four on a phone; the rest open under "More". */
const FIRST_SHOWN = 8;

const COLUMNS = { 3: "grid-cols-3", 4: "grid-cols-4" } as const;

const TILE =
  "group relative flex min-w-0 flex-col items-center gap-2 rounded-xl px-0 py-2 text-center transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring active:bg-muted lg:flex-row lg:gap-3 lg:border lg:border-border lg:bg-card lg:px-3 lg:py-3 lg:text-start lg:hover:border-coach-ink";

function TileFace({ icon: TileIcon, label, count }: { icon: Icon; label: string; count?: number }) {
  return (
    <>
      <span className="relative flex size-14 shrink-0 items-center justify-center rounded-2xl bg-coach-tone-soft text-coach-tone lg:size-11 lg:rounded-xl">
        <TileIcon weight="duotone" aria-hidden className="size-8 lg:size-6" />
        {!!count && (
          <span
            aria-hidden
            className="absolute -end-1.5 -top-1.5 flex h-5 min-w-5 items-center justify-center rounded-full bg-coach-tone px-1.5 text-2xs font-semibold tabular-nums text-white ring-2 ring-white"
          >
            {count > 99 ? "99+" : count}
          </span>
        )}
      </span>
      <span className="line-clamp-2 w-full min-w-0 hyphens-auto break-words text-caption font-medium leading-tight text-foreground lg:flex-1">
        {label}
      </span>
    </>
  );
}

/**
 * Coaching home, under the header: the learner's own menu as a grid of icons.
 * The home's figures (courses, classes, tests) are tiles of it with their count,
 * each still behind its own switch in the institute's settings.
 */
export function CoachingQuickTiles({ figures }: { figures: QuickFigure[] }) {
  const { t } = useTranslation("coaching");
  const [tabs, setTabs] = useState<StudentSidebarTabConfig[] | null>(null);
  const [showAll, setShowAll] = useState(false);
  const { enabled: chat } = useChatEnabled();
  const syllabus = hasSyllabus(useMySyllabus({ retry: false }).data);
  const fees = useFeeDues().show;
  const surveys = (useMySurveys().data?.length ?? 0) > 0;
  const [dailyTasks, setDailyTasks] = useState(() => readEngagementPlanFlag());

  useEffect(() => {
    const sync = () => setDailyTasks(readEngagementPlanFlag());
    window.addEventListener(ENGAGEMENT_PLAN_FLAG_EVENT, sync);
    return () => window.removeEventListener(ENGAGEMENT_PLAN_FLAG_EVENT, sync);
  }, []);

  useEffect(() => {
    let alive = true;
    getStudentDisplaySettings(false)
      .then((settings) => {
        // An institute that hides the menu gets the figures only.
        if (alive) setTabs(settings?.sidebar?.visible === false ? [] : (settings?.sidebar?.tabs ?? []));
      })
      .catch(() => {
        if (alive) setTabs([]);
      });
    return () => {
      alive = false;
    };
  }, []);

  const pages = useMemo(
    () =>
      tabs && tabs.length > 0
        ? menuPages(tabs, { chat, "daily-tasks": dailyTasks, "my-syllabus": syllabus, fees, surveys })
        : [],
    [tabs, chat, dailyTasks, syllabus, fees, surveys],
  );

  const nameOf = (route: string): string => {
    const page = pageOf(route);
    if (page === "/study-library/courses") return getTerminologyPlural(ContentTerms.Course, SystemTerms.Course);
    if (page === "/study-library/live-class")
      return getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession);
    const key = NAME_BY_ROUTE[page];
    return key ? t(key) : "";
  };

  const tiles: Tile[] = [
    ...figures.map((figure) => ({
      key: figure.id,
      label: figure.title,
      route: figure.route,
      external: false,
      icon: ICON_BY_ROUTE[figure.route] ?? LinkSimple,
      tone: toneOf(figure.route, 0),
      count: figure.count,
      onOpen: figure.onOpen,
    })),
    ...pages
      .filter((page) => page.external || !figures.some((figure) => figure.route === pageOf(page.route)))
      .map((page, i) => ({
        key: `${page.id}:${page.route}`,
        label: page.label || nameOf(page.route) || nameFromId(page.id),
        route: page.route,
        external: page.external,
        icon: ICON_BY_ROUTE[pageOf(page.route)] ?? LinkSimple,
        tone: toneOf(page.route, i),
      })),
  ];
  if (tiles.length === 0) return null;

  // One tile over the two rows takes the room "More" would: show it instead.
  const cut = !showAll && tiles.length > FIRST_SHOWN;
  const shown = cut ? tiles.slice(0, FIRST_SHOWN - 1) : tiles;

  return (
    <nav aria-label={t("home.quickLinks")}>
      <ul className={cn("grid gap-x-1 gap-y-3 lg:gap-3", COLUMNS[tileColumns(shown.length + (cut ? 1 : 0))])}>
        {shown.map((tile) => {
          const face = <TileFace icon={tile.icon} label={tile.label} count={tile.count} />;
          const spoken = tile.count
            ? t("home.tileWithCount", { label: tile.label, count: tile.count })
            : undefined;
          const [path, query] = tile.route.split("?");
          return (
            <li key={tile.key} data-coach-tone={tile.tone} className="flex min-w-0 [&>*]:flex-1">
              {tile.onOpen ? (
                <button type="button" onClick={tile.onOpen} aria-label={spoken} className={TILE}>
                  {face}
                </button>
              ) : tile.external ? (
                <a href={tile.route} target="_blank" rel="noopener noreferrer" className={TILE}>
                  {face}
                </a>
              ) : (
                <Link
                  to={path as never}
                  search={(query ? Object.fromEntries(new URLSearchParams(query)) : {}) as never}
                  className={TILE}
                >
                  {face}
                </Link>
              )}
            </li>
          );
        })}
        {cut && (
          <li data-coach-tone="slate" className="flex min-w-0 [&>*]:flex-1">
            <button type="button" onClick={() => setShowAll(true)} className={cn(TILE)}>
              <TileFace icon={DotsThree} label={t("home.more")} />
            </button>
          </li>
        )}
      </ul>
    </nav>
  );
}
