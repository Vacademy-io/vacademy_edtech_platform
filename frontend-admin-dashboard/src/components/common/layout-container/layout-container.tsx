import { MySidebar } from './sidebar/mySidebar';
import { useSidebar } from '@/components/ui/sidebar';
import { Navbar } from './top-navbar.tsx/navbar';
import { cn } from '@/lib/utils';
import * as React from 'react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { InternalSideBar } from './internal-sidebar/internalSideBar';
import { StudentSidebarProvider } from '@/routes/manage-students/students-list/-providers/student-sidebar-provider';
import { InternalSidebarComponent } from './internal-sidebar/internalSidebarComponent';
import { getDisplaySettingsFromCache } from '@/services/display-settings';
import { getActiveRoleDisplaySettingsKey } from '@/lib/auth/instituteUtils';
import { useAssistDockVisible } from '@/components/assist-dock/visibility';
import { useAssistDock } from '@/components/assist-dock/store';
import {
    PUSH_MIN_VIEWPORT,
    clampPanelWidth,
    useViewportWidth,
} from '@/components/vacademy-assistant/panel-width';

/** The Assist Dock rail is w-14. */
const DOCK_RAIL_WIDTH = 56;
import { useIsMobile, useIsTablet } from '@/hooks/use-mobile';
import { hasFacultyAssignedPermission } from '@/lib/auth/facultyAccessUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { RouteAccessGuard } from './route-access-guard';
import { TrialBanner } from '@/components/common/trial-banner/TrialBanner';
import { SecondStepNotice } from '@/components/common/auth/SecondStepNotice';
import { NewYearGreeting } from '@/components/common/new-year/NewYearGreeting';
import { YearReviewBar } from '@/routes/year-review/-components/YearReviewBar';
import { useNavSnapshotStore } from '@/lib/capabilities/use-entitlement';
import { TELLEO_PLANS_PATH } from '@/services/ai-plans/storefront';
import { isIOS } from '@/native/platform';
import { isEvalezyMode } from '@/lib/evalezy-mode';
import { EvalezyPageShell } from '@/routes/evalezy/-components/EvalezyPageShell';
import { PendingClassFeedbackHost } from '@/components/live-class-feedback/PendingClassFeedbackHost';
import { ClassPopupBlockedHost } from '@/components/live-class-popup/ClassPopupBlockedHost';
import { ClassEndedHost } from '@/components/live-class-popup/ClassEndedHost';
import { IncomingWhatsAppCallHost } from '@/components/whatsapp-calls/IncomingWhatsAppCallHost';
import {
    LayoutDataBoundary,
    LayoutLoadBanner,
    LayoutLoadWaiting,
    useShellDataMissing,
} from './layout-data-boundary';
import { PAGE_MARGIN } from './page-margin';

/**
 * New sidebar dimensions (Gmail-style two-bar):
 * - Rail:    80px (always visible on desktop)
 * - Panel:  250px (collapsible)
 * - Total expanded:  80 + 250 = 330px  (set via --sidebar-width in sidebar.tsx)
 * - Total collapsed: 80px (rail only)   (set via --sidebar-width-icon in sidebar.tsx)
 *
 * The shadcn <Sidebar> component handles its own spacer div via CSS variables,
 * so LayoutContainer no longer needs to manually reserve width.
 */

export const LayoutContainer = ({
    children,
    className,
    sidebarComponent,
    intrnalMargin = true,
    internalSideBar = false,
    sideBarList,
    sideBarData,
    internalSidebarComponent,
    hasInternalSidebarComponent = false,
    customSidebarControl = false,
    showMobileBackButton = false,
    internalSidebarMobileText,
}: {
    children?: React.ReactNode;
    className?: string;
    sidebarComponent?: React.ReactNode;
    intrnalMargin?: boolean;
    internalSideBar?: boolean;
    sideBarList?: { value: string; id: string }[];
    sideBarData?: { title: string; listIconText: string; searchParam: string };
    hasInternalSidebarComponent?: boolean;
    internalSidebarComponent?: React.ReactNode;
    customSidebarControl?: boolean;
    showMobileBackButton?: boolean;
    internalSidebarMobileText?: string;
}) => {
    const { open, setOpen } = useSidebar();
    const isMobile = useIsMobile();
    const isTablet = useIsTablet();
    // Same key the sidebar and navbar read (admin / teacher / custom role, for the CURRENT
    // institute), so `showSidebar` follows the role the user is actually signed in as.
    const roleDisplay = getDisplaySettingsFromCache(getActiveRoleDisplaySettingsKey());
    const { instituteDetails } = useInstituteDetailsStore();
    const hasFacultyPermission = hasFacultyAssignedPermission(instituteDetails?.id);
    const showMainSidebar = roleDisplay?.ui?.showSidebar !== false;

    // Whether the Assist Dock rail (right edge, mounted in __root) is visible
    // for this role — shares AssistDock's own resolution so the reserved right
    // gutter collapses exactly when the rail is hidden.
    const showAssistDock = useAssistDockVisible();
    const assistantFabEnabled = useAssistDock((s) => s.assistantFabEnabled);
    // The assistant side panel: on wide screens the page narrows to sit beside it
    // instead of being covered (the panel itself is mounted in __root).
    const assistantOpen = useAssistDock((s) => s.panel === 'assistant');
    const assistantWidth = useAssistDock((s) => s.assistantWidth);
    const dockMinimized = useAssistDock((s) => s.minimized);
    const viewport = useViewportWidth();
    const assistantRoom =
        assistantOpen && viewport >= PUSH_MIN_VIEWPORT
            ? clampPanelWidth(assistantWidth, viewport) +
              (showAssistDock && !dockMinimized ? DOCK_RAIL_WIDTH : 0)
            : 0;
    const allowListOnly = useNavSnapshotStore((s) => s.snapshot?.allowListOnly === true);

    // The navbar and sidebar load the institute and admin details. If that load gets no answer,
    // they are replaced by a banner with Retry instead of a full-screen error; one Retry reloads
    // both. The page itself waits: the institute store and the route guard's view of the
    // sidebar (locked pages) come from this data, so the page must not open without it.
    const [shellRetryKey, setShellRetryKey] = useState(0);
    const retryShell = useCallback(() => setShellRetryKey((key) => key + 1), []);
    const noSidebar = useCallback(() => null, []);
    const shellDataMissing = useShellDataMissing();

    // Drawers that slide in from the right (shared Sheet and Sidebar) open beside the assistant's
    // panel instead of under it, so what the assistant opens stays in view (index.css reads this).
    useEffect(() => {
        document.documentElement.style.setProperty('--assistant-room', `${assistantRoom}px`);
        return () => {
            document.documentElement.style.setProperty('--assistant-room', '0px');
        };
    }, [assistantRoom]);

    // Track previous sidebar config to detect actual changes vs re-renders
    const prevConfigRef = useRef<string | null>(null);

    useEffect(() => {
        // Skip automatic sidebar control if customSidebarControl is enabled
        if (customSidebarControl) return;

        // On mobile, sidebar is handled via Sheet (drawer)
        if (isMobile) return;

        // Build a config key — the effect should only fire when this changes
        const configKey = `${isTablet}-${internalSideBar}-${hasInternalSidebarComponent}`;
        if (prevConfigRef.current === configKey) return; // No config change, don't override
        prevConfigRef.current = configKey;

        // On tablet, always collapse the sidebar (show rail only)
        if (isTablet) {
            setOpen(false);
            return;
        }

        // On desktop, expand if no internal sidebar, collapse if there is one
        const shouldExpand = !(internalSideBar || hasInternalSidebarComponent);
        setOpen(shouldExpand);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [internalSideBar, hasInternalSidebarComponent, customSidebarControl, isMobile, isTablet]);

    // In the Evalezy app only one checked copy opens outside /evalezy (evalezy-mode.ts):
    // it gets the Evalezy shell, not the portal's sidebar and navbar.
    if (isEvalezyMode()) return <EvalezyPageShell>{children}</EvalezyPageShell>;

    return (
        <div className="flex min-h-screen w-full bg-desk">
            <PendingClassFeedbackHost />
            <ClassPopupBlockedHost />
            <ClassEndedHost />
            <IncomingWhatsAppCallHost />
            {/* Main Sidebar — the <Sidebar> component handles its own spacer div */}
            {showMainSidebar && !isMobile && (
                <LayoutDataBoundary retryKey={shellRetryKey} fallback={noSidebar}>
                    <MySidebar sidebarComponent={sidebarComponent} />
                </LayoutDataBoundary>
            )}

            {/* Mobile Sidebar — rendered as Sheet/Drawer */}
            {showMainSidebar && isMobile && (
                <LayoutDataBoundary retryKey={shellRetryKey} fallback={noSidebar}>
                    <MySidebar sidebarComponent={sidebarComponent} />
                </LayoutDataBoundary>
            )}

            {/* Internal Sidebar (part of the page, so it waits with it) */}
            {!shellDataMissing && (hasInternalSidebarComponent || internalSideBar) && (
                <div
                    className={cn(
                        isMobile || isTablet
                            ? 'w-0 overflow-visible'
                            : 'top-safe-native h-screen-safe-native sticky top-0 h-screen flex-shrink-0',
                        isTablet && 'lg:hidden xl:block'
                    )}
                >
                    {hasInternalSidebarComponent && internalSidebarComponent ? (
                        <InternalSidebarComponent
                            sidebarComponent={internalSidebarComponent}
                            mobileButtonText={internalSidebarMobileText}
                        />
                    ) : (
                        internalSideBar && (
                            <InternalSideBar sideBarList={sideBarList} sideBarData={sideBarData} />
                        )
                    )}
                </div>
            )}

            {/* Main Content Area.
                md:pr-14 reserves the right gutter for the Assist Dock rail (a fixed
                w-14 column mounted globally in __root) on desktop, so page content/
                navbar never slide under it. On mobile the dock is hidden, so there's
                no gutter — content uses the full width. When the dock is hidden for
                this role via Display Settings, the gutter collapses too. */}
            <div
                className={cn(
                    'flex w-full min-w-0 flex-1 flex-col text-neutral-700',
                    showAssistDock && 'md:pr-14'
                )}
                style={assistantRoom ? { paddingInlineEnd: assistantRoom } : undefined} // design-lint-ignore: user-chosen panel width
            >
                <LayoutDataBoundary
                    retryKey={shellRetryKey}
                    fallback={({ retrying }) => (
                        <LayoutLoadBanner retrying={retrying} onRetry={retryShell} />
                    )}
                >
                    <Navbar showMobileBackButton={showMobileBackButton} />
                </LayoutDataBoundary>
                {/* The page is a sheet lying on the desk. Its rounded top edge belongs to the
                    navbar, so the corner stays put while the page scrolls under it; here only
                    the sides are drawn. */}
                <div
                    className={cn(
                        'flex min-w-0 flex-1 flex-col bg-background md:border-s md:border-neutral-200',
                        showAssistDock && 'md:border-e'
                    )}
                >
                    {/* Product sign-ups shown the four-page dashboard (Telleo): the platform trial
                    banner, asked only for them. Upgrade opens Telleo's plan page. */}
                    <TrialBanner
                        ns="telleoSetup"
                        enabled={allowListOnly}
                        renderUpgrade={(label) =>
                            // Apple Guideline 3.1.1: no purchase link in the iPhone app.
                            isIOS() ? null : (
                                <a
                                    href={TELLEO_PLANS_PATH}
                                    className="shrink-0 font-semibold underline"
                                >
                                    {label}
                                </a>
                            )
                        }
                    />
                    {/* Staff only, and only once the server announces the sign-in code: a strip in the
                    page flow, so it pushes the page down instead of covering it. */}
                    <SecondStepNotice />
                    <YearReviewBar />
                    {/* The first days of 2027, once per person: a wish and the news of the new look.
                    Not while the account could not be loaded: the card would have no name to wish,
                    and closing it there would spend the one greeting. */}
                    {!shellDataMissing && <NewYearGreeting />}
                    <StudentSidebarProvider>
                        <div
                            className={cn(
                                intrnalMargin ? ['flex flex-1 flex-col', PAGE_MARGIN] : 'm-0',
                                // The floating assistant button sits over the bottom-right
                                // corner below md, and from md up while the rail is folded;
                                // extra bottom room lets the last actions on the page scroll
                                // clear of it.
                                intrnalMargin && assistantFabEnabled && 'pb-20 sm:pb-20',
                                intrnalMargin && assistantFabEnabled && dockMinimized && 'md:pb-20',
                                'overflow-x-hidden',
                                className
                            )}
                        >
                            {/* Plan (MANAGED only) + locked-for-role guard for deep links. */}
                            {shellDataMissing ? (
                                <LayoutLoadWaiting />
                            ) : (
                                <RouteAccessGuard>{children}</RouteAccessGuard>
                            )}
                        </div>
                    </StudentSidebarProvider>
                </div>
            </div>
        </div>
    );
};
