import { sanitizeRichHtml } from '@/lib/sanitize-html';
import {
    getActiveRoleDisplaySettingsKey,
    getRolesForCurrentInstitute,
} from '@/lib/auth/instituteUtils';
import { SidebarTrigger, useSidebar } from '@/components/ui/sidebar';
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import {
    BellSimple,
    CaretDown,
    List,
    SquaresFour,
    AndroidLogo,
    AppleLogo,
    WindowsLogo,
    Desktop,
    ChalkboardTeacher,
    Student,
    ArrowLeft,
    Buildings,
    EnvelopeSimple,
    Globe,
    MapTrifold,
    PencilSimple,
    Phone,
    UserCircle,
} from '@phosphor-icons/react';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { isSameTitle, usePageTitleStore } from '@/stores/layout-container/usePageTitleStore';
import { useSidebarStore } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-utils/global-states';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { endLoginOnServer, removeCookiesAndLogout } from '@/lib/auth/sessionUtility';
import { useNavigate } from '@tanstack/react-router';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import useInstituteLogoStore from '../sidebar/institutelogo-global-zustand';
import { getDisplaySettingsFromCache } from '@/services/display-settings';
import { ADMIN_DISPLAY_SETTINGS_KEY, TEACHER_DISPLAY_SETTINGS_KEY } from '@/types/display-settings';
import { useStudyLibraryStore } from '@/stores/study-library/use-study-library-store';
import { useModulesWithChaptersStore } from '@/stores/study-library/use-modules-with-chapters-store';
import { usePDFStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/temp-pdf-store';
import { useSelectedSessionStore } from '@/stores/study-library/selected-session-store';
import { useContentStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/chapter-sidebar-store';
import { SidebarSimple } from '@phosphor-icons/react';
import { Sheet, SheetContent, SheetTitle, SheetTrigger } from '@/components/ui/sheet';
import { useSuspenseQuery, useQueryClient, useQuery } from '@tanstack/react-query';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { Separator } from '@/components/ui/separator';
import EditDashboardProfileComponent from '@/routes/dashboard/-components/EditDashboardProfileComponent';
import AdminProfile from '@/routes/dashboard/-components/AdminProfile';
import SignInSecuritySection from '@/routes/dashboard/-components/SignInSecuritySection';
import { SecondStepPauseCard } from '@/routes/dashboard/-components/SecondStepStaffTools';
import { SupportSignInsCard } from '@/routes/dashboard/-components/SupportSignInsCard';
import { Avatar, AvatarFallback, AvatarImage } from '@/components/ui/avatar';
import { handleGetAdminDetails } from '@/services/student-list-section/getAdminDetails';
import useAdminLogoStore from '../sidebar/admin-logo-zustand';
import { useFileUpload } from '@/hooks/use-file-upload';
import { SSOSwitcher } from '../../auth/SSOSwitcher';
import {
    InstituteSwitcherDialog,
    InstituteSwitcherMenuSection,
    useCanSwitchInstitute,
} from '../../auth/InstituteSwitcher';
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog';
import { useInfiniteQuery } from '@tanstack/react-query';
import { getUserId, getUserName } from '@/utils/userDetails';
import {
    getSystemAlertsQuery,
    stripHtml,
    fetchSystemAlerts,
    markSystemAlertsAsRead,
    formatAlertTimestamp,
} from '@/services/notifications/system-alerts';
import { ScrollArea } from '@/components/ui/scroll-area';
import { Skeleton } from '@/components/ui/skeleton';
import type { PagedResponse, SystemAlertItem } from '@/services/notifications/system-alerts';
import { useSystemAlertToasts } from '@/components/common/notifications/useSystemAlertToasts';
import { getDefaultAdminDisplaySettings } from '@/constants/display-settings/admin-defaults';
import { getDefaultTeacherDisplaySettings } from '@/constants/display-settings/teacher-defaults';
import { MyButton } from '@/components/design-system/button';
import { ClearAllAlertsButton } from '@/components/common/notifications/ClearAllAlertsButton';
import { releasePushDevice } from '@/hooks/usePushNotifications';
import { PushDeviceRow } from '@/components/common/notifications/PushDeviceRow';
import { DismissAlertButton } from '@/components/common/notifications/DismissAlertButton';
import AccountDetailsEdit from '@/routes/dashboard/-components/AccountDetailsEdit';
import { useIsMobile } from '@/hooks/use-mobile';
import { cn } from '@/lib/utils';
import { useCompactMode } from '@/hooks/use-compact-mode';
import { useAiCreditsQuery } from '@/services/ai-credits/get-ai-credits';
import { AiCreditsPanel } from '@/components/common/ai-credits/AiCreditsPanel';
import {
    hasFacultyAssignedPermission,
    getEffectiveInstituteLogoFileId,
    getEffectiveInstituteName,
    getSelectedSubOrgId,
    getSelectedSubOrgLinkageType,
} from '@/lib/auth/facultyAccessUtils';
import { getSubOrgInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { LanguageDropdown } from '@/components/common/localization/language-dropdown';
import { useLanguageStore } from '@/stores/localization/useLanguageStore';
import { getEnabledLocales } from '@/services/language-settings';
import { dueLabel, useDueFollowupReminders } from '@/components/shared/leads/followup-reminders';
import { useFollowUpFeatures } from '@/components/shared/leads/follow-up-fields';
import { Alarm } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { PageAskButton } from '@/components/vacademy-assistant/PageAskButton';
import { StatusPill } from '@/components/design-system/status-chips';
import { useAssistDockVisible } from '@/components/assist-dock/visibility';
import { TopBarSearch } from '../sidebar/top-bar-search';

/** Every icon in the top bar has one size, one grey and one hover. */
const TOP_ICON =
    'relative flex size-9 shrink-0 items-center justify-center rounded-md text-neutral-600 outline-none transition-colors hover:bg-neutral-200/60 hover:text-neutral-900 focus-visible:ring-2 focus-visible:ring-ring data-[state=open]:bg-neutral-200/60 data-[state=open]:text-neutral-900';
/** A small text action beside a heading in a menu. */
const MENU_LINK = 'text-caption font-medium text-primary-500 hover:underline';
/** One app in the apps menu. */
const APP_TILE =
    'flex flex-col items-center justify-center gap-1 rounded-md px-1 py-2 text-center text-2xs text-neutral-600 transition-colors hover:bg-accent hover:text-neutral-900';
/** A line of the profile menu that opens a panel. */
const PROFILE_LINE =
    'w-full rounded-md px-2 py-1.5 text-start text-body text-neutral-800 outline-none transition-colors hover:bg-accent focus-visible:bg-accent';
/** The profile and institute panels: white cards on the desk colour. */
const DETAILS_PANEL = 'pt-safe-6 max-h-screen overflow-y-auto bg-desk p-4 md:p-8';

export function Navbar({ showMobileBackButton }: { showMobileBackButton?: boolean }) {
    const queryClient = useQueryClient();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const { data: adminDetails } = useSuspenseQuery(handleGetAdminDetails());
    const { resetStore } = useInstituteDetailsStore();
    const { resetStudyLibraryStore } = useStudyLibraryStore();
    const { resetInstituteLogo } = useInstituteLogoStore();
    const { resetModulesWithChaptersStore } = useModulesWithChaptersStore();
    const { resetPdfStore } = usePDFStore();
    const { resetSelectedSessionStore } = useSelectedSessionStore();
    const { resetChapterSidebarStore } = useContentStore();
    const navigate = useNavigate();
    const [isOpen, setIsOpen] = useState(false);
    const navHeading = useNavHeadingStore((s) => s.navHeading);
    const pageTitle = usePageTitleStore((s) => s.pageTitle);
    const pageTitleInView = usePageTitleStore((s) => s.pageTitleInView);
    const titleRepeats = usePageTitleStore((s) => s.titleRepeats);
    const setTitleRepeats = usePageTitleStore((s) => s.setTitleRepeats);
    const headingRef = useRef<HTMLDivElement>(null);
    // Words only. A heading that holds a back arrow or a link stays, whatever the page shows.
    const [headingIsText, setHeadingIsText] = useState(true);
    // The heading can be any node, so compare what it reads as with the page's own title.
    useLayoutEffect(() => {
        setTitleRepeats(isSameTitle(headingRef.current?.textContent, pageTitle));
        setHeadingIsText(!headingRef.current?.querySelector('a, button'));
    }, [navHeading, pageTitle, setTitleRepeats]);
    const { sidebarOpen, setSidebarOpen } = useSidebarStore();
    const { instituteLogo, setInstituteLogo } = useInstituteLogoStore();
    const { getPublicUrl } = useFileUpload();
    const { adminLogo, setAdminLogo, resetAdminLogo } = useAdminLogoStore();
    // Roles in the institute being viewed — not every institute in the token. An ADMIN
    // elsewhere who is a STUDENT here must get this institute's chrome (and vice versa).
    const roles = getRolesForCurrentInstitute();
    const userId = getUserId();
    const [showEditAccountDetails, setShowEditAccountDetails] = useState(false);
    // Institute switcher: offered only with ≥2 admin-eligible institutes in the token.
    const canSwitchInstitute = useCanSwitchInstitute();
    const [showInstituteSwitcher, setShowInstituteSwitcher] = useState(false);
    const isMobile = useIsMobile();
    const { setOpenMobile } = useSidebar();
    const { isCompact } = useCompactMode();
    // The sheet has a second rounded corner where the desk shows again beside the dock.
    const dockVisible = useAssistDockVisible();

    // Subscribe to language changes so the navbar (a persistent, always-mounted
    // chrome component) re-renders immediately when the language switcher
    // changes locale, rather than waiting for some unrelated state update.
    const { t } = useTranslation('navbar');

    // Effective display settings (cached or defaults) for permission gating
    const isAdminRoleForDS = roles.includes('ADMIN');
    const roleKeyForDS = getActiveRoleDisplaySettingsKey();
    const cachedDS = getDisplaySettingsFromCache(roleKeyForDS);
    // Only the permission flags and `ui` are read from this fallback, and neither
    // depends on the sidebar labels the getters resolve through i18n — so the
    // role is the whole dependency. Memoized because the navbar is always
    // mounted and building the defaults walks every sidebar entry.
    const defaultDS = useMemo(
        () =>
            isAdminRoleForDS
                ? getDefaultAdminDisplaySettings()
                : getDefaultTeacherDisplaySettings(),
        [isAdminRoleForDS]
    );
    const effectiveDS = cachedDS || defaultDS;
    const canViewProfile = effectiveDS.permissions.canViewProfileDetails;
    const canEditProfile = effectiveDS.permissions.canEditProfileDetails;
    const canViewInstitute = effectiveDS.permissions.canViewInstituteDetails;
    const canEditInstitute = effectiveDS.permissions.canEditInstituteDetails;

    // Alerts: last 5. Polled while the tab is visible so a job finishing in
    // the background (a bulk AI check, say) reaches the bell - and a toast -
    // without a page change.
    const { data: alertsList, isLoading: isAlertsLoading } = useSuspenseQuery<
        PagedResponse<SystemAlertItem>
    >({ ...getSystemAlertsQuery(userId, 5), refetchInterval: 60_000 });
    useSystemAlertToasts(alertsList?.content);

    const [showAllDialog, setShowAllDialog] = useState(false);
    // Alerts: full list (infinite) — only once the "see all" dialog is open. The bell's
    // unread badge reads the 5-item query above, not this one.
    const infiniteAlerts = useInfiniteQuery<PagedResponse<SystemAlertItem>>({
        queryKey: ['SYSTEM_ALERTS_INFINITE', userId, 20] as const,
        queryFn: ({ pageParam = 0 }) =>
            fetchSystemAlerts({ userId, page: Number(pageParam) || 0, size: 20 }),
        getNextPageParam: (lastPage) => (lastPage.last ? undefined : lastPage.number + 1),
        initialPageParam: 0,
        staleTime: 30_000,
        enabled: showAllDialog,
    });

    const showAiCredits = effectiveDS.ui?.showAiCredits !== false;
    const { data: aiCredits, isError: isCreditsError } = useAiCreditsQuery(showAiCredits);

    // Language switcher: only when the institute offers more than one locale
    // (single-language institutes — all existing ones — see no change).
    const currentLocale = useLanguageStore((state) => state.locale);
    const showLanguageSwitcher = getEnabledLocales(currentLocale).length > 1;

    const unreadCount = useMemo(() => {
        return alertsList?.content?.reduce((acc, item) => acc + (item.isRead ? 0 : 1), 0) || 0;
    }, [alertsList]);

    // Due/overdue follow-ups (own only) — surfaced above the alerts and
    // counted in the bell badge so a due follow-up is impossible to miss.
    const { due: dueFollowups } = useDueFollowupReminders();
    const { overdueByDate } = useFollowUpFeatures();
    const bellCount = unreadCount + dueFollowups.length;

    const markVisibleAlertsAsRead = async () => {
        if (!userId) return;
        const unreadIds =
            alertsList?.content
                ?.filter((item) => !item.isRead)
                .map((item) => item.messageId)
                .filter(Boolean) || [];
        if (!unreadIds.length) return;

        const unreadIdSet = new Set(unreadIds);
        const markPagedItemsRead = (page: PagedResponse<SystemAlertItem> | undefined) =>
            page
                ? {
                      ...page,
                      content: page.content.map((item) =>
                          unreadIdSet.has(item.messageId) ? { ...item, isRead: true } : item
                      ),
                  }
                : page;

        queryClient.setQueriesData<PagedResponse<SystemAlertItem>>(
            { queryKey: ['SYSTEM_ALERTS', userId] },
            (old) => markPagedItemsRead(old) ?? old
        );
        queryClient.setQueriesData<{
            pages: PagedResponse<SystemAlertItem>[];
            pageParams: unknown[];
        }>({ queryKey: ['SYSTEM_ALERTS_INFINITE', userId] }, (old) =>
            old
                ? {
                      ...old,
                      pages: old.pages.map(
                          (p) => markPagedItemsRead(p) as PagedResponse<SystemAlertItem>
                      ),
                  }
                : old
        );

        await markSystemAlertsAsRead(unreadIds, userId);
    };

    const handleNotificationsOpenChange = (open: boolean) => {
        if (open) {
            void markVisibleAlertsAsRead();
        }
    };

    const handleLogout = async (event: React.MouseEvent<HTMLDivElement, MouseEvent>) => {
        event.preventDefault(); // Prevents dropdown from closing immediately

        // Clear all React Query cache to prevent data persistence between users
        queryClient.clear();

        // Reset all Zustand stores
        resetStore();
        resetStudyLibraryStore();
        resetModulesWithChaptersStore();
        resetInstituteLogo();
        resetAdminLogo();
        resetPdfStore();
        resetSelectedSessionStore();
        resetChapterSidebarStore();

        await releasePushDevice();
        endLoginOnServer();
        removeCookiesAndLogout(); // Ensure logout completes
        navigate({
            to: '/login',
        });
    };

    useEffect(() => {
        const timer = setTimeout(() => {
            const fetchPublicUrl = async () => {
                if (adminDetails?.profile_pic_file_id) {
                    const publicUrl = await getPublicUrl(adminDetails?.profile_pic_file_id);
                    setAdminLogo(publicUrl || '');
                }
            };

            fetchPublicUrl();
        }, 300); // Adjust the debounce time as needed

        return () => clearTimeout(timer); // Cleanup the timeout on component unmount
    }, [adminDetails?.profile_pic_file_id, getPublicUrl, setAdminLogo]);

    // Match layout logic: main sidebar visibility is determined by display settings
    const hasFacultyPermission = hasFacultyAssignedPermission(instituteDetails?.id);
    const showSidebarFromDS = cachedDS?.ui?.showSidebar !== false;
    const showMainSidebar = showSidebarFromDS;

    // For faculty users with selected sub-org: fetch sub-org institute details (suborgId = institute ID of sub-org)
    const selectedSubOrgId = getSelectedSubOrgId();
    const { data: subOrgInstituteDetails } = useQuery({
        ...getSubOrgInstituteQuery(selectedSubOrgId ?? null),
        enabled: !showMainSidebar && !!hasFacultyPermission && !!selectedSubOrgId,
    });

    // When sidebar is hidden, set institute logo: from sub-org details API if available, else from main/suborg mapping
    useEffect(() => {
        if (!showMainSidebar) {
            const logoId = subOrgInstituteDetails?.institute_logo_file_id
                ? subOrgInstituteDetails.institute_logo_file_id
                : getEffectiveInstituteLogoFileId(
                      instituteDetails?.institute_logo_file_id ?? undefined
                  );
            if (logoId && typeof logoId === 'string') {
                getPublicUrl(logoId).then((url) => {
                    setInstituteLogo(url || '');
                });
            } else {
                setInstituteLogo('');
            }
        }
    }, [
        showMainSidebar,
        subOrgInstituteDetails?.institute_logo_file_id,
        instituteDetails?.institute_logo_file_id,
        instituteDetails?.id,
        getPublicUrl,
        setInstituteLogo,
    ]);

    // Effective institute name: from sub-org details API when faculty with selected sub-org, else main institute
    const effectiveInstituteName = subOrgInstituteDetails?.institute_name
        ? subOrgInstituteDetails.institute_name
        : getEffectiveInstituteName(instituteDetails?.institute_name) ??
          instituteDetails?.institute_name;

    const isPartnershipLinkage = getSelectedSubOrgLinkageType() === 'PARTNERSHIP';
    const [mainInstituteLogoUrl, setMainInstituteLogoUrl] = useState<string>('');

    // When PARTNERSHIP, resolve main (original) institute logo for "Powered by" line
    useEffect(() => {
        if (isPartnershipLinkage && instituteDetails?.institute_logo_file_id) {
            getPublicUrl(instituteDetails.institute_logo_file_id).then((url) => {
                setMainInstituteLogoUrl(url || '');
            });
        } else {
            setMainInstituteLogoUrl('');
        }
    }, [isPartnershipLinkage, instituteDetails?.institute_logo_file_id, getPublicUrl]);

    const {
        playStoreAppLink,
        appStoreAppLink,
        windowsAppLink,
        macAppLink,
        learnerPortalUrl,
        instructorPortalUrl,
    } = instituteDetails || {};

    const showAppsIcon = [
        playStoreAppLink,
        appStoreAppLink,
        windowsAppLink,
        macAppLink,
        learnerPortalUrl,
        instructorPortalUrl,
    ].some((link) => {
        return !!link;
    });

    const ensureProtocol = (url: string | null | undefined) => {
        if (!url) return undefined;
        if (url.startsWith('http://') || url.startsWith('https://')) return url;
        return `https://${url}`;
    };

    const finalInstructorPortalUrl = ensureProtocol(instructorPortalUrl);
    const finalLearnerPortalUrl = ensureProtocol(learnerPortalUrl);

    return (
        <header
            className={cn(
                'top-safe-native sticky top-0 z-50 flex flex-col border-b border-neutral-200 bg-background md:border-b-0 md:bg-desk',
                isCompact ? 'h-12' : 'h-14 md:h-[72px]' // design-lint-ignore: other pages subtract this height
            )}
        >
            <div className="flex min-h-0 flex-1 items-center justify-between gap-2 px-3 md:gap-4 md:px-4">
                <div className="flex min-w-0 flex-1 items-center gap-1 md:gap-2">
                    {/* Mobile back button */}
                    {isMobile && showMobileBackButton && (
                        <button
                            onClick={() => window.history.back()}
                            className={TOP_ICON}
                            aria-label={t('aria.goBack')}
                        >
                            <ArrowLeft className="size-5" />
                        </button>
                    )}

                    {/* Mobile hamburger menu */}
                    {isMobile && showMainSidebar && (
                        <button
                            onClick={() => setOpenMobile(true)}
                            className={TOP_ICON}
                            aria-label={t('aria.openMenu')}
                        >
                            <List className="size-5" />
                        </button>
                    )}

                    {/* Institute logo and name when sidebar is hidden (e.g. faculty users or display setting) */}
                    {!showMainSidebar && (
                        <div className="flex min-w-0 shrink flex-col justify-center gap-0.5">
                            <div className="flex min-w-0 shrink items-center gap-2">
                                {instituteLogo ? (
                                    <div
                                        className={cn(
                                            'flex shrink-0 items-center justify-center overflow-hidden rounded',
                                            isCompact ? 'h-9 w-9' : 'h-10 w-10 md:h-12 md:w-12'
                                        )}
                                    >
                                        <img
                                            src={instituteLogo}
                                            alt={t('profile.logo')}
                                            className="h-full w-full object-contain"
                                        />
                                    </div>
                                ) : null}
                                {effectiveInstituteName ? (
                                    <span
                                        className={cn(
                                            'line-clamp-2 min-w-0 max-w-56 break-words text-body font-semibold leading-tight text-neutral-900',
                                            isCompact && 'max-w-36'
                                        )}
                                        title={effectiveInstituteName as string}
                                    >
                                        {effectiveInstituteName as string}
                                    </span>
                                ) : null}
                            </div>
                            {isPartnershipLinkage && instituteDetails?.institute_name && (
                                <div
                                    className={cn(
                                        'flex items-center gap-1.5 text-neutral-500',
                                        instituteLogo && (isCompact ? 'ms-9' : 'ms-12')
                                    )}
                                >
                                    <span className="whitespace-nowrap text-2xs text-neutral-500">
                                        {t('poweredBy')}
                                    </span>
                                    {mainInstituteLogoUrl ? (
                                        <div className="flex shrink-0 items-center justify-center overflow-hidden rounded">
                                            <img
                                                src={mainInstituteLogoUrl}
                                                alt={instituteDetails.institute_name}
                                                className="h-5 w-auto max-w-20 object-contain"
                                                aria-hidden
                                            />
                                        </div>
                                    ) : (
                                        <span className="max-w-36 truncate text-2xs font-semibold text-neutral-700">
                                            {instituteDetails.institute_name}
                                        </span>
                                    )}
                                </div>
                            )}
                        </div>
                    )}

                    {/* Desktop sidebar trigger */}
                    {!isMobile && showMainSidebar && (
                        <SidebarTrigger
                            className={TOP_ICON}
                            onClick={() => setSidebarOpen(!sidebarOpen)}
                        >
                            <SidebarSimple className="size-5 rtl:-scale-x-100" />
                        </SidebarTrigger>
                    )}

                    {/* The page's title. It waits while the page's own large title (PageHeader) is in
                    view, and comes in once that has scrolled away. */}
                    <div
                        ref={headingRef}
                        className={cn(
                            'min-w-0 truncate text-title text-neutral-900 transition-opacity duration-150 motion-reduce:transition-none',
                            pageTitleInView &&
                                (titleRepeats || headingIsText) &&
                                'invisible opacity-0'
                        )}
                    >
                        {navHeading}
                    </div>
                </div>

                {/* Search pages, learners, leads, courses… or ask the assistant (⌘K, "/") */}
                <div className="hidden min-w-0 flex-1 justify-center lg:flex">
                    <div className="w-full max-w-xl">
                        <TopBarSearch variant="bar" compact={isCompact} />
                    </div>
                </div>

                <div className="flex shrink-0 items-center gap-1 text-neutral-600">
                    {/* The assistant, on every page; with this page's questions where it has some */}
                    <PageAskButton compact={isCompact} />
                    {/* Phones and tablets: search button (the bar does not fit beside the sidebar) */}
                    <div className="lg:hidden">
                        <TopBarSearch variant="icon" />
                    </div>
                    {/* Language switcher (multi-language institutes only) */}
                    {showLanguageSwitcher && <LanguageDropdown className="relative" />}
                    {/* AI Credits */}
                    {showAiCredits && aiCredits && !isCreditsError && <AiCreditsPanel />}
                    {/* Apps Menu */}
                    {showAppsIcon && (
                        <DropdownMenu>
                            <DropdownMenuTrigger
                                className={TOP_ICON}
                                aria-label={t('aria.openApps')}
                            >
                                <SquaresFour className="size-5" />
                            </DropdownMenuTrigger>
                            <DropdownMenuContent align="end" className="w-64 p-2">
                                {finalInstructorPortalUrl && (
                                    <div className="mb-2">
                                        <div className="mb-1 px-2 text-caption font-medium text-neutral-500">
                                            {t('appsMenu.instructorSection')}
                                        </div>
                                        <div className="grid grid-cols-4 gap-2 px-2 py-1">
                                            <a
                                                href={finalInstructorPortalUrl}
                                                target="_blank"
                                                rel="noopener noreferrer"
                                                className={APP_TILE}
                                                title={t('appsMenu.instructorPortal')}
                                            >
                                                <ChalkboardTeacher className="size-6 text-neutral-700" />
                                                <span>{t('appsMenu.portal')}</span>
                                            </a>
                                        </div>
                                    </div>
                                )}

                                {(finalLearnerPortalUrl ||
                                    playStoreAppLink ||
                                    appStoreAppLink ||
                                    windowsAppLink ||
                                    macAppLink) && (
                                    <div>
                                        {finalInstructorPortalUrl && <Separator className="my-1" />}
                                        <div className="my-1 px-2 text-caption font-medium text-neutral-500">
                                            {t('appsMenu.learnerSection')}
                                        </div>
                                        <div className="grid grid-cols-4 gap-2 px-2 py-1">
                                            {finalLearnerPortalUrl && (
                                                <a
                                                    href={finalLearnerPortalUrl}
                                                    target="_blank"
                                                    rel="noopener noreferrer"
                                                    className={APP_TILE}
                                                    title={t('appsMenu.learnerPortal')}
                                                >
                                                    <Student className="size-6 text-neutral-700" />
                                                    <span>{t('appsMenu.portal')}</span>
                                                </a>
                                            )}
                                            {playStoreAppLink && (
                                                <a
                                                    href={playStoreAppLink}
                                                    target="_blank"
                                                    rel="noopener noreferrer"
                                                    className={APP_TILE}
                                                    title={t('appsMenu.googlePlayStore')}
                                                >
                                                    <AndroidLogo className="size-6 text-neutral-700" />
                                                    <span>{t('appsMenu.android')}</span>
                                                </a>
                                            )}
                                            {appStoreAppLink && (
                                                <a
                                                    href={appStoreAppLink}
                                                    target="_blank"
                                                    rel="noopener noreferrer"
                                                    className={APP_TILE}
                                                    title={t('appsMenu.appStore')}
                                                >
                                                    <AppleLogo className="size-6 text-neutral-700" />
                                                    <span>{t('appsMenu.ios')}</span>
                                                </a>
                                            )}
                                            {windowsAppLink && (
                                                <a
                                                    href={windowsAppLink}
                                                    target="_blank"
                                                    rel="noopener noreferrer"
                                                    className={APP_TILE}
                                                    title={t('appsMenu.windowsApp')}
                                                >
                                                    <WindowsLogo className="size-6 text-neutral-700" />
                                                    <span>{t('appsMenu.windows')}</span>
                                                </a>
                                            )}
                                            {macAppLink && (
                                                <a
                                                    href={macAppLink}
                                                    target="_blank"
                                                    rel="noopener noreferrer"
                                                    className={APP_TILE}
                                                    title={t('appsMenu.macApp')}
                                                >
                                                    <Desktop className="size-6 text-neutral-700" />
                                                    <span>{t('appsMenu.mac')}</span>
                                                </a>
                                            )}
                                        </div>
                                    </div>
                                )}
                            </DropdownMenuContent>
                        </DropdownMenu>
                    )}

                    {/* Notifications */}
                    <DropdownMenu onOpenChange={handleNotificationsOpenChange}>
                        <DropdownMenuTrigger
                            className={TOP_ICON}
                            aria-label={t('aria.openNotifications')}
                        >
                            <BellSimple className="size-5" />
                            {!!bellCount && (
                                <span className="absolute end-0.5 top-0.5 inline-flex h-4 min-w-4 items-center justify-center rounded-full bg-danger-500 px-1 text-2xs font-semibold leading-none text-white ring-2 ring-background md:ring-desk">
                                    {bellCount}
                                </span>
                            )}
                        </DropdownMenuTrigger>
                        <DropdownMenuContent align="end" className="w-80 p-0 sm:w-96">
                            {/* Due follow-up reminders — pinned above the alerts. */}
                            {dueFollowups.length > 0 && (
                                <>
                                    <div className="flex items-center justify-between rounded-t-lg bg-warning-50 px-4 py-2.5">
                                        <span className="flex items-center gap-1.5 text-body font-semibold text-warning-700">
                                            <Alarm size={16} />
                                            {t('notifications.followUpsDue', {
                                                count: dueFollowups.length,
                                            })}
                                        </span>
                                        <button
                                            className={MENU_LINK}
                                            onClick={() =>
                                                navigate({ to: '/audience-manager/follow-ups' })
                                            }
                                        >
                                            {t('notifications.viewAll')}
                                        </button>
                                    </div>
                                    <div className="max-h-40 overflow-y-auto p-2">
                                        {dueFollowups.slice(0, 4).map((f) => {
                                            const due = dueLabel(f.schedule_time, overdueByDate);
                                            return (
                                                <button
                                                    key={f.id}
                                                    className="flex w-full items-center justify-between gap-2 rounded-md p-2 text-start hover:bg-accent"
                                                    onClick={() =>
                                                        navigate({
                                                            to: '/audience-manager/follow-ups',
                                                        })
                                                    }
                                                >
                                                    <span className="min-w-0">
                                                        <span className="block truncate text-body font-medium text-neutral-900">
                                                            {f.lead_name ?? t('notifications.lead')}
                                                        </span>
                                                        {f.lead_mobile && (
                                                            <span className="block text-caption text-neutral-500">
                                                                {f.lead_mobile}
                                                            </span>
                                                        )}
                                                    </span>
                                                    <StatusPill
                                                        tone={
                                                            due.tone === 'overdue'
                                                                ? 'danger'
                                                                : 'warning'
                                                        }
                                                    >
                                                        {due.text}
                                                    </StatusPill>
                                                </button>
                                            );
                                        })}
                                        {dueFollowups.length > 4 && (
                                            <p className="p-1 text-center text-caption text-neutral-500">
                                                {t('notifications.moreDue', {
                                                    count: dueFollowups.length - 4,
                                                })}
                                            </p>
                                        )}
                                    </div>
                                    <Separator />
                                </>
                            )}
                            <div className="flex items-center justify-between px-4 py-2.5">
                                <span className="text-body font-semibold text-neutral-900">
                                    {t('notifications.systemAlerts')}
                                </span>
                                <div className="flex items-center gap-2">
                                    <ClearAllAlertsButton
                                        userId={userId}
                                        hasAlerts={!!alertsList?.content?.length}
                                        className="!min-w-0 !px-1"
                                    />
                                    <button
                                        className={MENU_LINK}
                                        onClick={() => setShowAllDialog(true)}
                                    >
                                        {t('notifications.seeAll')}
                                    </button>
                                </div>
                            </div>
                            <Separator />
                            <div className="max-h-80 overflow-y-auto p-2">
                                {isAlertsLoading ? (
                                    <div className="space-y-2">
                                        {[...Array(5)].map((_, i) => (
                                            <div key={i} className="space-y-1">
                                                <Skeleton className="h-3 w-3/4" />
                                                <Skeleton className="h-3 w-full" />
                                            </div>
                                        ))}
                                    </div>
                                ) : alertsList?.content?.length ? (
                                    alertsList.content.map((item: SystemAlertItem) => {
                                        const sentAt = item.deliveredAt || item.createdAt;
                                        const status = (item.status || '').toUpperCase();
                                        const isDelivered = status === 'DELIVERED';
                                        const isFailed = status === 'FAILED';
                                        return (
                                            <div
                                                key={item.messageId}
                                                className="rounded-md p-2 hover:bg-accent"
                                            >
                                                <div className="flex items-start justify-between gap-2">
                                                    <div className="text-body font-medium text-neutral-900">
                                                        {item.title}
                                                    </div>
                                                    <div className="flex shrink-0 items-center gap-1">
                                                        {!!status && !isDelivered && (
                                                            <StatusPill
                                                                tone={
                                                                    isFailed ? 'danger' : 'neutral'
                                                                }
                                                                className="capitalize"
                                                            >
                                                                {status.toLowerCase()}
                                                            </StatusPill>
                                                        )}
                                                        <DismissAlertButton
                                                            userId={userId}
                                                            messageId={item.messageId}
                                                        />
                                                    </div>
                                                </div>
                                                <div className="line-clamp-2 text-caption text-neutral-600">
                                                    {item.content?.type === 'html'
                                                        ? stripHtml(item.content?.content)
                                                        : item.content?.content}
                                                </div>
                                                <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-0.5 text-2xs text-neutral-500">
                                                    <span>
                                                        {t('notifications.sentBy', {
                                                            name:
                                                                item.createdByName ||
                                                                t('notifications.system'),
                                                        })}
                                                    </span>
                                                    <span aria-hidden>·</span>
                                                    <span>{formatAlertTimestamp(sentAt)}</span>
                                                </div>
                                            </div>
                                        );
                                    })
                                ) : (
                                    <div className="px-3 py-6 text-center text-body text-neutral-500">
                                        {t('notifications.noAlerts')}
                                    </div>
                                )}
                            </div>
                            <PushDeviceRow onlyWhenUseful className="border-t px-4 py-3" />
                            <Separator />
                            <div className="flex justify-center p-2">
                                <button
                                    className={MENU_LINK}
                                    onClick={() => setShowAllDialog(true)}
                                >
                                    {t('notifications.seeAllNotifications')}
                                </button>
                            </div>
                        </DropdownMenuContent>
                    </DropdownMenu>

                    {/* See all dialog */}
                    <Dialog open={showAllDialog} onOpenChange={setShowAllDialog}>
                        <DialogContent className="w-dialog-md max-w-none p-0">
                            <div className="flex items-center justify-between gap-2 py-4 pe-14 ps-5">
                                <DialogTitle>{t('notifications.systemAlerts')}</DialogTitle>
                                <ClearAllAlertsButton
                                    userId={userId}
                                    hasAlerts={
                                        !!infiniteAlerts.data?.pages?.flatMap((p) => p.content)
                                            .length
                                    }
                                    className="!min-w-0 !px-1"
                                    onCleared={() => setShowAllDialog(false)}
                                />
                            </div>
                            <Separator />
                            <ScrollArea className="max-h-[70vh]">
                                <div className="p-4">
                                    {infiniteAlerts.data?.pages?.flatMap((p) => p.content)
                                        .length ? (
                                        <div className="space-y-3">
                                            {infiniteAlerts.data?.pages?.map((page) =>
                                                page.content.map((item: SystemAlertItem) => {
                                                    const sentAt =
                                                        item.deliveredAt || item.createdAt;
                                                    const status = (
                                                        item.status || ''
                                                    ).toUpperCase();
                                                    const isDelivered = status === 'DELIVERED';
                                                    const isFailed = status === 'FAILED';
                                                    return (
                                                        <div
                                                            key={item.messageId}
                                                            className="rounded-lg border border-neutral-200 bg-card p-4"
                                                        >
                                                            <div className="flex items-start justify-between gap-3">
                                                                <div className="min-w-0">
                                                                    <div className="truncate text-body font-semibold text-neutral-900">
                                                                        {item.title}
                                                                    </div>
                                                                    <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-caption text-neutral-500">
                                                                        <span>
                                                                            {t(
                                                                                'notifications.sentBy',
                                                                                {
                                                                                    name:
                                                                                        item.createdByName ||
                                                                                        t(
                                                                                            'notifications.system'
                                                                                        ),
                                                                                }
                                                                            )}
                                                                        </span>
                                                                        <span aria-hidden>·</span>
                                                                        <span>
                                                                            {formatAlertTimestamp(
                                                                                sentAt
                                                                            )}
                                                                        </span>
                                                                    </div>
                                                                </div>
                                                                <div className="flex shrink-0 items-center gap-1.5">
                                                                    {!!status && (
                                                                        <StatusPill
                                                                            tone={
                                                                                isDelivered
                                                                                    ? 'success'
                                                                                    : isFailed
                                                                                      ? 'danger'
                                                                                      : 'neutral'
                                                                            }
                                                                            className="capitalize"
                                                                        >
                                                                            {status.toLowerCase()}
                                                                        </StatusPill>
                                                                    )}
                                                                    <DismissAlertButton
                                                                        userId={userId}
                                                                        messageId={item.messageId}
                                                                    />
                                                                </div>
                                                            </div>
                                                            <div className="mt-3 text-body text-neutral-800">
                                                                {item.content?.type === 'html' ? (
                                                                    <div
                                                                        className="prose prose-plain-tables prose-sm max-w-none"
                                                                        dangerouslySetInnerHTML={{
                                                                            __html: sanitizeRichHtml(
                                                                                item.content
                                                                                    ?.content
                                                                            ),
                                                                        }}
                                                                    />
                                                                ) : (
                                                                    <span>
                                                                        {item.content?.content}
                                                                    </span>
                                                                )}
                                                            </div>
                                                        </div>
                                                    );
                                                })
                                            )}
                                            {/* Load more */}
                                            {infiniteAlerts.hasNextPage && (
                                                <div className="flex justify-center pt-2">
                                                    <MyButton
                                                        buttonType="secondary"
                                                        scale="small"
                                                        disable={infiniteAlerts.isFetchingNextPage}
                                                        onClick={() =>
                                                            infiniteAlerts.fetchNextPage()
                                                        }
                                                    >
                                                        {infiniteAlerts.isFetchingNextPage
                                                            ? t('notifications.loading')
                                                            : t('notifications.loadMore')}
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
                                        <div className="py-10 text-center text-body text-neutral-500">
                                            {t('notifications.noAlertsFound')}
                                        </div>
                                    )}
                                </div>
                            </ScrollArea>
                        </DialogContent>
                    </Dialog>

                    {/* Header button is desktop-only — on mobile the same action lives
                    inside the profile dropdown (see SSOSwitcher variant="dropdown" below)
                    so the cramped mobile header doesn't have to fit a 5th item. */}
                    {roles.includes('STUDENT') && (
                        <SSOSwitcher variant="button" className="hidden sm:block" />
                    )}

                    {/* User profile dropdown */}
                    <div className="flex items-center gap-1">
                        <DropdownMenu open={isOpen} onOpenChange={setIsOpen}>
                            <DropdownMenuTrigger
                                className="ms-1 flex h-9 items-center gap-1.5 rounded-full p-0.5 outline-none transition-colors hover:bg-neutral-200/60 focus-visible:ring-2 focus-visible:ring-ring md:pe-2"
                                aria-label={t('aria.openProfileMenu')}
                            >
                                {adminLogo !== '' ? (
                                    <img
                                        src={adminLogo}
                                        alt={t('profile.logo')}
                                        className="size-8 rounded-full object-cover"
                                    />
                                ) : (
                                    // Initials fallback so the dropdown trigger always has a visible
                                    // affordance — without this, mobile users with no profile pic
                                    // saw nothing tappable and couldn't reach Logout / Switch to Learner.
                                    <div className="flex size-8 shrink-0 items-center justify-center rounded-full bg-primary-solid text-body font-semibold text-primary-foreground">
                                        {(adminDetails?.full_name || getUserName() || '?')
                                            .trim()
                                            .charAt(0)
                                            .toUpperCase()}
                                    </div>
                                )}
                                <CaretDown
                                    aria-hidden
                                    className={cn(
                                        'hidden size-3 transition-transform md:block',
                                        isOpen && 'rotate-180'
                                    )}
                                />
                            </DropdownMenuTrigger>
                            <DropdownMenuContent
                                align="end"
                                className="flex min-w-56 flex-col items-start"
                            >
                                <InstituteSwitcherMenuSection
                                    instituteName={instituteDetails?.institute_name}
                                    logoFileId={instituteDetails?.institute_logo_file_id}
                                    canSwitch={canSwitchInstitute}
                                    onSwitchClick={() => {
                                        setIsOpen(false);
                                        // Open after the menu has closed so its focus return
                                        // doesn't fight the dialog's focus trap.
                                        setTimeout(() => setShowInstituteSwitcher(true), 0);
                                    }}
                                />
                                {canViewProfile && (
                                    <Sheet>
                                        <SheetTrigger className={PROFILE_LINE}>
                                            {t('profile.viewProfileDetails')}
                                        </SheetTrigger>
                                        <SheetContent
                                            className={cn(
                                                DETAILS_PANEL,
                                                isMobile
                                                    ? '!w-full !min-w-full'
                                                    : 'w-full sm:max-w-xl'
                                            )}
                                        >
                                            <SheetTitle>{t('profile.profileDetails')}</SheetTitle>
                                            <div className="mt-6 flex flex-col gap-4">
                                                <div className="flex flex-col items-center gap-4 rounded-xl border border-neutral-200 bg-card p-6 text-center">
                                                    <Avatar className="size-24">
                                                        {adminLogo !== '' && (
                                                            <AvatarImage
                                                                src={adminLogo}
                                                                alt={t('profile.logo')}
                                                                className="object-cover"
                                                            />
                                                        )}
                                                        <AvatarFallback className="bg-primary-solid text-h2 text-primary-foreground">
                                                            {getInitials(adminDetails?.full_name)}
                                                        </AvatarFallback>
                                                    </Avatar>
                                                    <div className="flex flex-col items-center gap-2">
                                                        <h2 className="break-words text-h3 text-neutral-900">
                                                            {adminDetails?.full_name}
                                                        </h2>
                                                        {adminDetails.roles?.length ? (
                                                            <div
                                                                className="flex flex-wrap items-center justify-center gap-2"
                                                                aria-label={t('profile.roleType')}
                                                            >
                                                                {adminDetails.roles.map(
                                                                    (role, idx) => (
                                                                        <StatusPill
                                                                            key={idx}
                                                                            tone="brand"
                                                                        >
                                                                            {role.role_name}
                                                                        </StatusPill>
                                                                    )
                                                                )}
                                                            </div>
                                                        ) : null}
                                                    </div>
                                                    {canEditProfile ? (
                                                        <AdminProfile adminDetails={adminDetails} />
                                                    ) : null}
                                                </div>
                                                <section className="flex flex-col gap-4 rounded-xl border border-neutral-200 bg-card p-4">
                                                    <div className="flex flex-wrap items-center justify-between gap-2">
                                                        <h3 className="flex items-center gap-2 text-title text-neutral-900">
                                                            {t('profile.accountInformation')}
                                                        </h3>
                                                        <MyButton
                                                            buttonType="secondary"
                                                            scale="small"
                                                            onClick={() => {
                                                                setShowEditAccountDetails(true);
                                                            }}
                                                        >
                                                            <PencilSimple className="size-3.5" />
                                                            {t('profile.editDetails')}
                                                        </MyButton>
                                                    </div>
                                                    <ProfileDetailRow
                                                        icon={<UserCircle className="size-5" />}
                                                        label={t('profile.usernameLabel')}
                                                        value={getUserName()}
                                                        emptyText={t('profile.notProvided')}
                                                    />
                                                </section>
                                                <section className="flex flex-col gap-4 rounded-xl border border-neutral-200 bg-card p-4">
                                                    <h3 className="flex items-center gap-2 text-title text-neutral-900">
                                                        {t('profile.contactInformation')}
                                                    </h3>
                                                    <ProfileDetailRow
                                                        icon={<EnvelopeSimple className="size-5" />}
                                                        label={t('profile.emailLabel')}
                                                        value={adminDetails?.email}
                                                        emptyText={t('profile.notProvided')}
                                                    />
                                                    <ProfileDetailRow
                                                        icon={<Phone className="size-5" />}
                                                        label={t('profile.mobileLabel')}
                                                        value={
                                                            adminDetails?.mobile_number
                                                                ? `+${adminDetails.mobile_number}`
                                                                : ''
                                                        }
                                                        emptyText={t('profile.notProvided')}
                                                    />
                                                </section>
                                                <SignInSecuritySection />
                                            </div>
                                        </SheetContent>
                                    </Sheet>
                                )}
                                {canViewInstitute && (
                                    <Sheet>
                                        <SheetTrigger className={PROFILE_LINE}>
                                            {t('institute.viewInstituteDetails')}
                                        </SheetTrigger>
                                        <SheetContent
                                            className={cn(
                                                DETAILS_PANEL,
                                                isMobile
                                                    ? '!w-full !min-w-full'
                                                    : 'w-full sm:max-w-xl'
                                            )}
                                        >
                                            <SheetTitle>
                                                {t('institute.instituteDetails')}
                                            </SheetTitle>
                                            <div className="mt-6 flex flex-col gap-4">
                                                <div className="flex flex-col items-center gap-4 rounded-xl border border-neutral-200 bg-card p-6 text-center">
                                                    <div className="flex size-28 items-center justify-center overflow-hidden rounded-xl border border-neutral-200 bg-card p-2 md:size-32">
                                                        {instituteLogo !== '' ? (
                                                            <img
                                                                src={instituteLogo}
                                                                alt={t('profile.logo')}
                                                                className="size-full object-contain"
                                                            />
                                                        ) : (
                                                            <Buildings className="size-12 text-neutral-300" />
                                                        )}
                                                    </div>
                                                    <div className="flex flex-col items-center gap-2">
                                                        <h2 className="break-words text-h3 text-neutral-900">
                                                            {instituteDetails?.institute_name}
                                                        </h2>
                                                        {instituteDetails?.type ? (
                                                            <StatusPill tone="brand">
                                                                {instituteDetails.type}
                                                            </StatusPill>
                                                        ) : null}
                                                    </div>
                                                    {canEditInstitute ? (
                                                        <EditDashboardProfileComponent
                                                            isEdit={true}
                                                        />
                                                    ) : null}
                                                </div>
                                                <section className="flex flex-col gap-4 rounded-xl border border-neutral-200 bg-card p-4">
                                                    <h3 className="flex items-center gap-2 text-title text-neutral-900">
                                                        {t('institute.contactInformation')}
                                                    </h3>
                                                    <ProfileDetailRow
                                                        icon={<EnvelopeSimple className="size-5" />}
                                                        label={t('institute.emailLabel')}
                                                        value={instituteDetails?.email}
                                                        emptyText={t('profile.notProvided')}
                                                    />
                                                    <ProfileDetailRow
                                                        icon={<Phone className="size-5" />}
                                                        label={t('institute.mobileLabel')}
                                                        value={
                                                            instituteDetails?.phone
                                                                ? `+${instituteDetails.phone}`
                                                                : ''
                                                        }
                                                        emptyText={t('profile.notProvided')}
                                                    />
                                                    <ProfileDetailRow
                                                        icon={<Globe className="size-5" />}
                                                        label={t('institute.websiteLabel')}
                                                        value={instituteDetails?.website_url}
                                                        emptyText={t('profile.notProvided')}
                                                    />
                                                </section>
                                                <section className="flex flex-col gap-4 rounded-xl border border-neutral-200 bg-card p-4">
                                                    <h3 className="flex items-center gap-2 text-title text-neutral-900">
                                                        {t('institute.locationDetails')}
                                                    </h3>
                                                    <ProfileDetailRow
                                                        icon={<MapTrifold className="size-5" />}
                                                        label={t('institute.addressLabel')}
                                                        value={instituteDetails?.address}
                                                        emptyText={t('profile.notProvided')}
                                                    />
                                                    <div className="grid grid-cols-2 gap-4 border-t border-neutral-100 pt-4">
                                                        <InstituteDetailCell
                                                            label={t('institute.cityLabel')}
                                                            value={instituteDetails?.city}
                                                            emptyText={t('profile.notProvided')}
                                                        />
                                                        <InstituteDetailCell
                                                            label={t('institute.stateLabel')}
                                                            value={instituteDetails?.state}
                                                            emptyText={t('profile.notProvided')}
                                                        />
                                                        <InstituteDetailCell
                                                            label={t('institute.countryLabel')}
                                                            value={instituteDetails?.country}
                                                            emptyText={t('profile.notProvided')}
                                                        />
                                                        <InstituteDetailCell
                                                            label={t('institute.pincodeLabel')}
                                                            value={instituteDetails?.pin_code}
                                                            emptyText={t('profile.notProvided')}
                                                        />
                                                    </div>
                                                </section>
                                                <SecondStepPauseCard
                                                    instituteId={instituteDetails?.id}
                                                />
                                                <SupportSignInsCard
                                                    instituteId={instituteDetails?.id}
                                                />
                                            </div>
                                        </SheetContent>
                                    </Sheet>
                                )}
                                {roles.includes('STUDENT') && (
                                    <DropdownMenuItem className="w-full cursor-pointer">
                                        <SSOSwitcher variant="dropdown" />
                                    </DropdownMenuItem>
                                )}
                                <DropdownMenuItem
                                    onClick={handleLogout}
                                    className="w-full cursor-pointer"
                                >
                                    {t('logout')}
                                </DropdownMenuItem>
                            </DropdownMenuContent>
                        </DropdownMenu>
                    </div>
                </div>
                {showEditAccountDetails && (
                    <AccountDetailsEdit
                        open={showEditAccountDetails}
                        setOpen={setShowEditAccountDetails}
                    />
                )}
                {canSwitchInstitute && (
                    <InstituteSwitcherDialog
                        open={showInstituteSwitcher}
                        onOpenChange={setShowInstituteSwitcher}
                    />
                )}
            </div>
            {/* The rounded top edge of the page's white sheet. It is part of the top bar so the
                corner stays still while the page scrolls under it. */}
            <div aria-hidden className={cn('hidden shrink-0 md:block', isCompact ? 'h-2' : 'h-3')}>
                <div
                    className={cn(
                        'h-full rounded-ss-2xl border-s border-t border-neutral-200 bg-background',
                        dockVisible && 'rounded-se-2xl border-e'
                    )}
                />
            </div>
        </header>
    );
}

function getInitials(name?: string | null) {
    const parts = (name ?? '').trim().split(/\s+/).filter(Boolean);
    if (!parts.length) return '?';
    return parts
        .slice(0, 2)
        .map((part) => part.charAt(0).toUpperCase())
        .join('');
}

function ProfileDetailRow({
    icon,
    label,
    value,
    emptyText,
}: {
    icon: React.ReactNode;
    label: string;
    value?: string | null;
    emptyText: string;
}) {
    return (
        <div className="flex items-start gap-3">
            <span className="mt-0.5 shrink-0 text-neutral-500">{icon}</span>
            <div className="flex min-w-0 flex-col">
                <span className="text-caption text-neutral-500">{label}</span>
                {value ? (
                    <span className="break-all text-body font-medium text-neutral-900">
                        {value}
                    </span>
                ) : (
                    <span className="text-body text-neutral-500">{emptyText}</span>
                )}
            </div>
        </div>
    );
}

function InstituteDetailCell({
    label,
    value,
    emptyText,
}: {
    label: string;
    value?: string | null;
    emptyText: string;
}) {
    return (
        <div className="flex min-w-0 flex-col">
            <span className="text-caption text-neutral-500">{label}</span>
            {value ? (
                <span className="break-words text-body font-medium text-neutral-900">{value}</span>
            ) : (
                <span className="text-body text-neutral-500">{emptyText}</span>
            )}
        </div>
    );
}
