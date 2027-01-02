import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import {
    STUDENT_DISPLAY_SETTINGS_KEY,
    type StudentDisplaySettingsData,
    type StudentSidebarTabConfig,
    type StudentDashboardWidgetConfig,
    type StudentDashboardWidgetId,
    type StudentAllCoursesCustomTab,
    type StudentAllCoursesCustomTabProductPage,
    type StudentAllCoursesCustomTabType,
} from '@/types/student-display-settings';
import { DEFAULT_STUDENT_DISPLAY_SETTINGS } from '@/constants/display-settings/student-defaults';

const LS_KEY = `${STUDENT_DISPLAY_SETTINGS_KEY}_CACHE_V1`;
const ONE_DAY_MS = 24 * 60 * 60 * 1000;

function readCache(): StudentDisplaySettingsData | null {
    try {
        const raw = localStorage.getItem(LS_KEY);
        if (!raw) return null;
        const parsed = JSON.parse(raw) as { ts: number; data: StudentDisplaySettingsData };
        if (!parsed?.ts || Date.now() - parsed.ts > ONE_DAY_MS) return null;
        return mergeWithDefaults(parsed.data);
    } catch {
        return null;
    }
}

function writeCache(data: StudentDisplaySettingsData): void {
    try {
        localStorage.setItem(LS_KEY, JSON.stringify({ ts: Date.now(), data }));
    } catch {
        // ignore
    }
}

function mergeArrayById<T extends { id: string }>(
    incoming: Array<Partial<T>> | undefined,
    defaults: Array<T>
): Array<T> {
    const byId = new Map<string, T>();
    defaults.forEach((d) => byId.set(d.id, { ...d }));
    (incoming || []).forEach((i) => {
        if (!i?.id) return;
        const def = byId.get(i.id);
        if (def) byId.set(i.id, { ...def, ...i } as T);
        else byId.set(i.id, i as T);
    });
    return Array.from(byId.values());
}

/**
 * Custom dashboard widgets (institute-authored cards). Older settings stored every
 * one of them under the same id "custom"; newer ones get "custom:<shortid>".
 * Either form, or an entry flagged isCustom, counts as custom.
 */
export function isCustomWidget(
    w: { id?: string | null; isCustom?: boolean } | null | undefined
): boolean {
    if (!w) return false;
    return w.isCustom === true || (typeof w.id === 'string' && w.id.startsWith('custom'));
}

/** A fresh id for a new custom widget, unique among `existingIds`. */
export function newCustomWidgetId(existingIds: Iterable<string>): StudentDashboardWidgetId {
    const taken = new Set(existingIds);
    // Older learner app builds only render the widget whose id is exactly "custom",
    // so the first custom widget keeps that id.
    if (!taken.has('custom')) return 'custom';
    for (;;) {
        const id = `custom:${Math.random().toString(36).slice(2, 10)}` as const;
        if (!taken.has(id)) return id;
    }
}

/**
 * Dashboard widgets merged with the defaults. Built-in widgets merge by id as
 * before. Custom widgets are never merged by id: every stored one is kept, in
 * stored order. One whose id is the shared legacy "custom", a duplicate, or not a
 * custom-style id gets `custom:legacy-<index>` (index in the stored list), so
 * every load of the same stored list gives the same ids.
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

    const customs = list.map((w, index) => ({ w, index })).filter(({ w }) => isCustomWidget(w));
    const taken = new Set<string>(builtIns.map((w) => w.id));
    // Pass 1: keep every distinct custom-style id as stored. The first plain
    // "custom" keeps that id, so app builds that only know "custom" still show it.
    const kept = customs.map(({ w }) => {
        const id = w.id;
        if (typeof id === 'string' && id.startsWith('custom') && !taken.has(id)) {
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

const CUSTOM_COURSE_TAB_TYPES: ReadonlyArray<StudentAllCoursesCustomTabType> = [
    'TAG',
    'COURSES',
    'FREE_COURSES',
    'LIVE_SESSIONS',
    'PRODUCT_PAGES',
];

const stringList = (value: unknown): string[] =>
    Array.isArray(value)
        ? value.filter((v): v is string => typeof v === 'string' && v.length > 0)
        : [];

/** Drops custom Courses-page tabs without an id and fills missing fields. */
function normalizeCustomCourseTabs(
    incoming: Array<Partial<StudentAllCoursesCustomTab>> | undefined
): StudentAllCoursesCustomTab[] {
    if (!Array.isArray(incoming)) return [];
    return incoming
        .filter((t) => typeof t?.id === 'string' && t.id.length > 0)
        .map((t) => ({
            id: t.id as string,
            label: typeof t.label === 'string' ? t.label : '',
            // Tabs saved before types existed are tag tabs.
            type: CUSTOM_COURSE_TAB_TYPES.includes(t.type as StudentAllCoursesCustomTabType)
                ? (t.type as StudentAllCoursesCustomTabType)
                : 'TAG',
            tags: stringList(t.tags),
            courseIds: stringList(t.courseIds),
            productPages: Array.isArray(t.productPages)
                ? t.productPages
                      .filter(
                          (p): p is StudentAllCoursesCustomTabProductPage =>
                              typeof p?.code === 'string' && p.code.length > 0
                      )
                      .map((p) => ({
                          code: p.code,
                          name: typeof p.name === 'string' ? p.name : p.code,
                      }))
                : [],
            order: typeof t.order === 'number' ? t.order : 0,
            visible: t.visible ?? true,
        }));
}

/**
 * Back-compat for the split-out commerce CTAs.
 *
 * "Explore Memberships" / "Explore Books" used to be gated by the myMembership
 * / myBooks WIDGET flags. Now they have their own ids, which default to
 * visible — so an institute that had deliberately hidden the membership widget
 * would suddenly get its CTA back (and this screen would show the toggle as on,
 * persisting that on the next save). When the saved settings predate the new
 * ids, inherit the old flag instead of the default. Only applies when the old
 * flag was explicitly saved and the new one was not; an explicit CTA entry wins.
 *
 * Mirrors the learner app's seedExploreCtaVisibility — keep the two in step.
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
        ['exploreMemberships', 'myMembership'],
        ['exploreBooks', 'myBooks'],
    ];
    for (const [ctaId, widgetId] of pairs) {
        if (savedIds.has(ctaId) || !savedIds.has(widgetId)) continue;
        const source = out.dashboard.widgets.find((w) => w.id === widgetId);
        const cta = out.dashboard.widgets.find((w) => w.id === ctaId);
        if (source && cta) cta.visible = source.visible;
    }
}

const isPlainObject = (value: unknown): value is Record<string, unknown> =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

function mergeWithDefaults(
    incoming?: Partial<StudentDisplaySettingsData> | null
): StudentDisplaySettingsData {
    const d = DEFAULT_STUDENT_DISPLAY_SETTINGS;
    const out: StudentDisplaySettingsData = {
        sidebar: {
            visible: incoming?.sidebar?.visible ?? d.sidebar.visible,
            tabs: mergeArrayById<StudentSidebarTabConfig>(
                incoming?.sidebar?.tabs,
                d.sidebar.tabs
            ).map((t) => ({
                id: t.id,
                label: t.label ?? d.sidebar.tabs.find((x) => x.id === t.id)?.label,
                route: t.route ?? d.sidebar.tabs.find((x) => x.id === t.id)?.route,
                order: t.order ?? d.sidebar.tabs.find((x) => x.id === t.id)?.order ?? 0,
                visible: t.visible ?? d.sidebar.tabs.find((x) => x.id === t.id)?.visible ?? true,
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
                        '/',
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
            widgets: mergeDashboardWidgets(incoming?.dashboard?.widgets, d.dashboard.widgets),
        },
        ui: {
            type: incoming?.ui?.type ?? d.ui.type,
        },
        signup: {
            enabled: incoming?.signup?.enabled ?? d.signup.enabled,
            providers: {
                google: incoming?.signup?.providers?.google ?? d.signup.providers.google,
                github: incoming?.signup?.providers?.github ?? d.signup.providers.github,
                usernamePassword:
                    incoming?.signup?.providers?.usernamePassword ??
                    d.signup.providers.usernamePassword,
                emailOtp: incoming?.signup?.providers?.emailOtp ?? d.signup.providers.emailOtp,
                phoneOtp: incoming?.signup?.providers?.phoneOtp ?? d.signup.providers.phoneOtp,
                defaultProvider:
                    incoming?.signup?.providers?.defaultProvider ??
                    d.signup.providers.defaultProvider,
            },
            usernameStrategy: incoming?.signup?.usernameStrategy ?? d.signup.usernameStrategy,
            usernameCustomFieldId: incoming?.signup?.usernameCustomFieldId,
            usernamePrefix: incoming?.signup?.usernamePrefix,
            usernameApplyToAll: incoming?.signup?.usernameApplyToAll ?? false,
            usernameOverrideTyped: incoming?.signup?.usernameOverrideTyped ?? false,
            passwordStrategy: incoming?.signup?.passwordStrategy ?? d.signup.passwordStrategy,
            passwordDelivery: incoming?.signup?.passwordDelivery ?? d.signup.passwordDelivery,
            presentation: incoming?.signup?.presentation ?? d.signup.presentation,
            loginPageAsModal: incoming?.signup?.loginPageAsModal ?? false,
        },
        permissions: {
            canViewProfile: incoming?.permissions?.canViewProfile ?? d.permissions.canViewProfile,
            canEditProfile: incoming?.permissions?.canEditProfile ?? d.permissions.canEditProfile,
            canDeleteProfile:
                incoming?.permissions?.canDeleteProfile ?? d.permissions.canDeleteProfile,
            canViewFiles: incoming?.permissions?.canViewFiles ?? d.permissions.canViewFiles,
            canViewReports: incoming?.permissions?.canViewReports ?? d.permissions.canViewReports,
        },
        profile: {
            showMembershipStatus:
                incoming?.profile?.showMembershipStatus ?? d.profile.showMembershipStatus,
            hideProgressStats: incoming?.profile?.hideProgressStats ?? d.profile.hideProgressStats,
            hideBadgesRank: incoming?.profile?.hideBadgesRank ?? d.profile.hideBadgesRank,
            hideLanguage: incoming?.profile?.hideLanguage ?? d.profile.hideLanguage,
            hideAcademicJourney: incoming?.profile?.hideAcademicJourney ?? d.profile.hideAcademicJourney,
            hideContactLocation: incoming?.profile?.hideContactLocation ?? d.profile.hideContactLocation,
            hideGuardianInfo: incoming?.profile?.hideGuardianInfo ?? d.profile.hideGuardianInfo,
            hideTermsCard: incoming?.profile?.hideTermsCard ?? d.profile.hideTermsCard,
        },
        courseDetails: {
            tabs: mergeArrayById(incoming?.courseDetails?.tabs, d.courseDetails.tabs).map((t) => ({
                id: t.id,
                label: t.label ?? d.courseDetails.tabs.find((x) => x.id === t.id)?.label,
                order: t.order ?? d.courseDetails.tabs.find((x) => x.id === t.id)?.order ?? 0,
                visible:
                    t.visible ?? d.courseDetails.tabs.find((x) => x.id === t.id)?.visible ?? true,
            })),
            defaultTab: incoming?.courseDetails?.defaultTab ?? d.courseDetails.defaultTab,
            outlineMode: incoming?.courseDetails?.outlineMode ?? d.courseDetails.outlineMode,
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
                // ("follow the sidebar mode"), so defaulting it would collapse
                // the tri-state into a boolean and lose the inference.
                collapseSidebarOnOpen:
                    incoming?.courseDetails?.slidesView?.collapseSidebarOnOpen,
                // Same tri-state contract as collapseSidebarOnOpen above:
                // undefined means "follow the sidebar mode", not false.
                manualCompletion:
                    incoming?.courseDetails?.slidesView?.manualCompletion,
                // Tri-state like the two above — undefined means "follow the
                // sidebar mode", so neither may be defaulted here.
                chapterCompleteCta:
                    incoming?.courseDetails?.slidesView?.chapterCompleteCta,
                feedbackInSlideNav:
                    incoming?.courseDetails?.slidesView?.feedbackInSlideNav,
                // Plain enum with a real default — 'CHAPTER' is today's cadence.
                feedbackTrigger:
                    incoming?.courseDetails?.slidesView?.feedbackTrigger ?? 'CHAPTER',
            },
            enrolledLayout:
                incoming?.courseDetails?.enrolledLayout ?? d.courseDetails.enrolledLayout,
            contentCardImageFit:
                incoming?.courseDetails?.contentCardImageFit ??
                d.courseDetails.contentCardImageFit,
            // Tri-state — undefined means "follow enrolledLayout".
            chapterOpensFirstSlide: incoming?.courseDetails?.chapterOpensFirstSlide,
            // No default: missing means no catalogue template on the enrolled page.
            catalogueTemplateTag: incoming?.courseDetails?.catalogueTemplateTag,
        },
        courseSettings: {
            quiz: {
                moveOnlyOnCorrectAnswer:
                    incoming?.courseSettings?.quiz?.moveOnlyOnCorrectAnswer ??
                    d.courseSettings.quiz.moveOnlyOnCorrectAnswer,
                celebrateOnQuizComplete:
                    incoming?.courseSettings?.quiz?.celebrateOnQuizComplete ??
                    d.courseSettings.quiz.celebrateOnQuizComplete,
                showReportAndCorrectAnswers:
                    incoming?.courseSettings?.quiz?.showReportAndCorrectAnswers ??
                    d.courseSettings.quiz.showReportAndCorrectAnswers,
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
        allCourses: {
            tabs: mergeArrayById(incoming?.allCourses?.tabs, d.allCourses.tabs).map((t) => ({
                id: t.id,
                label: t.label ?? d.allCourses.tabs.find((x) => x.id === t.id)?.label,
                order: t.order ?? d.allCourses.tabs.find((x) => x.id === t.id)?.order ?? 0,
                visible: t.visible ?? d.allCourses.tabs.find((x) => x.id === t.id)?.visible ?? true,
            })),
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
                incoming?.notifications?.allowSystemAlerts ?? d.notifications.allowSystemAlerts,
            allowDashboardPins:
                incoming?.notifications?.allowDashboardPins ?? d.notifications.allowDashboardPins,
            allowBatchStream:
                incoming?.notifications?.allowBatchStream ?? d.notifications.allowBatchStream,
            allowAppOverlays:
                incoming?.notifications?.allowAppOverlays ?? d.notifications.allowAppOverlays,
        },
        liveClasses: {
            showUpcomingList:
                incoming?.liveClasses?.showUpcomingList ?? d.liveClasses.showUpcomingList,
            showPastSessions:
                incoming?.liveClasses?.showPastSessions ?? d.liveClasses.showPastSessions,
            showRecordings:
                incoming?.liveClasses?.showRecordings ?? d.liveClasses.showRecordings,
            recordingsAttendedOnly:
                incoming?.liveClasses?.recordingsAttendedOnly ?? d.liveClasses.recordingsAttendedOnly,
            showAttendance:
                incoming?.liveClasses?.showAttendance ?? d.liveClasses.showAttendance,
            showActivityStats:
                incoming?.liveClasses?.showActivityStats ?? d.liveClasses.showActivityStats,
            showClassMaterials:
                incoming?.liveClasses?.showClassMaterials ?? d.liveClasses.showClassMaterials,
            showUnassignedPublicSessions:
                incoming?.liveClasses?.showUnassignedPublicSessions ??
                d.liveClasses.showUnassignedPublicSessions,
        },
        tutorials: {
            enabled: incoming?.tutorials?.enabled ?? d.tutorials.enabled,
            enabledTours: incoming?.tutorials?.enabledTours ?? d.tutorials.enabledTours,
            pdfGuideEnabled:
                incoming?.tutorials?.pdfGuideEnabled ?? d.tutorials.pdfGuideEnabled,
        },
        concentration: {
            enabled: incoming?.concentration?.enabled ?? d.concentration.enabled,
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
        fees: {
            // Keep anything else stored under fees; only `visible` is edited here.
            ...(isPlainObject(incoming?.fees) ? incoming.fees : {}),
            visible: incoming?.fees?.visible === true,
        },
        postLoginRedirectRoute: incoming?.postLoginRedirectRoute ?? d.postLoginRedirectRoute,
        // Sparse on purpose: an absent layout field means the learner app's
        // current behaviour, so never fill it in with defaults here.
        ...(incoming?.layout ? { layout: incoming.layout } : {}),
    };

    // The editor saves this whole object back, so a top-level key this app does
    // not know (one the learner app or another screen owns) must ride along
    // untouched — otherwise a single Save here would delete it.
    if (isPlainObject(incoming)) {
        const known = new Set<string>([...Object.keys(out), 'layout']);
        const passthrough = out as unknown as Record<string, unknown>;
        for (const [key, value] of Object.entries(incoming)) {
            if (!known.has(key)) passthrough[key] = value;
        }
    }

    // Sort
    seedExploreCtaVisibility(out, incoming);

    out.sidebar.tabs.sort((a, b) => (a.order || 0) - (b.order || 0));
    out.sidebar.tabs.forEach((t) => t.subTabs?.sort((a, b) => (a.order || 0) - (b.order || 0)));
    out.dashboard.widgets.sort((a, b) => (a.order || 0) - (b.order || 0));
    out.courseDetails.tabs.sort((a, b) => (a.order || 0) - (b.order || 0));
    out.allCourses.tabs.sort((a, b) => (a.order || 0) - (b.order || 0));

    return out;
}

export const getStudentDisplaySettingsFromCache = (): StudentDisplaySettingsData | null => {
    return readCache();
};

/**
 * Server copy for the settings editor. Unlike getStudentDisplaySettings it
 * never answers from the 24h cache and THROWS instead of falling back to
 * defaults — the editor saves the whole blob back, so either fallback would
 * let one Save overwrite the institute's real settings.
 */
export async function fetchStudentDisplaySettingsForEdit(): Promise<StudentDisplaySettingsData> {
    const instituteId = getInstituteId();
    if (!instituteId) throw new Error('No institute selected');
    const res = await authenticatedAxiosInstance.get<{
        data: StudentDisplaySettingsData | null;
    }>(`${BASE_URL}/admin-core-service/institute/setting/v1/get`, {
        params: { instituteId, settingKey: STUDENT_DISPLAY_SETTINGS_KEY },
    });
    const serverData = res.data?.data;
    const merged = mergeWithDefaults(
        serverData && Object.keys(serverData).length ? serverData : DEFAULT_STUDENT_DISPLAY_SETTINGS
    );
    writeCache(merged);
    return merged;
}

/**
 * The setting exactly as the server holds it: no defaults filled in and no cache.
 * Null when the institute has saved none. Throws when the read fails or the stored
 * value is not an object, so a caller never writes on top of something it could
 * not read.
 */
export async function fetchSavedStudentDisplaySettings(): Promise<Record<string, unknown> | null> {
    const instituteId = getInstituteId();
    if (!instituteId) throw new Error('No institute selected');
    const res = await authenticatedAxiosInstance.get<{ data?: unknown } | '' | null>(
        `${BASE_URL}/admin-core-service/institute/setting/v1/get`,
        { params: { instituteId, settingKey: STUDENT_DISPLAY_SETTINGS_KEY } }
    );
    // A key never saved comes back as an empty body.
    const body = res.data;
    const data = body && typeof body === 'object' ? body.data : null;
    if (data === null || data === undefined) return null;
    if (typeof data !== 'object' || Array.isArray(data)) {
        throw new Error('Unreadable student display settings');
    }
    return data as Record<string, unknown>;
}

export async function getStudentDisplaySettings(
    forceRefresh = false
): Promise<StudentDisplaySettingsData> {
    const instituteId = getInstituteId();
    if (!instituteId) return DEFAULT_STUDENT_DISPLAY_SETTINGS;
    if (!forceRefresh) {
        const cached = readCache();
        if (cached) return cached;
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
        writeCache(merged);
        return merged;
    } catch (error) {
        const defaults = DEFAULT_STUDENT_DISPLAY_SETTINGS;
        writeCache(defaults);
        return defaults;
    }
}

export async function saveStudentDisplaySettings(
    settings: StudentDisplaySettingsData
): Promise<void> {
    const instituteId = getInstituteId();
    if (!instituteId) return;
    const requestData = {
        setting_name: 'Student Display Settings',
        setting_data: settings,
    };
    await authenticatedAxiosInstance.post(
        `${BASE_URL}/admin-core-service/institute/setting/v1/save-setting`,
        requestData,
        {
            params: { instituteId, settingKey: STUDENT_DISPLAY_SETTINGS_KEY },
            headers: { 'Content-Type': 'application/json' },
        }
    );
    writeCache(settings);
}

/**
 * The institute's learner-username rule for admin add forms (Settings → Login &
 * Signup). `applies`: the strategy also covers admin adds. `overridesTyped`: it
 * replaces a username the admin types, so forms lock that field. Reads the server
 * copy (not the 24h cache) so a just-changed setting shows.
 */
export const useLearnerUsernamePolicy = () => {
    const { data } = useQuery({
        queryKey: ['student-display-settings', 'username-policy', getInstituteId()],
        queryFn: () => getStudentDisplaySettings(true),
        staleTime: 5 * 60 * 1000,
    });
    const signup = data?.signup;
    const strategy = signup?.usernameStrategy;
    const applies = !!signup?.usernameApplyToAll && strategy !== 'manual';
    return {
        strategy,
        applies,
        overridesTyped: applies && !!signup?.usernameOverrideTyped && strategy !== 'random',
    };
};

export function clearStudentDisplaySettingsCache(): void {
    try {
        localStorage.removeItem(LS_KEY);
    } catch {
        // ignore
    }
}
