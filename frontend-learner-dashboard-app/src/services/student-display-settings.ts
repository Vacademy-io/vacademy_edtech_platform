import { isLiveSidebarTab } from "./removed-sidebar-tabs";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { BASE_URL, OPEN_STUDENT_DISPLAY_SETTINGS } from "@/constants/urls";
import { getInstituteId } from "@/constants/helper";
import {
  STUDENT_DISPLAY_SETTINGS_KEY,
  type StudentDisplaySettingsData,
  type StudentSidebarTabConfig,
  type StudentDashboardWidgetConfig,
  type StudentDashboardWidgetId,
  type StudentAllCoursesCustomTab,
  type StudentAllCoursesCustomTabProductPage,
  type StudentAllCoursesCustomTabType,
} from "@/types/student-display-settings";
import { DEFAULT_STUDENT_DISPLAY_SETTINGS } from "@/constants/display-settings/student-defaults";
import { resolveUiSkin } from "@/utils/institute-theme-roles";
import { applyAppSkinClass, uiSkinClasses } from "@/lib/app-skin";
import { readStudentPreviewDraft } from "@/lib/student-preview";
import { setLastStudentLayout } from "@/lib/student-layout";
import { externalHref } from "@/routes/$tagName/-utils/catalogue-route-search";

/** Admin live-preview frame: the unsaved draft replaces the saved settings. */
function previewDraftSettings(): StudentDisplaySettingsData | null {
  const display = readStudentPreviewDraft()?.display;
  return display
    ? mergeWithDefaults(display as Partial<StudentDisplaySettingsData>)
    : null;
}

const LS_KEY = `${STUDENT_DISPLAY_SETTINGS_KEY}_CACHE_V1`;
const ONE_DAY_MS = 24 * 60 * 60 * 1000;

function mergeArrayById<T extends { id: string }>(
  incoming: Array<Partial<T>> | undefined,
  defaults: Array<T>
): Array<T> {
  const byId = new Map<string, T>();
  defaults.forEach((d) => byId.set(d.id, { ...d }));
  (incoming || []).forEach((i) => {
    if (!i?.id) return;
    const def = byId.get(i.id);
    byId.set(i.id, def ? ({ ...def, ...i } as T) : (i as T));
  });
  return Array.from(byId.values());
}

/**
 * Custom dashboard widgets (institute-authored cards). Older settings stored every
 * one of them under the same id "custom"; newer ones get "custom:<shortid>".
 * Either form, or an entry flagged isCustom, counts as custom. Must match the
 * admin app's isCustomWidget.
 */
export function isCustomWidget(
  w: { id?: string | null; isCustom?: boolean } | null | undefined
): boolean {
  if (!w) return false;
  return w.isCustom === true || (typeof w.id === "string" && w.id.startsWith("custom"));
}

/**
 * Dashboard widgets merged with the defaults. Built-in widgets merge by id as
 * before. Custom widgets are never merged by id: every stored one is kept, in
 * stored order. One whose id is the shared legacy "custom", a duplicate, or not a
 * custom-style id gets `custom:legacy-<index>` (index in the stored list), so
 * every load of the same stored list gives the same ids. Must match the admin
 * app's merge, which saves these ids back.
 */
function mergeDashboardWidgets(
  incoming: Array<Partial<StudentDashboardWidgetConfig>> | undefined,
  defaults: StudentDashboardWidgetConfig[]
): StudentDashboardWidgetConfig[] {
  const list = Array.isArray(incoming) ? incoming : [];
  const builtIns = mergeArrayById<StudentDashboardWidgetConfig>(
    list.filter((w) => !isCustomWidget(w)),
    defaults
  ).map((w) => ({
    id: w.id,
    order: w.order ?? defaults.find((x) => x.id === w.id)?.order ?? 0,
    visible: w.visible ?? defaults.find((x) => x.id === w.id)?.visible ?? true,
    isCustom: w.isCustom ?? false,
    title: w.title ?? defaults.find((x) => x.id === w.id)?.title,
    subTitle: w.subTitle ?? defaults.find((x) => x.id === w.id)?.subTitle,
    link: w.link ?? defaults.find((x) => x.id === w.id)?.link,
  }));

  const customs = list
    .map((w, index) => ({ w, index }))
    .filter(({ w }) => isCustomWidget(w));
  const taken = new Set<string>(builtIns.map((w) => w.id));
  // Pass 1: keep every distinct custom-style id as stored. The first plain
  // "custom" keeps that id, matching the admin app (older builds only render it).
  const kept = customs.map(({ w }) => {
    const id = w.id;
    if (typeof id === "string" && id.startsWith("custom") && !taken.has(id)) {
      taken.add(id);
      return id;
    }
    return null;
  });
  // Pass 2: give the rest a stable id from their stored position.
  const ids = customs.map(({ index }, i) => {
    const keptId = kept[i];
    if (keptId) return keptId;
    let id = `custom:legacy-${index}`;
    for (let n = 2; taken.has(id); n++) id = `custom:legacy-${index}-${n}`;
    taken.add(id);
    return id;
  });

  return [
    ...builtIns,
    ...customs.map(({ w }, i) => ({
      id: ids[i] as StudentDashboardWidgetId,
      order: w.order ?? 0,
      visible: w.visible ?? true,
      isCustom: true,
      title: w.title,
      subTitle: w.subTitle,
      link: w.link,
    })),
  ];
}

/** The custom widgets the learner home shows: every visible one, by order. */
export function visibleCustomWidgets(
  widgets: StudentDashboardWidgetConfig[] | null | undefined
): StudentDashboardWidgetConfig[] {
  return (widgets ?? [])
    .filter((w) => isCustomWidget(w) && w.visible !== false)
    .sort((a, b) => (a.order || 0) - (b.order || 0));
}

/**
 * What a custom widget's link does:
 * - "external": a web address, opened outside the app (openInBrowser).
 * - "assign": mailto:/tel:, handed to the browser.
 * - "href": an app route with its own ?query or #hash, navigated as a URL so the
 *   router reads the query instead of keeping it in the path.
 * - "to": a plain app route.
 * Null for an empty link or a scheme that is never followed (javascript:, data:…).
 */
export type CustomWidgetLinkAction =
  | { kind: "external"; url: string }
  | { kind: "assign"; url: string }
  | { kind: "href"; href: string }
  | { kind: "to"; to: string };

export function customWidgetLinkAction(
  link: string | null | undefined
): CustomWidgetLinkAction | null {
  const target = (link ?? "").trim();
  if (!target) return null;
  const external = externalHref(target);
  if (external !== null) {
    if (!external) return null;
    if (/^[\\/]{2}/.test(external)) return { kind: "external", url: `https:${external}` };
    if (/^https?:/i.test(external)) return { kind: "external", url: external };
    return { kind: "assign", url: external };
  }
  return /[?#]/.test(target) ? { kind: "href", href: target } : { kind: "to", to: target };
}

const CUSTOM_COURSE_TAB_TYPES: ReadonlyArray<StudentAllCoursesCustomTabType> = [
  "TAG",
  "COURSES",
  "FREE_COURSES",
  "LIVE_SESSIONS",
  "PRODUCT_PAGES",
];

const stringList = (value: unknown): string[] =>
  Array.isArray(value) ? value.filter((v): v is string => typeof v === "string" && v.length > 0) : [];

/** Drops custom Courses-page tabs without an id and fills missing fields. */
function normalizeCustomCourseTabs(
  incoming: Array<Partial<StudentAllCoursesCustomTab>> | undefined
): StudentAllCoursesCustomTab[] {
  if (!Array.isArray(incoming)) return [];
  return incoming
    .filter((t) => typeof t?.id === "string" && t.id.length > 0)
    .map((t) => ({
      id: t.id as string,
      label: typeof t.label === "string" ? t.label : "",
      // Tabs saved before types existed are tag tabs.
      type: CUSTOM_COURSE_TAB_TYPES.includes(t.type as StudentAllCoursesCustomTabType)
        ? (t.type as StudentAllCoursesCustomTabType)
        : "TAG",
      tags: stringList(t.tags),
      courseIds: stringList(t.courseIds),
      productPages: Array.isArray(t.productPages)
        ? t.productPages.filter(
            (p): p is StudentAllCoursesCustomTabProductPage =>
              typeof p?.code === "string" && p.code.length > 0
          ).map((p) => ({ code: p.code, name: typeof p.name === "string" ? p.name : p.code }))
        : [],
      order: typeof t.order === "number" ? t.order : 0,
      visible: t.visible ?? true,
    }));
}

/**
 * Back-compat for the split-out commerce CTAs.
 *
 * "Explore Memberships" / "Explore Books" used to be gated by the myMembership
 * / myBooks WIDGET flags. Now they have their own ids, which default to
 * visible — so an institute that had deliberately hidden the membership widget
 * would suddenly get its CTA back. When the saved settings predate the new ids,
 * inherit the old flag instead of the default. Only applies when the old flag
 * was explicitly saved and the new one was not; an explicit CTA entry always wins.
 */
function seedExploreCtaVisibility(
  out: StudentDisplaySettingsData,
  incoming?: Partial<StudentDisplaySettingsData> | null
): void {
  const savedIds = new Set(
    (incoming?.dashboard?.widgets ?? [])
      .map((w) => w?.id)
      .filter((id): id is StudentDashboardWidgetId => Boolean(id))
  );
  const pairs: Array<[StudentDashboardWidgetId, StudentDashboardWidgetId]> = [
    ["exploreMemberships", "myMembership"],
    ["exploreBooks", "myBooks"],
  ];
  for (const [ctaId, widgetId] of pairs) {
    if (savedIds.has(ctaId) || !savedIds.has(widgetId)) continue;
    const source = out.dashboard.widgets.find((w) => w.id === widgetId);
    const cta = out.dashboard.widgets.find((w) => w.id === ctaId);
    if (source && cta) cta.visible = source.visible;
  }
}

function mergeWithDefaults(
  incoming?: Partial<StudentDisplaySettingsData> | null
): StudentDisplaySettingsData {
  const d = DEFAULT_STUDENT_DISPLAY_SETTINGS;
  const out: StudentDisplaySettingsData = {
    ui: {
      type: incoming?.ui?.type ?? d.ui.type,
    },
    sidebar: {
      visible: incoming?.sidebar?.visible ?? d.sidebar.visible,
      // Absent on every settings blob saved before the getApp widget shipped —
      // those institutes must keep the sidebar links they already had.
      appLinks: incoming?.sidebar?.appLinks ?? d.sidebar.appLinks,
      tabs: mergeArrayById<StudentSidebarTabConfig>(
        incoming?.sidebar?.tabs,
        d.sidebar.tabs
      )
        .filter(isLiveSidebarTab)
        .map((t) => ({
        id: t.id,
        label: t.label ?? d.sidebar.tabs.find((x) => x.id === t.id)?.label,
        route: t.route ?? d.sidebar.tabs.find((x) => x.id === t.id)?.route,
        order: t.order ?? d.sidebar.tabs.find((x) => x.id === t.id)?.order ?? 0,
        visible:
          t.visible ??
          d.sidebar.tabs.find((x) => x.id === t.id)?.visible ??
          true,
        isCustom: t.isCustom ?? false,
        subTabs: mergeArrayById(
          incoming?.sidebar?.tabs?.find((x) => x?.id === t.id)?.subTabs,
          d.sidebar.tabs.find((x) => x.id === t.id)?.subTabs || []
        ).map((s) => ({
          id: s.id,
          label:
            s.label ??
            d.sidebar.tabs
              .find((x) => x.id === t.id)
              ?.subTabs?.find((y) => y.id === s.id)?.label,
          route:
            s.route ??
            d.sidebar.tabs
              .find((x) => x.id === t.id)
              ?.subTabs?.find((y) => y.id === s.id)?.route ??
            "/",
          order:
            s.order ??
            d.sidebar.tabs
              .find((x) => x.id === t.id)
              ?.subTabs?.find((y) => y.id === s.id)?.order ??
            0,
          visible:
            s.visible ??
            d.sidebar.tabs
              .find((x) => x.id === t.id)
              ?.subTabs?.find((y) => y.id === s.id)?.visible ??
            true,
        })),
      })),
    },
    dashboard: {
      widgets: mergeDashboardWidgets(
        incoming?.dashboard?.widgets,
        d.dashboard.widgets
      ),
    },
    signup: {
      enabled: incoming?.signup?.enabled ?? d.signup.enabled,
      providers: {
        google:
          incoming?.signup?.providers?.google ?? d.signup.providers.google,
        github:
          incoming?.signup?.providers?.github ?? d.signup.providers.github,
        usernamePassword:
          incoming?.signup?.providers?.usernamePassword ??
          d.signup.providers.usernamePassword,
        emailOtp:
          incoming?.signup?.providers?.emailOtp ?? d.signup.providers.emailOtp,
        phoneOtp: incoming?.signup?.providers?.phoneOtp ?? false,
        defaultProvider:
          incoming?.signup?.providers?.defaultProvider ??
          d.signup.providers.defaultProvider,
      },
      usernameStrategy:
        incoming?.signup?.usernameStrategy ?? d.signup.usernameStrategy,
      passwordStrategy:
        incoming?.signup?.passwordStrategy ?? d.signup.passwordStrategy,
      passwordDelivery:
        incoming?.signup?.passwordDelivery ?? d.signup.passwordDelivery,
      presentation:
        incoming?.signup?.presentation ?? d.signup.presentation,
      loginPageAsModal:
        incoming?.signup?.loginPageAsModal ?? d.signup.loginPageAsModal,
    },
    permissions: {
      canViewProfile:
        incoming?.permissions?.canViewProfile ?? d.permissions.canViewProfile,
      canEditProfile:
        incoming?.permissions?.canEditProfile ?? d.permissions.canEditProfile,
      canDeleteProfile:
        incoming?.permissions?.canDeleteProfile ??
        d.permissions.canDeleteProfile,
      canViewFiles:
        incoming?.permissions?.canViewFiles ?? d.permissions.canViewFiles,
      canViewReports:
        incoming?.permissions?.canViewReports ?? d.permissions.canViewReports,
    },
    profile: {
      showMembershipStatus:
        incoming?.profile?.showMembershipStatus ??
        d.profile.showMembershipStatus,
      hideProgressStats: incoming?.profile?.hideProgressStats ?? d.profile.hideProgressStats,
      hideBadgesRank: incoming?.profile?.hideBadgesRank ?? d.profile.hideBadgesRank,
      hideLanguage: incoming?.profile?.hideLanguage ?? d.profile.hideLanguage,
      hideAcademicJourney: incoming?.profile?.hideAcademicJourney ?? d.profile.hideAcademicJourney,
      hideContactLocation: incoming?.profile?.hideContactLocation ?? d.profile.hideContactLocation,
      hideGuardianInfo: incoming?.profile?.hideGuardianInfo ?? d.profile.hideGuardianInfo,
      hideTermsCard: incoming?.profile?.hideTermsCard ?? d.profile.hideTermsCard,
    },
    courseDetails: {
      tabs: mergeArrayById(
        incoming?.courseDetails?.tabs,
        d.courseDetails.tabs
      ).map((t) => ({
        id: t.id,
        label:
          t.label ?? d.courseDetails.tabs.find((x) => x.id === t.id)?.label,
        order:
          t.order ??
          d.courseDetails.tabs.find((x) => x.id === t.id)?.order ??
          0,
        visible:
          t.visible ??
          d.courseDetails.tabs.find((x) => x.id === t.id)?.visible ??
          true,
      })),
      defaultTab:
        incoming?.courseDetails?.defaultTab ?? d.courseDetails.defaultTab,
      outlineMode:
        incoming?.courseDetails?.outlineMode ?? d.courseDetails.outlineMode,
      ratingsAndReviewsVisible:
        incoming?.courseDetails?.ratingsAndReviewsVisible ??
        d.courseDetails.ratingsAndReviewsVisible,
      hideAuthorName:
        incoming?.courseDetails?.hideAuthorName ??
        d.courseDetails.hideAuthorName,
      hideOverviewCard:
        incoming?.courseDetails?.hideOverviewCard ??
        d.courseDetails.hideOverviewCard,
      hideProgressCard:
        incoming?.courseDetails?.hideProgressCard ??
        d.courseDetails.hideProgressCard,
      showInstructors:
        incoming?.courseDetails?.showInstructors ??
        d.courseDetails.showInstructors,
      // New flags with defaults
      showCourseConfiguration:
        incoming?.courseDetails?.showCourseConfiguration ??
        d.courseDetails.showCourseConfiguration,
      hideTags: incoming?.courseDetails?.hideTags ?? d.courseDetails.hideTags,
      hideSlideTypeLabels:
        incoming?.courseDetails?.hideSlideTypeLabels ??
        d.courseDetails.hideSlideTypeLabels,
      showCourseContentPrefixes:
        incoming?.courseDetails?.showCourseContentPrefixes ??
        d.courseDetails.showCourseContentPrefixes,
      courseOverview: {
        visible:
          incoming?.courseDetails?.courseOverview?.visible ??
          d.courseDetails.courseOverview.visible,
        showSlidesData:
          incoming?.courseDetails?.courseOverview?.showSlidesData ??
          d.courseDetails.courseOverview.showSlidesData,
      },
      slidesView: {
        showLearningPath:
          incoming?.courseDetails?.slidesView?.showLearningPath ??
          d.courseDetails.slidesView.showLearningPath,
        feedbackVisible:
          incoming?.courseDetails?.slidesView?.feedbackVisible ??
          d.courseDetails.slidesView.feedbackVisible,
        canAskDoubt:
          incoming?.courseDetails?.slidesView?.canAskDoubt ??
          d.courseDetails.slidesView.canAskDoubt,
        canTakeNotes: incoming?.courseDetails?.slidesView?.canTakeNotes ?? true,
        sidebarNavigation:
          incoming?.courseDetails?.slidesView?.sidebarNavigation ??
          d.courseDetails.slidesView.sidebarNavigation,
        // Deliberately no `?? default`: undefined is a real state here
        // ("follow the sidebar mode"), so defaulting it would collapse the
        // tri-state into a boolean and lose the inference.
        collapseSidebarOnOpen:
          incoming?.courseDetails?.slidesView?.collapseSidebarOnOpen,
        // Same tri-state contract as collapseSidebarOnOpen above: undefined
        // means "follow the sidebar mode", so it must not be defaulted here.
        manualCompletion:
          incoming?.courseDetails?.slidesView?.manualCompletion,
        // Tri-state like the two above — undefined means "follow the sidebar
        // mode", so neither may be defaulted here.
        chapterCompleteCta:
          incoming?.courseDetails?.slidesView?.chapterCompleteCta,
        feedbackInSlideNav:
          incoming?.courseDetails?.slidesView?.feedbackInSlideNav,
        // Plain enum with a real default — "CHAPTER" is today's cadence.
        feedbackTrigger:
          incoming?.courseDetails?.slidesView?.feedbackTrigger ?? "CHAPTER",
      },
      enrolledLayout:
        incoming?.courseDetails?.enrolledLayout ??
        d.courseDetails.enrolledLayout,
      contentCardImageFit:
        incoming?.courseDetails?.contentCardImageFit ??
        d.courseDetails.contentCardImageFit,
      // Tri-state — undefined means "follow enrolledLayout".
      chapterOpensFirstSlide: incoming?.courseDetails?.chapterOpensFirstSlide,
      // No default: missing means no catalogue template on the enrolled page.
      catalogueTemplateTag: incoming?.courseDetails?.catalogueTemplateTag,
    },
    allCourses: {
      tabs: mergeArrayById(incoming?.allCourses?.tabs, d.allCourses.tabs).map(
        (t) => ({
          id: t.id,
          label: t.label ?? d.allCourses.tabs.find((x) => x.id === t.id)?.label,
          order:
            t.order ?? d.allCourses.tabs.find((x) => x.id === t.id)?.order ?? 0,
          visible:
            t.visible ??
            d.allCourses.tabs.find((x) => x.id === t.id)?.visible ??
            true,
        })
      ),
      customTabs: normalizeCustomCourseTabs(incoming?.allCourses?.customTabs),
      defaultTab: incoming?.allCourses?.defaultTab ?? d.allCourses.defaultTab,
      hideInstructorName:
        incoming?.allCourses?.hideInstructorName ??
        d.allCourses.hideInstructorName,
      pageSize: incoming?.allCourses?.pageSize ?? d.allCourses.pageSize,
      showAllEnrolledOnDashboard:
        incoming?.allCourses?.showAllEnrolledOnDashboard ??
        d.allCourses.showAllEnrolledOnDashboard,
    },
    notifications: {
      allowSystemAlerts:
        incoming?.notifications?.allowSystemAlerts ??
        d.notifications.allowSystemAlerts,
      allowDashboardPins:
        incoming?.notifications?.allowDashboardPins ??
        d.notifications.allowDashboardPins,
      allowBatchStream:
        incoming?.notifications?.allowBatchStream ??
        d.notifications.allowBatchStream,
      allowAppOverlays:
        incoming?.notifications?.allowAppOverlays ??
        d.notifications.allowAppOverlays,
    },
    tutorials: {
      enabled: incoming?.tutorials?.enabled ?? d.tutorials.enabled,
      enabledTours:
        incoming?.tutorials?.enabledTours ?? [...d.tutorials.enabledTours],
      pdfGuideEnabled:
        incoming?.tutorials?.pdfGuideEnabled ?? d.tutorials.pdfGuideEnabled,
    },
    courseSettings: {
      quiz: {
        moveOnlyOnCorrectAnswer:
          incoming?.courseSettings?.quiz?.moveOnlyOnCorrectAnswer ??
          d.courseSettings.quiz.moveOnlyOnCorrectAnswer,
        celebrateOnQuizComplete:
          incoming?.courseSettings?.quiz?.celebrateOnQuizComplete ??
          d.courseSettings.quiz.celebrateOnQuizComplete,
      },
      assignment: {
        hideAttemptsAllowed:
          incoming?.courseSettings?.assignment?.hideAttemptsAllowed ??
          d.courseSettings.assignment.hideAttemptsAllowed,
        hideRepeatedTitle:
          incoming?.courseSettings?.assignment?.hideRepeatedTitle ??
          d.courseSettings.assignment.hideRepeatedTitle,
      },
    },
    concentration: {
      enabled:
        incoming?.concentration?.enabled ?? d.concentration.enabled,
      frequency: {
        min_minutes:
          incoming?.concentration?.frequency?.min_minutes ??
          d.concentration.frequency.min_minutes,
        max_minutes:
          incoming?.concentration?.frequency?.max_minutes ??
          d.concentration.frequency.max_minutes,
      },
      behavior: {
        allow_skip:
          incoming?.concentration?.behavior?.allow_skip ??
          d.concentration.behavior.allow_skip,
        penalty_type:
          incoming?.concentration?.behavior?.penalty_type ??
          d.concentration.behavior.penalty_type,
      },
      appearance: {
        title:
          incoming?.concentration?.appearance?.title ??
          d.concentration.appearance.title,
        subtitle:
          incoming?.concentration?.appearance?.subtitle ??
          d.concentration.appearance.subtitle,
      },
    },
    postLoginRedirectRoute:
      incoming?.postLoginRedirectRoute ?? d.postLoginRedirectRoute,
    // Sparse on purpose: every absent layout field means today's behaviour,
    // and lib/student-layout.ts resolves the defaults at read time.
    ...(incoming?.layout ? { layout: incoming.layout } : {}),
    fees: { visible: incoming?.fees?.visible ?? d.fees?.visible ?? false },
    // The admin app saves more flags in this block (past sessions…); keep them.
    // Both are read with their own defaults (review queue on, read aloud off).
    ...(incoming?.reviewQueue ? { reviewQueue: incoming.reviewQueue } : {}),
    ...(incoming?.readAloud ? { readAloud: incoming.readAloud } : {}),
    liveClasses: {
      ...incoming?.liveClasses,
      showUpcomingList: incoming?.liveClasses?.showUpcomingList !== false,
    },
  };

  seedExploreCtaVisibility(out, incoming);

  out.sidebar.tabs.sort((a, b) => (a.order || 0) - (b.order || 0));
  out.sidebar.tabs.forEach((t) =>
    t.subTabs?.sort((a, b) => (a.order || 0) - (b.order || 0))
  );
  out.dashboard.widgets.sort((a, b) => (a.order || 0) - (b.order || 0));
  out.courseDetails.tabs.sort((a, b) => (a.order || 0) - (b.order || 0));
  out.allCourses.tabs.sort((a, b) => (a.order || 0) - (b.order || 0));
  return out;
}

// While the settings call is failing, pages stop waiting on it: an unavailable
// backend must not cost every page load the full time it takes to fail. This
// lasts past a reload, which is what a learner tries first, so it is per tab.
const FAILED_READ_PAUSE_MS = 60 * 1000;
// How long a read waits for the server when it has an expired copy to fall back on.
const EXPIRED_COPY_WAIT_MS = 1000;

const failedReadKey = (instituteId: string) => `${LS_KEY}:failedAt:${instituteId}`;

function recordFailedRead(instituteId: string, error: unknown): void {
  // A 4xx is an answer about this request. The backend is up.
  const status = (error as { response?: { status?: number } })?.response?.status;
  if (status && status < 500 && status !== 429) return;
  try {
    sessionStorage.setItem(failedReadKey(instituteId), String(Date.now()));
  } catch {
    // noop
  }
}

function clearFailedRead(instituteId: string): void {
  try {
    sessionStorage.removeItem(failedReadKey(instituteId));
  } catch {
    // noop
  }
}

function readFailedRecently(instituteId: string): boolean {
  try {
    const age = Date.now() - Number(sessionStorage.getItem(failedReadKey(instituteId)));
    return age >= 0 && age < FAILED_READ_PAUSE_MS;
  } catch {
    return false;
  }
}

/** The last copy we saw, even an old one, or the defaults. Nothing is written. */
function savedOrDefaults(instituteId: string): StudentDisplaySettingsData {
  const saved = readCacheForInstitute(instituteId, true);
  return saved ? mergeWithDefaults(saved) : DEFAULT_STUDENT_DISPLAY_SETTINGS;
}

function readCacheForInstitute(
  instituteId: string | null | undefined,
  allowStale = false
): StudentDisplaySettingsData | null {
  if (!instituteId) return null;
  try {
    const raw = localStorage.getItem(`${LS_KEY}:${instituteId}`);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as {
      ts: number;
      data: StudentDisplaySettingsData;
    };
    return parsed?.ts && (allowStale || Date.now() - parsed.ts <= ONE_DAY_MS)
      ? parsed.data
      : null;
  } catch {
    return null;
  }
}

async function writeCacheForInstitute(
  instituteId: string | null | undefined,
  data: StudentDisplaySettingsData
): Promise<void> {
  if (!instituteId) return;
  try {
    localStorage.setItem(
      `${LS_KEY}:${instituteId}`,
      JSON.stringify({ ts: Date.now(), data })
    );
  } catch {
    // noop
  }
}

/**
 * Re-apply the UI-skin class on <html> from a settings object. Mirrors
 * __root.tsx's applyUiType (which handles initial page load); this exported
 * variant exists so post-login forced refreshes can swap the skin without a
 * hard reload — otherwise an in-SPA logout → login into a different
 * institute keeps the previous institute's skin class until F5.
 * Honors the DEBUG_UI_TYPE localStorage override used for QA.
 */
export function applyUiSkinFromSettings(
  settings: StudentDisplaySettingsData | null | undefined
): void {
  try {
    const override = localStorage.getItem("DEBUG_UI_TYPE");
    if (
      override === "default" ||
      override === "vibrant" ||
      override === "play" ||
      override === "cleanerPlay" ||
      override === "corporate" ||
      override === "fun" ||
      override === "neonCity" ||
        override === "stage" ||
        override === "calm" ||
        override === "pulse" ||
        override === "clinic" ||
        override === "coaching"
    ) {
      return; // QA override wins; __root's debug helpers manage it
    }
    // THEME_SETTING.roles.skin wins; ui.type is the pre-migration fallback.
    const t = resolveUiSkin(settings?.ui?.type ?? null);
    // Through lib/app-skin, so a themed exam screen that holds the skin off
    // <html> gets the new skin only when it closes.
    applyAppSkinClass(uiSkinClasses(t));
  } catch {
    // noop — never let skin application break a login flow
  }
}

// Course-details alone reads settings from three components at once; on a
// cold localStorage cache each would fire its own network GET. Share one
// in-flight request per institute (non-forced reads only).
const inFlightSettingsByInstitute = new Map<
  string,
  Promise<StudentDisplaySettingsData>
>();

export async function getStudentDisplaySettings(
  forceRefresh = false,
  instituteId?: string
): Promise<StudentDisplaySettingsData> {
  const draft = previewDraftSettings();
  if (draft) return draft;
  const id = await getInstituteId();
  if (!instituteId) instituteId = id ?? "";
  // Try institute-aware cache first
  if (!forceRefresh) {
    const cached = readCacheForInstitute(instituteId);
    // Force add concentration defaults if missing in cache (migration)
    if (cached && !cached.concentration) {
      cached.concentration = DEFAULT_STUDENT_DISPLAY_SETTINGS.concentration;
      // Update cache immediately
      writeCacheForInstitute(instituteId, cached);
    }
    if (cached) return mergeWithDefaults(cached);
    if (readFailedRecently(instituteId)) return savedOrDefaults(instituteId);

    let request = inFlightSettingsByInstitute.get(instituteId);
    if (!request) {
      const started = fetchAndCacheStudentDisplaySettings(
        instituteId,
        forceRefresh
      );
      request = started;
      inFlightSettingsByInstitute.set(instituteId, started);
      started.finally(() => {
        if (inFlightSettingsByInstitute.get(instituteId!) === started) {
          inFlightSettingsByInstitute.delete(instituteId!);
        }
      });
    }
    // An expired copy is good enough to paint with. The server still has a
    // moment to answer first, and its answer is saved for the next read.
    const expired = readCacheForInstitute(instituteId, true);
    if (!expired) return request;
    return Promise.race([
      request,
      new Promise<StudentDisplaySettingsData>((resolve) => {
        setTimeout(() => resolve(mergeWithDefaults(expired)), EXPIRED_COPY_WAIT_MS);
      }),
    ]);
  }
  return fetchAndCacheStudentDisplaySettings(instituteId, forceRefresh);
}

// Session memo + in-flight dedupe for the unauthenticated read.
const publicSettingsByInstitute = new Map<string, StudentDisplaySettingsData>();
const inFlightPublicSettingsByInstitute = new Map<
  string,
  Promise<StudentDisplaySettingsData>
>();

/**
 * Pre-login read of an institute's student display settings.
 *
 * `getStudentDisplaySettings()` resolves the institute through `getInstituteId()`,
 * which needs an access token — so on public screens (course catalogue) it
 * silently falls back to DEFAULTS and every toggle reads as its default value.
 * This variant takes the institute explicitly and goes through the `/open/**`
 * endpoint, so a gate like `signup.enabled: false` actually takes effect before
 * anyone has logged in.
 *
 * Memoised per institute for the session, deduped while in flight, and the
 * endpoint itself is `@ClientCacheable(300s, PUBLIC)`. Results are written to
 * the shared per-institute cache so the authenticated reader benefits too.
 * Any failure yields defaults — a public page must never break because a
 * settings read did.
 */
export async function getPublicStudentDisplaySettings(
  instituteId: string | null | undefined,
  // Skip the 24h localStorage copy (a setting just switched on must reach
  // visitors who loaded the site earlier). The fresh result refreshes it.
  opts?: { skipLocalCache?: boolean }
): Promise<StudentDisplaySettingsData> {
  const draft = previewDraftSettings();
  if (draft) return draft;
  if (!instituteId) return DEFAULT_STUDENT_DISPLAY_SETTINGS;

  const memo = publicSettingsByInstitute.get(instituteId);
  if (memo) return memo;

  if (!opts?.skipLocalCache) {
    const cached = readCacheForInstitute(instituteId);
    if (cached) return mergeWithDefaults(cached);
  }

  const inFlight = inFlightPublicSettingsByInstitute.get(instituteId);
  if (inFlight) return inFlight;

  const request = (async () => {
    try {
      const res = await authenticatedAxiosInstance.get<
        StudentDisplaySettingsData | null
      >(OPEN_STUDENT_DISPLAY_SETTINGS, { params: { instituteId } });
      // The open endpoint returns the setting's `data` object directly (null
      // when the institute never configured it), not the `{ data }` envelope
      // the authenticated endpoint uses.
      const serverData = res.data;
      const merged = mergeWithDefaults(
        serverData && Object.keys(serverData).length
          ? serverData
          : DEFAULT_STUDENT_DISPLAY_SETTINGS
      );
      await writeCacheForInstitute(instituteId, merged);
      publicSettingsByInstitute.set(instituteId, merged);
      return merged;
    } catch {
      return DEFAULT_STUDENT_DISPLAY_SETTINGS;
    }
  })();

  inFlightPublicSettingsByInstitute.set(instituteId, request);
  request.finally(() => {
    if (inFlightPublicSettingsByInstitute.get(instituteId) === request) {
      inFlightPublicSettingsByInstitute.delete(instituteId);
    }
  });
  return request;
}

async function fetchAndCacheStudentDisplaySettings(
  instituteId: string,
  forceRefresh: boolean
): Promise<StudentDisplaySettingsData> {
  if (!instituteId) {
    const defaults = DEFAULT_STUDENT_DISPLAY_SETTINGS;
    await writeCacheForInstitute(null, defaults);
    return defaults;
  }

  try {
    const res = await authenticatedAxiosInstance.get<{
      data: StudentDisplaySettingsData | null;
    }>(`${BASE_URL}/admin-core-service/institute/setting/v1/get`, {
      params: { instituteId, settingKey: STUDENT_DISPLAY_SETTINGS_KEY },
    });
    const serverData = res.data?.data;
    const merged = mergeWithDefaults(
      serverData && Object.keys(serverData).length
        ? serverData
        : DEFAULT_STUDENT_DISPLAY_SETTINGS
    );
    await writeCacheForInstitute(instituteId, merged);
    clearFailedRead(instituteId);
    // Forced refreshes are the post-login path (all 8 call sites) — swap the
    // skin class right away so a new institute's skin applies without F5.
    if (forceRefresh) applyUiSkinFromSettings(merged);
    return merged;
  } catch (error) {
    // A failed read says nothing about the institute's settings. Serve the last
    // copy we saw, even an old one, and leave it stored as it is.
    recordFailedRead(instituteId, error);
    const settings = savedOrDefaults(instituteId);
    if (forceRefresh) applyUiSkinFromSettings(settings);
    return settings;
  }
}

export async function saveStudentDisplaySettings(
  settings: StudentDisplaySettingsData
): Promise<void> {
  const instituteId = await getInstituteId();
  if (!instituteId) return;
  const requestData = {
    setting_name: "Student Display Settings",
    setting_data: settings,
  };
  await authenticatedAxiosInstance.post(
    `${BASE_URL}/admin-core-service/institute/setting/v1/save-setting`,
    requestData,
    {
      params: { instituteId, settingKey: STUDENT_DISPLAY_SETTINGS_KEY },
      headers: { "Content-Type": "application/json" },
    }
  );
  // Immediately refresh to ensure cache reflects any backend-side transformations
  try {
    const res = await authenticatedAxiosInstance.get<{
      data: StudentDisplaySettingsData | null;
    }>(`${BASE_URL}/admin-core-service/institute/setting/v1/get`, {
      params: { instituteId, settingKey: STUDENT_DISPLAY_SETTINGS_KEY },
    });
    const merged = mergeWithDefaults(res.data?.data || settings);
    await writeCacheForInstitute(instituteId, merged);
  } catch {
    await writeCacheForInstitute(instituteId, settings);
  }
}

export function clearStudentDisplaySettingsCache(): void {
  setLastStudentLayout(null);
  try {
    // Clear all institute-specific keys
    const keysToRemove: string[] = [];
    for (let i = 0; i < localStorage.length; i += 1) {
      const key = localStorage.key(i);
      if (key && key.startsWith(`${LS_KEY}:`)) keysToRemove.push(key);
    }
    keysToRemove.forEach((k) => localStorage.removeItem(k));
  } catch (error) {
    console.error("Error clearing student display settings cache:", error);
  }
}

export async function getAuthSettings({ details }: { details: string }) {
  const studentDisplaySettings = getStudentDisplaySettingsFromInsitituteDetails(
    details || "{}"
  );
  if (!studentDisplaySettings) return { google: false, github: false };
  const providers = studentDisplaySettings.signup.providers;
  return providers;
}

function getStudentDisplaySettingsFromInsitituteDetails(
  settings: string
  /* eslint-disable-next-line */
): any | null {
  try {
    const data = JSON.parse(settings);

    // Access STUDENT_DISPLAY_SETTINGS safely with optional chaining
    return data?.setting?.STUDENT_DISPLAY_SETTINGS.data ?? null;
  } catch (error) {
    console.error("Invalid JSON:", error);
    return null;
  }
}

export { mergeWithDefaults };
