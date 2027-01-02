import { sanitizeRichHtml } from '@/lib/sanitize-html';
import { greetingName } from '@/lib/greeting-name';
import {
    getActiveRoleDisplaySettingsKey,
    getCurrentInstituteId,
    getRolesForCurrentInstitute,
} from '@/lib/auth/instituteUtils';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useLocation, useNavigate, useRouter } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useEffect, useState, useMemo, type ReactNode } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Lightning, X } from '@phosphor-icons/react';
import { IntroKey } from '@/constants/storage/introKey';
import { useSuspenseQuery } from '@tanstack/react-query';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { useInstituteDashboardCounts } from './-hooks/useDashboardSources';
import { resolveDashboardRoleLabel } from './-utils/role-label';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { HOLISTIC_INSTITUTE_ID, SSDC_INSTITUTE_ID } from '@/constants/urls';
import { amplitudeEvents, trackPageView, trackEvent } from '@/lib/amplitude';
import { Helmet } from 'react-helmet';
import { getModuleFlags } from '@/components/common/layout-container/sidebar/helper';
import useLocalStorage from '@/hooks/use-local-storage';
import EditDashboardProfileComponent from './-components/EditDashboardProfileComponent';
import { handleGetAdminDetails } from '@/services/student-list-section/getAdminDetails';
import { motion } from 'framer-motion';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { UnresolvedDoubtsWidget } from './-components/UnresolvedDoubtsWidget';
import { EngagementPlanningWidget } from './-components/EngagementPlanningWidget';
import LiveClassesWidget from './-components/LiveClassesWidget';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { RoleTerms, SystemTerms } from '../settings/-components/NamingSettings';

import RecentNotificationsWidget from './-components/RecentNotificationsWidget';
import {
    Dialog as BaseDialog,
    DialogContent as BaseDialogContent,
    DialogTitle as BaseDialogTitle,
} from '@/components/ui/dialog';
import { useInfiniteQuery } from '@tanstack/react-query';
import { getUserId } from '@/utils/userDetails';
import { fetchSystemAlerts } from '@/services/notifications/system-alerts';
import { ClearAllAlertsButton } from '@/components/common/notifications/ClearAllAlertsButton';
import { DismissAlertButton } from '@/components/common/notifications/DismissAlertButton';
import SuperAdminWidgetsRegion from './-components/SuperAdminWidgetsRegion';
import { YearReviewDashboardCard } from '@/routes/year-review/-components/YearReviewDashboardCard';
import { Separator } from '@/components/ui/separator';
import { ScrollArea } from '@/components/ui/scroll-area';
import { Skeleton } from '@/components/ui/skeleton';
import { type DisplaySettingsData, type DashboardWidgetId } from '@/types/display-settings';
import { getDisplaySettings, getDisplaySettingsFromCache } from '@/services/display-settings';
import { getCustomFieldSettings } from '@/services/custom-field-settings';

// Analytics Widgets
// import RealTimeActiveUsersWidget from './-components/analytics-widgets/RealTimeActiveUsersWidget';
// import CurrentlyActiveUsersWidget from './-components/analytics-widgets/CurrentlyActiveUsersWidget';
import DailyActivityTrendWidget from './-components/analytics-widgets/DailyActivityTrendWidget';

// Dashboard Widgets
import MyPendingActionsWidget from './-components/MyPendingActionsWidget';
import QuickActionsStrip from './-components/QuickActionsStrip';
import { AssistantLaunchBar } from '@/components/vacademy-assistant/AssistantLaunchBar';
import KpiBand from './-components/KpiBand';
import FinanceSummaryWidget from './-components/FinanceSummaryWidget';
import SubOrgOverviewWidget from './-components/SubOrgOverviewWidget';
import MentorshipStatsWidget from './-components/MentorshipStatsWidget';
import SubOrgSelfStatsWidget from './-components/SubOrgSelfStatsWidget';
import SubOrgGeographyWidget from './-components/SubOrgGeographyWidget';
import RevenueTrendsWidget from './-components/RevenueTrendsWidget';
import VLEInsightsWidget from './-components/VLEInsightsWidget';
import TopVlesWidget from './-components/TopVlesWidget';
import SubOrgSeatCoursesWidget from './-components/SubOrgSeatCoursesWidget';
import SubOrgActivityDuesWidget from './-components/SubOrgActivityDuesWidget';
import {
    isCallerSubOrgAdmin,
    getValidSelectedSubOrgId,
    getFacultyAccessData,
} from '@/lib/auth/facultyAccessUtils';
import RecentTransactionsWidget from './-components/RecentTransactionsWidget';
import FreshInstituteEmptyState from './-components/FreshInstituteEmptyState';
import TrackedWidget from './-components/TrackedWidget';
import ContinueTeachingWidget from './-components/ContinueTeachingWidget';
import { LmsConnectionHealthWidget } from './-components/LmsConnectionHealthWidget';
import { bundleForRoles } from './-config/dashboard-role-bundles';
import RoleTypeComponent from './-components/RoleTypeComponent';
import { LearnerTab } from './-components/LearnerTab';
import { SettingsTabs } from '../settings/-constants/terms';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';
import { hasEntitledSetupStep, welcomeTextKey } from './-config/dashboard-entitlements';
import { DashboardSwitch } from './-components/crm/DashboardSwitch';
import { CardLink } from '@/components/design-system/card-link';
import { Meter } from '@/components/design-system/meter';
import { PageHeader } from '@/components/design-system/page-header';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { formatDateTime, formatDate } from '@/lib/formatters';
import { cn } from '@/lib/utils';

// Define the lazy Route
export const Route = createLazyFileRoute('/dashboard/')({
    component: DashboardPage,
});

function DashboardPage() {
    const { t } = useTranslation('dashboardIndex');
    const navigate = useNavigate();
    const location = useLocation();
    const [isVoltSubdomain, setIsVoltSubdomain] = useState(false);
    const [showLearnerTab, setShowLearnerTab] = useState(false);
    const [showAllAlerts, setShowAllAlerts] = useState(false);
    const userId = getUserId();
    // Only feeds the "all alerts" dialog, so it waits until that dialog opens. Unread counts
    // (navbar bell, Pending Actions) come from the 5-item preview query, not this one.
    const infiniteAlerts = useInfiniteQuery({
        queryKey: ['SYSTEM_ALERTS_INFINITE', userId, 20] as const,
        queryFn: ({ pageParam = 0 }) =>
            fetchSystemAlerts({ userId, page: Number(pageParam) || 0, size: 20 }),
        getNextPageParam: (lastPage) => (lastPage.last ? undefined : lastPage.number + 1),
        initialPageParam: 0,
        staleTime: 30_000,
        enabled: showAllAlerts,
    });

    // Check if learner tab should be shown
    useEffect(() => {
        const urlParams = new URLSearchParams(window.location.search);
        const shouldShowLearnerTab = urlParams.get('showLearnerTab') === 'true';
        setShowLearnerTab(shouldShowLearnerTab);
    }, [location.search]);

    useEffect(() => {
        const subdomain =
            typeof window !== 'undefined' ? window.location.hostname.split('.')[0] : '';
        const isVolt = subdomain === 'volt';
        setIsVoltSubdomain(isVolt);

        if (!isVolt) return;

        const timer = setTimeout(() => {
            navigate({ to: '/study-library/volt' });
        }, 2500);

        return () => clearTimeout(timer);
    }, [navigate]);

    if (isVoltSubdomain) {
        return (
            <div className="flex h-screen w-screen flex-col items-center justify-center bg-slate-900 text-white">
                <motion.div
                    initial={{ opacity: 0, y: -40 }}
                    animate={{ opacity: 1, y: 0 }}
                    transition={{ duration: 0.8, ease: 'easeOut' }}
                    className="text-center"
                >
                    <Lightning size={80} className="mx-auto text-orange-400" />
                    <h1 className="mt-6 text-5xl font-semibold text-white">
                        {t('volt.title')}
                    </h1>
                    <p className="mt-2 text-lg text-slate-300">{t('volt.subtitle')}</p>
                </motion.div>
                <motion.p
                    initial={{ opacity: 0 }}
                    animate={{ opacity: 1 }}
                    transition={{ delay: 1, duration: 0.5 }}
                    className="absolute bottom-10 text-sm text-slate-300"
                >
                    {t('volt.redirecting')}
                </motion.p>
            </div>
        );
    }

    return (
        <LayoutContainer>
            <DashboardSwitch
                legacy={
                    <>
                        {/* Continue teaching — the lectures this teacher taught last, one
                            tap from Teach. Part of the LMS-style dashboard only: people
                            whose home is the CRM Dashboard get it on the LMS Dashboard
                            page instead. Renders nothing unless the teacher has used Teach. */}
                        <ContinueTeachingWidget instituteId={getCurrentInstituteId() || ''} />
                        <DashboardComponent onOpenAllAlerts={() => setShowAllAlerts(true)} />
                    </>
                }
            />
            <BaseDialog open={showAllAlerts} onOpenChange={setShowAllAlerts}>
                <BaseDialogContent className="max-w-lg p-0">
                    <div className="flex items-center justify-between gap-2 px-4 py-3">
                        <BaseDialogTitle className="text-title text-neutral-900">
                            {t('alertsDialog.title')}
                        </BaseDialogTitle>
                        <ClearAllAlertsButton
                            userId={userId}
                            hasAlerts={
                                !!infiniteAlerts.data?.pages?.flatMap((p) => p.content).length
                            }
                            className="!min-w-0 !px-1"
                            onCleared={() => setShowAllAlerts(false)}
                        />
                    </div>
                    <Separator />
                    <ScrollArea className="max-h-[70vh]"> {/* design-lint-ignore: viewport-relative popover scroll area, no dialog token fits (not a DialogContent) */}
                        <div className="px-4 py-3">
                            {infiniteAlerts.data?.pages?.flatMap((p) => p.content).length ? (
                                <div className="divide-y divide-neutral-100">
                                    {infiniteAlerts.data?.pages?.map((page) =>
                                        page.content.map((item) => (
                                            <div key={item.messageId} className="py-3 first:pt-0">
                                                <div className="flex items-start justify-between gap-2">
                                                    <div className="text-body font-semibold text-neutral-900">
                                                        {item.title}
                                                    </div>
                                                    <DismissAlertButton
                                                        userId={userId}
                                                        messageId={item.messageId}
                                                    />
                                                </div>
                                                <div className="mt-0.5 text-body text-neutral-700">
                                                    {item.content?.type === 'html' ? (
                                                        <div
                                                            className="prose prose-plain-tables prose-sm max-w-none"
                                                            dangerouslySetInnerHTML={{
                                                                __html: sanitizeRichHtml(
                                                                    item.content?.content
                                                                ),
                                                            }}
                                                        />
                                                    ) : (
                                                        <span>{item.content?.content}</span>
                                                    )}
                                                </div>
                                                <div className="mt-1 text-caption text-neutral-500">
                                                    {formatDateTime(item.createdAt)}
                                                </div>
                                            </div>
                                        ))
                                    )}
                                    {infiniteAlerts.hasNextPage && (
                                        <div className="flex justify-center pt-3">
                                            <MyButton
                                                buttonType="secondary"
                                                scale="small"
                                                disable={infiniteAlerts.isFetchingNextPage}
                                                onClick={() => infiniteAlerts.fetchNextPage()}
                                            >
                                                {infiniteAlerts.isFetchingNextPage
                                                    ? t('alertsDialog.loading')
                                                    : t('alertsDialog.loadMore')}
                                            </MyButton>
                                        </div>
                                    )}
                                </div>
                            ) : infiniteAlerts.isLoading ? (
                                <div className="space-y-2">
                                    {[...Array(6)].map((_, i) => (
                                        <div key={i} className="space-y-1">
                                            <Skeleton className="h-3 w-1/2" />
                                            <Skeleton className="h-3 w-5/6" />
                                            <Skeleton className="h-3 w-2/3" />
                                        </div>
                                    ))}
                                </div>
                            ) : (
                                <div className="py-8 text-center text-body text-neutral-500">
                                    {t('alertsDialog.empty')}
                                </div>
                            )}
                        </div>
                    </ScrollArea>
                </BaseDialogContent>
            </BaseDialog>
        </LayoutContainer>
    );
}

const COURSES_PATH = '/study-library/courses';

// My Courses Widget Component for Non-Admin Users
function MyCoursesWidget() {
    const { t } = useTranslation('dashboardIndex');
    const [courseCounts, setCourseCounts] = useState({
        authored: 0,
        inReview: 0,
        loading: true,
        error: false,
    });

    // Import the getMyCourses function
    const { getMyCourses } = useMemo(() => {
        return {
            getMyCourses: async () => {
                try {
                    const { getMyCourses } = await import(
                        '../study-library/courses/-services/approval-services'
                    );
                    // One row comes back per course, level and session, so a wide page is
                    // read and the courses in it are counted once each.
                    return await getMyCourses(0, 200);
                } catch (error) {
                    console.error('Failed to fetch courses:', error);
                    throw error;
                }
            },
        };
    }, []);

    // Fetch course data on component mount
    useEffect(() => {
        const fetchCourseData = async () => {
            try {
                setCourseCounts((prev) => ({ ...prev, loading: true, error: false }));
                const response = await getMyCourses();

                // Handle V2 paginated response - use totalElements for counts
                if (response && response.content) {
                    const courses = response.content;
                    const distinctCourses = (rows: any[]) =>
                        new Set(rows.map((row: any) => row.courseId ?? row.packageEntity?.id ?? row))
                            .size;
                    const totalAuthored = distinctCourses(courses);
                    const inReview = distinctCourses(
                        courses.filter((course: any) => course.courseStatus === 'IN_REVIEW')
                    );

                    setCourseCounts({
                        authored: totalAuthored,
                        inReview: inReview,
                        loading: false,
                        error: false,
                    });
                } else {
                    // Handle case where response might be null or undefined
                    setCourseCounts({
                        authored: 0,
                        inReview: 0,
                        loading: false,
                        error: false,
                    });
                }
            } catch (error) {
                console.error('Error fetching course data:', error);
                setCourseCounts((prev) => ({
                    ...prev,
                    loading: false,
                    error: true,
                }));
            }
        };

        fetchCourseData();
    }, [getMyCourses]);

    const count = (value: number) => (courseCounts.error ? null : value);

    return (
        <SectionCard
            title={t('myCourses.title')}
            description={t('myCourses.description')}
            actions={<CardLink href={COURSES_PATH}>{t('myCourses.viewAll')}</CardLink>}
            footer={
                courseCounts.error && (
                    <span className="text-danger-600">{t('myCourses.loadError')}</span>
                )
            }
            flush
        >
            <StatStrip columns={2} compact>
                <Stat
                    label={t('myCourses.authored')}
                    value={count(courseCounts.authored)}
                    loading={courseCounts.loading}
                    href={COURSES_PATH}
                />
                <Stat
                    label={t('myCourses.inReview')}
                    value={count(courseCounts.inReview)}
                    loading={courseCounts.loading}
                    href={COURSES_PATH}
                />
            </StatStrip>
        </SectionCard>
    );
}

/** One thing left to set up: what it is, the button that does it, and a way to wave it off. */
function SetupRow({
    title,
    description,
    action,
    dismissLabel,
    onDismiss,
}: {
    title: string;
    description: ReactNode;
    action: ReactNode;
    dismissLabel: string;
    onDismiss: () => void;
}) {
    return (
        <div className="flex flex-wrap items-center gap-x-6 gap-y-3 py-3 pe-2 ps-4 md:ps-5">
            <div className="min-w-0 flex-1 basis-56">
                <h2 className="text-body font-semibold text-neutral-900">{title}</h2>
                <div className="text-body text-neutral-600">{description}</div>
            </div>
            <div className="flex items-center gap-1">
                {action}
                <DismissButton label={dismissLabel} onClick={onDismiss} />
            </div>
        </div>
    );
}

function DismissButton({
    label,
    onClick,
    className,
}: {
    label: string;
    onClick: () => void;
    className?: string;
}) {
    return (
        <button
            type="button"
            aria-label={label}
            onClick={onClick}
            className={cn(
                'flex size-9 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-accent hover:text-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                className
            )}
        >
            <X size={16} />
        </button>
    );
}

// Known backend role enums -> terminology-aware display labels. Anything not
// in this map (custom roles) is title-cased by resolveDashboardRoleLabel
// ("COUNSELLOR" -> "Counsellor") rather than shown as a raw enum.
const ROLE_DISPLAY_LABEL: Record<string, () => string> = {
    ADMIN: () => getTerminology(RoleTerms.Admin, SystemTerms.Admin),
    TEACHER: () => getTerminology(RoleTerms.Teacher, SystemTerms.Teacher),
    'CONTENT CREATOR': () => getTerminology(RoleTerms.CourseCreator, SystemTerms.CourseCreator),
    'ASSESSMENT CREATOR': () =>
        getTerminology(RoleTerms.AssessmentCreator, SystemTerms.AssessmentCreator),
    EVALUATOR: () => getTerminology(RoleTerms.Evaluator, SystemTerms.Evaluator),
};

export function DashboardComponent({ onOpenAllAlerts }: { onOpenAllAlerts?: () => void }) {
    const { t } = useTranslation('dashboardIndex');
    const location = useLocation();
    const { getValue, setValue } = useLocalStorage<boolean>(IntroKey.dashboardWelcomeVideo, true);
    const profileCardDismissed = useLocalStorage<boolean>('dashboardProfileCardDismissed', false);
    const namingCardDismissed = useLocalStorage<boolean>('dashboardNamingCardDismissed', false);
    const aiCardDismissed = useLocalStorage<boolean>('dashboardAiCardDismissed', false);
    const { data: instituteDetails, isLoading: isInstituteLoading } =
        useSuspenseQuery(useInstituteQuery());
    const { data: adminDetails } = useSuspenseQuery(handleGetAdminDetails());
    const { showForInstitutes } = useInstituteDetailsStore();
    const subModules = getModuleFlags(instituteDetails?.sub_modules);
    const router = useRouter();

    // Role detection — roles in the CURRENT institute only. The token carries every
    // institute's roles; flattening them gave an ADMIN of institute A the admin dashboard
    // (and fee widgets) while working in institute B as a teacher or counsellor.
    const userRoles = useMemo(
        () => getRolesForCurrentInstitute(),
        // eslint-disable-next-line react-hooks/exhaustive-deps -- re-read on institute switch
        [instituteDetails?.id]
    );
    const isAdmin = userRoles.includes('ADMIN');
    // Sub-org admins also hold ADMIN on the parent institute, so the ADMIN role
    // alone can't distinguish them — the FSPSSM-derived faculty-access data is the
    // canonical fingerprint. Drives which sub-org card they see (own scope vs network).
    const isSubOrgAdmin = isCallerSubOrgAdmin();
    // The sub-org this admin belongs to — prefer the validated selected id, else
    // fall back to their first faculty-access sub-org (the selected id is cleared
    // on login, so it's often null for a freshly-logged-in sub-org admin).
    const callerSubOrgId =
        getValidSelectedSubOrgId() ?? getFacultyAccessData()?.subOrgs?.[0]?.subOrgId ?? null;

    // Non-blocking: each widget that depends on `data` handles its own
    // loading/empty state. Previously this was `useSuspenseQuery`, which
    // blocked the whole page on this single network call. Shared with the KPI band.
    const { data, isSuccess: isCountsLoaded } = useInstituteDashboardCounts(instituteDetails?.id);

    const roleBundle = useMemo(() => bundleForRoles(userRoles), [userRoles]);
    // Institute plan (MANAGED only — FULL_ENTITLEMENT, i.e. no filtering, otherwise).
    const entitlement = useEntitlement();
    // Only a SUCCESSFUL load with all-zero counts is a fresh institute. While loading (counts
    // still undefined) or after an error it is not — otherwise every admin saw the empty-state
    // flash and lost the KPI/finance rows whenever get-dashboard was slow or failed.
    // A plan with no LMS setup step (CRM-only) is never "fresh": it gets the normal
    // dashboard rather than an LMS checklist with the KPI/finance rows hidden.
    const isFreshTenant =
        isAdmin &&
        hasEntitledSetupStep(entitlement) &&
        isCountsLoaded &&
        !!data &&
        (data.student_count || 0) === 0 &&
        (data.batch_count || 0) === 0 &&
        (data.course_count || 0) === 0 &&
        (data.level_count || 0) === 0;
    const roleLabel = resolveDashboardRoleLabel(userRoles, ROLE_DISPLAY_LABEL);

    const [roleTypeCount, setRoleTypeCount] = useState({
        ADMIN: 0,
        'CONTENT CREATOR': 0,
        'ASSESSMENT CREATOR': 0,
        EVALUATOR: 0,
        TEACHER: 0,
    });
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();

    const [roleDisplay, setRoleDisplay] = useState<DisplaySettingsData | null>(null);
    useEffect(() => {
        const roleKey = getActiveRoleDisplaySettingsKey();
        const cached = getDisplaySettingsFromCache(roleKey);
        if (cached) {
            setRoleDisplay(cached);
        } else {
            getDisplaySettings(roleKey)
                .then(setRoleDisplay)
                .catch(() => setRoleDisplay(null));
        }
    }, []);

    const isWidgetVisible = (id: DashboardWidgetId): boolean => {
        if (!entitlement.isWidgetEntitled(id)) return false; // outside the plan (MANAGED)
        const vis = roleDisplay?.dashboard.widgets.find((w) => w.id === id)?.visible;
        return vis !== false; // default to true
    };

    /**
     * Strict variant of isWidgetVisible: hidden unless settings EXPLICITLY say visible.
     *
     * isWidgetVisible fails open (`vis !== false`), which is right for widgets that have always
     * shipped on — a settings-load failure shouldn't blank the dashboard. But an opt-in widget
     * must not switch itself on that way, and this one starts polling the customer's LMS the
     * moment it renders.
     */
    const isWidgetExplicitlyVisible = (id: DashboardWidgetId): boolean =>
        entitlement.isWidgetEntitled(id) &&
        roleDisplay?.dashboard.widgets.find((w) => w.id === id)?.visible === true;

    const orderOf = (id: DashboardWidgetId): number => {
        return roleDisplay?.dashboard.widgets.find((w) => w.id === id)?.order ?? 0;
    };

    const handleAICenterNavigation = () => {
        // Track AI Center access
        amplitudeEvents.useFeature('ai_center', { source: 'dashboard' });
        trackEvent('AI Center Accessed', {
            source: 'dashboard_navigation',
            timestamp: new Date().toISOString(),
        });

        router.navigate({
            to: '/ai-center',
        });
    };

    useEffect(() => {
        // Slightly more compact nav heading
        setNavHeading(t('page.title'));

        // Track dashboard page view
        trackPageView('Dashboard', {
            user_role: adminDetails?.roles?.join(',') || 'unknown',
            institute_id: instituteDetails?.id,
            timestamp: new Date().toISOString(),
        });

        amplitudeEvents.navigateToPage('dashboard');
    }, [setNavHeading, adminDetails?.roles, instituteDetails?.id, t]);

    useEffect(() => {
        if (location.pathname !== '/dashboard') {
            setValue(false);
        }
    }, [location.pathname, setValue]);

    // Warm custom-field-settings cache on dashboard mount (cache-respecting).
    // The service handles TTL internally; passing forceRefresh=true on every
    // dashboard load defeats the cache and silently fails for any user without
    // permission to read institute settings.
    useEffect(() => {
        getCustomFieldSettings().catch(() => {
            // Silently fail - don't block dashboard rendering
        });
    }, []);

    // Only block on the auth-identity query. Per-widget loading is handled
    // inside each widget so the page shell renders immediately.
    if (isInstituteLoading) return <DashboardLoader />;

    const hour = new Date().getHours();
    const greetingKey =
        hour < 12 ? 'greeting.morning' : hour < 17 ? 'greeting.afternoon' : 'greeting.evening';
    const firstName = greetingName(adminDetails?.full_name);

    return (
        <>
            <Helmet>
                <title>{t('page.title')}</title>
                <meta name="description" content={t('page.metaDescription')} />
            </Helmet>
            <PageHeader
                className="mb-4"
                title={
                    <Trans
                        t={t}
                        i18nKey={greetingKey}
                        values={{ name: firstName }}
                        components={{ strong: <span /> }}
                    />
                }
                description={
                    isAdmin
                        ? t('subtitle.admin', {
                              instituteName:
                                  instituteDetails?.institute_name ||
                                  t('subtitle.adminFallbackInstitute'),
                          })
                        : t('subtitle.nonAdmin')
                }
                actions={
                    <span className="hidden text-body text-neutral-500 sm:inline">
                        {roleLabel ?? t('header.roleFallback')} ·{' '}
                        {formatDate(new Date(), { weekday: 'long', year: undefined, month: 'long' })}
                    </span>
                }
            />
            {isWidgetVisible('assistantLaunchBar') && <AssistantLaunchBar />}
            {/* Familiar shortcuts remain one click away below the assistant. */}
            {roleBundle.showQuickActions && isWidgetVisible('quickActions') && (
                <TrackedWidget widgetId="quickActions">
                    <div className="mt-4">
                        <QuickActionsStrip roles={userRoles} />
                    </div>
                </TrackedWidget>
            )}
            {/* The welcome line invites setting up the admin dashboard: for admins only. */}
            {getValue() && isAdmin && (
                <>
                    <p className="mt-4 text-body text-neutral-600">
                        {t(welcomeTextKey(entitlement))}
                    </p>
                    {/* {!showForInstitutes([HOLISTIC_INSTITUTE_ID, SSDC_INSTITUTE_ID]) && (
                        <iframe
                            className="m-auto mt-4 h-[35vh] w-full rounded-lg md:h-[60vh] md:w-[65%]" // design-lint-ignore: dead code (commented out), viewport-relative video sizing
                            src="https://www.youtube.com/embed/s2z1xbCWwRE?si=cgJvdMCJ8xg32lZ7"
                            title="YouTube video player"
                            allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
                            allowFullScreen
                        />
                    )} */}
                </>
            )}
            {/* Main content */}
            <div className="mt-5 flex w-full flex-col gap-4">
                {/* The institute's year in review. Renders nothing for an institute without one;
                    branch admins are refused by the backend, so they do not ask. */}
                {isAdmin && !isSubOrgAdmin && <YearReviewDashboardCard />}
                {/* LMS connection health — first, and full-bleed. A broken LMS connection
                    silently breaks enrolment for every course wired to it, so it outranks
                    anything else on the page. Direct child of this w-full flex column, so it
                    spans the screen rather than sharing a row. Self-hides when nothing was
                    actually probed, and ships hidden by default. */}
                {isWidgetExplicitlyVisible('lmsConnectionHealth') && (
                    <TrackedWidget widgetId="lmsConnectionHealth">
                        <LmsConnectionHealthWidget instituteId={instituteDetails?.id || ''} />
                    </TrackedWidget>
                )}
                {/* Super-admin-managed widgets (onboarding tracker / info cards) — additive, renders
                    nothing when none are configured. Role filtering is enforced server-side. */}
                <TrackedWidget widgetId="superAdminWidgets">
                    <SuperAdminWidgetsRegion />
                </TrackedWidget>
                {/* Pending Actions - role-shaped inbox of work-to-do */}
                {isWidgetVisible('pendingActions') && (
                    <TrackedWidget widgetId="pendingActions">
                        <MyPendingActionsWidget
                            instituteId={instituteDetails?.id || ''}
                            userId={getUserId() || ''}
                            isAdmin={isAdmin}
                            onOpenAllAlerts={onOpenAllAlerts}
                        />
                    </TrackedWidget>
                )}
                {roleBundle.showKpiBand && isWidgetVisible('kpiBand') && !isFreshTenant && (
                    <TrackedWidget widgetId="kpiBand">
                        <KpiBand instituteId={instituteDetails?.id || ''} roles={userRoles} />
                    </TrackedWidget>
                )}
                {/* Finance row - snapshot + recent transactions side-by-side for admin */}
                {isAdmin && !isFreshTenant && (
                    <div className="grid gap-4 lg:grid-cols-2">
                        {roleBundle.showFinanceSummary && isWidgetVisible('financeSummary') && (
                            <TrackedWidget widgetId="financeSummary">
                                <FinanceSummaryWidget instituteId={instituteDetails?.id || ''} />
                            </TrackedWidget>
                        )}
                        {isWidgetVisible('recentTransactions') && (
                            <TrackedWidget widgetId="recentTransactions">
                                <RecentTransactionsWidget
                                    instituteId={instituteDetails?.id || ''}
                                />
                            </TrackedWidget>
                        )}
                    </div>
                )}
                {/* Institute-wide amount collected with a 3d/7d/24d/All time filter.
                    Parent admin only (sub-org admins get their own scoped version below);
                    toggle id: revenueTrends. */}
                {isAdmin && !isSubOrgAdmin && !isFreshTenant && isWidgetVisible('revenueTrends') && (
                    <TrackedWidget widgetId="revenueTrends">
                        <RevenueTrendsWidget />
                    </TrackedWidget>
                )}
                {/* Sub-org (VLE) NETWORK snapshot — for the PARENT admin. Hidden for sub-org
                    admins (they'd otherwise see the whole parent network, wrong scope); they
                    get their own scoped card below instead. Per-role toggle:
                    Settings → Display Settings → Dashboard Widgets (id: subOrgOverview);
                    the widget itself also hides for institutes with no sub-orgs. */}
                {!isFreshTenant && !isSubOrgAdmin && isWidgetVisible('subOrgOverview') && (
                    <TrackedWidget widgetId="subOrgOverview">
                        <SubOrgOverviewWidget />
                    </TrackedWidget>
                )}
                {/* Where the parent institute's sub-orgs are located (state/city/pincode).
                    Parent admin only; self-hides when there are no sub-orgs. Toggle id:
                    subOrgGeography. */}
                {!isFreshTenant && !isSubOrgAdmin && isWidgetVisible('subOrgGeography') && (
                    <TrackedWidget widgetId="subOrgGeography">
                        <SubOrgGeographyWidget />
                    </TrackedWidget>
                )}
                {/* VLE network analytics (plans/seats/growth) — parent admin. Toggle id: vleAnalytics. */}
                {!isFreshTenant && !isSubOrgAdmin && isWidgetVisible('vleAnalytics') && (
                    <TrackedWidget widgetId="vleAnalytics">
                        <VLEInsightsWidget />
                    </TrackedWidget>
                )}
                {/* Top VLEs by seats used — parent admin. Toggle id: topVles. */}
                {!isFreshTenant && !isSubOrgAdmin && isWidgetVisible('topVles') && (
                    <TrackedWidget widgetId="topVles">
                        <TopVlesWidget />
                    </TrackedWidget>
                )}
                {/* Sub-org admin's OWN stats (learners / seats / courses / outstanding),
                    scoped to the sub-org they're in. Only ever for a sub-org admin; toggle
                    id: subOrgSelfStats. */}
                {!isFreshTenant && isSubOrgAdmin && isWidgetVisible('subOrgSelfStats') && (
                    <TrackedWidget widgetId="subOrgSelfStats">
                        <SubOrgSelfStatsWidget />
                    </TrackedWidget>
                )}
                {/* Sub-org admin's OWN amount collected with a 3d/7d/24d/All time filter,
                    scoped to their sub-org. Only for a sub-org admin; toggle id:
                    subOrgRevenueTrends. */}
                {!isFreshTenant && isSubOrgAdmin && callerSubOrgId && isWidgetVisible('subOrgRevenueTrends') && (
                    <TrackedWidget widgetId="subOrgRevenueTrends">
                        <RevenueTrendsWidget
                            subOrgId={callerSubOrgId}
                            title={t('revenueTrends.subOrgTitle')}
                        />
                    </TrackedWidget>
                )}
                {/* Sub-org admin: seat utilization + course catalogue. Toggle id: subOrgSeatCourses. */}
                {!isFreshTenant && isSubOrgAdmin && callerSubOrgId && isWidgetVisible('subOrgSeatCourses') && (
                    <TrackedWidget widgetId="subOrgSeatCourses">
                        <SubOrgSeatCoursesWidget />
                    </TrackedWidget>
                )}
                {/* Sub-org admin: recent enrollments + plan/dues. Toggle id: subOrgActivityDues. */}
                {!isFreshTenant && isSubOrgAdmin && callerSubOrgId && isWidgetVisible('subOrgActivityDues') && (
                    <TrackedWidget widgetId="subOrgActivityDues">
                        <SubOrgActivityDuesWidget />
                    </TrackedWidget>
                )}
                {/* My Courses Widget - Only for Non-Admin Users */}
                {!isAdmin && isWidgetVisible('myCourses') && <MyCoursesWidget />}
                {isAdmin && isWidgetVisible('mentorshipStats') && <MentorshipStatsWidget />}
                {/* Unresolved Doubts Widget */}
                {(subModules.lms || subModules.assess) &&
                    !showForInstitutes([HOLISTIC_INSTITUTE_ID]) &&
                    isWidgetVisible('unresolvedDoubts') && (
                        <UnresolvedDoubtsWidget instituteId={instituteDetails?.id || ''} />
                    )}
                {/* Daily engagement: batches with no tasks in the next 7 days. Teachers see
                    their own batches only. Toggle id: engagementPlanning. */}
                {subModules.lms && !isFreshTenant && isWidgetVisible('engagementPlanning') && (
                    <TrackedWidget widgetId="engagementPlanning">
                        <EngagementPlanningWidget mine={!isAdmin} />
                    </TrackedWidget>
                )}
                {/* Admin Only Widgets */}
                {isAdmin && (
                    <>
                        {isFreshTenant ? (
                            <TrackedWidget widgetId="freshInstituteEmptyState">
                                <FreshInstituteEmptyState
                                    studentCount={data?.student_count || 0}
                                    batchCount={data?.batch_count || 0}
                                    courseCount={data?.course_count || 0}
                                    levelCount={data?.level_count || 0}
                                    profileCompletionPercentage={
                                        data?.profile_completion_percentage || 0
                                    }
                                />
                            </TrackedWidget>
                        ) : (
                            (() => {
                                const profileCompletion = data?.profile_completion_percentage || 0;
                                const showProfileSection =
                                    !profileCardDismissed.getValue() && profileCompletion < 100;
                                const showNamingSection =
                                    !namingCardDismissed.getValue() &&
                                    !showForInstitutes([HOLISTIC_INSTITUTE_ID]);
                                if (!showProfileSection && !showNamingSection) return null;
                                return (
                                    <div className="divide-y divide-neutral-200 rounded-xl border border-neutral-200 bg-card">
                                        {showProfileSection && (
                                            <SetupRow
                                                title={t('profileCard.title')}
                                                description={
                                                    <span className="flex items-center gap-3">
                                                        <Meter
                                                            value={profileCompletion}
                                                            className="w-40 shrink"
                                                        />
                                                        {t('profileCard.percentComplete', {
                                                            percent: profileCompletion,
                                                        })}
                                                    </span>
                                                }
                                                action={
                                                    <EditDashboardProfileComponent isEdit={false} />
                                                }
                                                dismissLabel={t('profileCard.dismissAriaLabel')}
                                                onDismiss={() => profileCardDismissed.setValue(true)}
                                            />
                                        )}
                                        {showNamingSection && (
                                            <SetupRow
                                                title={t('namingCard.title')}
                                                description={t('namingCard.description')}
                                                action={
                                                    <MyButton
                                                        type="button"
                                                        scale="medium"
                                                        buttonType="secondary"
                                                        onClick={() =>
                                                            navigate({
                                                                to: '/settings',
                                                                search: {
                                                                    selectedTab:
                                                                        SettingsTabs.Naming,
                                                                },
                                                            })
                                                        }
                                                    >
                                                        {t('namingCard.button')}
                                                    </MyButton>
                                                }
                                                dismissLabel={t('namingCard.dismissAriaLabel')}
                                                onDismiss={() => namingCardDismissed.setValue(true)}
                                            />
                                        )}
                                    </div>
                                );
                            })()
                        )}

                        {/* Analytics Widgets - Admin Only */}
                        {!showForInstitutes([HOLISTIC_INSTITUTE_ID]) && (
                            <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                                {[
                                    {
                                        id: 'recentNotifications' as const,
                                        node: (
                                            <RecentNotificationsWidget onSeeAll={onOpenAllAlerts} />
                                        ),
                                    },
                                    // {
                                    //     id: 'realTimeActiveUsers' as const,
                                    //     node: (
                                    //         <RealTimeActiveUsersWidget
                                    //             instituteId={instituteDetails?.id || ''}
                                    //         />
                                    //     ),
                                    // },
                                    // {
                                    //     id: 'currentlyActiveUsers' as const,
                                    //     node: (
                                    //         <CurrentlyActiveUsersWidget
                                    //             instituteId={instituteDetails?.id || ''}
                                    //         />
                                    //     ),
                                    // },
                                    {
                                        id: 'dailyActivityTrend' as const,
                                        node: (
                                            <DailyActivityTrendWidget
                                                instituteId={instituteDetails?.id || ''}
                                            />
                                        ),
                                    },
                                ]
                                    .filter((w) => isWidgetVisible(w.id))
                                    .sort((a, b) => orderOf(a.id) - orderOf(b.id))
                                    .map((w, i) => (
                                        <div key={i}>{w.node}</div>
                                    ))}
                            </div>
                        )}
                    </>
                )}
                <div
                    className={cn('flex flex-col gap-4', !subModules.assess && 'lg:flex-row')}
                >
                    <div
                        className={cn(
                            'flex flex-1 flex-col gap-4',
                            subModules.assess && 'md:flex-row'
                        )}
                    >
                        {isWidgetVisible('roleTypeUsers') && (
                            <SectionCard
                                title={t('roleTypeCard.title')}
                                actions={
                                    <RoleTypeComponent setRoleTypeCount={setRoleTypeCount} />
                                }
                                className="flex-1"
                                flush
                            >
                                <StatStrip columns={5} compact>
                                    <Stat
                                        label={getTerminology(RoleTerms.Admin, SystemTerms.Admin)}
                                        value={roleTypeCount.ADMIN}
                                    />
                                    <Stat
                                        label={getTerminology(
                                            RoleTerms.CourseCreator,
                                            SystemTerms.CourseCreator
                                        )}
                                        value={roleTypeCount['CONTENT CREATOR']}
                                    />
                                    <Stat
                                        label={getTerminology(
                                            RoleTerms.AssessmentCreator,
                                            SystemTerms.AssessmentCreator
                                        )}
                                        value={roleTypeCount['ASSESSMENT CREATOR']}
                                    />
                                    <Stat
                                        label={getTerminology(
                                            RoleTerms.Teacher,
                                            SystemTerms.Teacher
                                        )}
                                        value={roleTypeCount.TEACHER}
                                    />
                                    <Stat
                                        label={getTerminology(
                                            RoleTerms.Evaluator,
                                            SystemTerms.Evaluator
                                        )}
                                        value={roleTypeCount.EVALUATOR}
                                    />
                                </StatStrip>
                            </SectionCard>
                        )}
                    </div>
                    <div className="flex flex-1 flex-col gap-4 md:flex-row">
                        {isWidgetVisible('liveClasses') && (
                            <LiveClassesWidget instituteId={instituteDetails?.id || ''} />
                        )}
                    </div>
                </div>
                {/* AI Features Card - Demoted to bottom, dismissible */}
                {isWidgetVisible('aiFeaturesCard') && !aiCardDismissed.getValue() && (
                    <div className="relative rounded-xl border border-neutral-200 bg-card">
                        <button
                            type="button"
                            onClick={handleAICenterNavigation}
                            className="flex w-full flex-col gap-3 rounded-xl py-4 pe-14 ps-4 text-start transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring md:ps-5"
                        >
                            <span>
                                <span className="block text-title text-neutral-900">
                                    {t('aiCard.title')}
                                </span>
                                <span className="block text-body text-neutral-600">
                                    {t('aiCard.description')}
                                </span>
                            </span>
                            <span className="flex flex-wrap gap-2">
                                {[
                                    t('aiCard.features.pdf'),
                                    t('aiCard.features.lectureAudio'),
                                    t('aiCard.features.sortTopicWise'),
                                    t('aiCard.features.image'),
                                    t('aiCard.features.lectureFeedback'),
                                    t('aiCard.features.planLecture'),
                                ].map((feature) => (
                                    <span
                                        key={feature}
                                        className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                                    >
                                        {feature}
                                    </span>
                                ))}
                            </span>
                        </button>
                        <DismissButton
                            label={t('aiCard.dismissAriaLabel')}
                            onClick={() => aiCardDismissed.setValue(true)}
                            className="absolute end-2 top-2"
                        />
                    </div>
                )}
            </div>
        </>
    );
}

export default DashboardPage;
