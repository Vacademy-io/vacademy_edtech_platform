import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useRouterState } from '@tanstack/react-router';
import {
    CaretLeft,
    CaretRight,
    ChatCircleDots,
    Compass,
    DeviceMobile,
    PlayCircle,
    Question,
    RocketLaunch,
    VideoCamera,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { getTokenFromCookie, isTokenExpired } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { getActiveRoleDisplaySettingsKey } from '@/lib/auth/instituteUtils';
import {
    DISPLAY_SETTINGS_UPDATED_EVENT,
    getDisplaySettingsFromCache,
    getDisplaySettingsWithFallback,
} from '@/services/display-settings';
import { ADMIN_DISPLAY_SETTINGS_KEY, type DisplaySettingsData } from '@/types/display-settings';
import { useSupportConfig } from '@/services/support';
import { useRoadmap, useRoadmapMeta } from '@/services/roadmap';
import {
    countdownParts,
    useWebinarClock,
    useWebinars,
    webinarRailState,
} from '@/services/webinars';
import { SupportPanel } from '@/components/common/support/SupportPanel';
import { useAssistDock } from './store';
import { RoadmapViewer } from './RoadmapViewer';
import { ExploreViewer } from './ExploreViewer';
import { AdminAppViewer } from './AdminAppViewer';
import { TrainingViewer } from './TrainingViewer';
import { LiveDot, WebinarsPanel } from './WebinarsPanel';

// Keep in sync with routes/__root.tsx publicRoutes — the dock only shows inside
// the authenticated shell.
const PUBLIC_PREFIXES = [
    '/login',
    '/signup',
    '/landing',
    '/pricing',
    '/content',
    '/vim/onboarding',
    '/vim/login',
    '/plan-week',
    '/vim/waitlist',
];

const ROADMAP_SEEN_KEY = 'roadmapLastSeenAt';
/** How often the rail's countdown re-reads the clock while a webinar is coming up. */
const COUNTDOWN_TICK_MS = 30 * 1000;

function readRoadmapSeenAt(): string | null {
    try {
        return localStorage.getItem(ROADMAP_SEEN_KEY);
    } catch {
        return null;
    }
}

/** The current time, re-read every COUNTDOWN_TICK_MS while `enabled`; no timer otherwise. */
function useTicker(enabled: boolean): number {
    const [now, setNow] = useState(() => Date.now());
    useEffect(() => {
        if (!enabled) return;
        setNow(Date.now());
        const id = window.setInterval(() => setNow(Date.now()), COUNTDOWN_TICK_MS);
        return () => window.clearInterval(id);
    }, [enabled]);
    return now;
}

export function AssistDock() {
    const { t } = useTranslation('assistDock');
    const pathname = useRouterState({ select: (s) => s.location.pathname });
    const panel = useAssistDock((s) => s.panel);
    const togglePanel = useAssistDock((s) => s.togglePanel);
    const setPanel = useAssistDock((s) => s.setPanel);
    const minimized = useAssistDock((s) => s.minimized);
    const setMinimized = useAssistDock((s) => s.setMinimized);
    // Non-admin roles get a 403 here (retry disabled on the hook); the badge is simply omitted then.
    const supportConfig = useSupportConfig();
    // The dock mounts on every admin page, so it may only fetch the timestamp here.
    // The ~1MB body is deferred until the panel is actually opened.
    const roadmapMeta = useRoadmapMeta();
    const roadmap = useRoadmap(panel === 'roadmap');
    const [roadmapSeenAt, setRoadmapSeenAt] = useState<string | null>(readRoadmapSeenAt);

    const token = getTokenFromCookie(TokenKey.accessToken);
    const isAuthed = !!token && !isTokenExpired(token);
    const onPublicRoute = PUBLIC_PREFIXES.some((p) => pathname.startsWith(p));

    // Per-role visibility from Display Settings (ui.showAssistDock). Admin sees
    // the dock by default; teacher/custom roles are hidden unless an admin opts
    // that role in from Settings → Display Settings → UI Options. The cache is
    // usually warm (mySidebar fetches on mount); the async fetch covers cold
    // starts and roles whose left sidebar is hidden.
    const roleKey = isAuthed ? getActiveRoleDisplaySettingsKey() : null;
    const cachedDS = roleKey ? getDisplaySettingsFromCache(roleKey) : null;
    const [fetchedDS, setFetchedDS] = useState<DisplaySettingsData | null>(null);
    const needsSettingsFetch = isAuthed && !onPublicRoute && !cachedDS;
    useEffect(() => {
        if (!needsSettingsFetch || !roleKey) return;
        let cancelled = false;
        getDisplaySettingsWithFallback(roleKey).then((ds) => {
            if (!cancelled) setFetchedDS(ds);
        });
        return () => {
            cancelled = true;
        };
    }, [needsSettingsFetch, roleKey]);

    // Re-read the cache whenever any settings blob is (re)cached — e.g. the
    // admin flips the toggle on the settings page (saveDisplaySettings) or
    // another surface refreshes this role's settings.
    const [, setSettingsVersion] = useState(0);
    useEffect(() => {
        const bump = () => setSettingsVersion((v) => v + 1);
        window.addEventListener(DISPLAY_SETTINGS_UPDATED_EVENT, bump);
        return () => window.removeEventListener(DISPLAY_SETTINGS_UPDATED_EVENT, bump);
    }, []);

    const roleDS = cachedDS ?? fetchedDS;
    const showDock = roleDS?.ui?.showAssistDock ?? roleKey === ADMIN_DISPLAY_SETTINGS_KEY;

    // Fetched whenever the rail shows (not just when the panel opens): the rail lights up on
    // every page while a webinar is live.
    const webinars = useWebinars(isAuthed && !onPublicRoute && showDock);
    const webinarNow = useWebinarClock(webinars.data);
    const webinarRail = webinarRailState(webinars.data, webinarNow);
    const webinarLive = webinarRail.state === 'live';
    const nextWebinar = webinarRail.next;
    const countdownNow = useTicker(!!nextWebinar);

    // Publish the resolved visibility so gutter-reserving components
    // (LayoutContainer, student side views) stay in lockstep with the rail.
    const setDockVisible = useAssistDock((s) => s.setDockVisible);
    useEffect(() => {
        if (isAuthed && !onPublicRoute) setDockVisible(showDock);
    }, [showDock, isAuthed, onPublicRoute, setDockVisible]);

    if (!isAuthed || onPublicRoute || !showDock) return null;

    const hasNewRoadmap =
        !!roadmapMeta.data?.updatedAt && roadmapMeta.data.updatedAt !== roadmapSeenAt;
    const totalBadge = supportConfig.data?.openTicketCount ?? 0;

    // The soonest upcoming webinar: a blinking light on the button and a short countdown under
    // it, until the webinar starts and the button turns LIVE.
    const msToNext = nextWebinar ? Date.parse(nextWebinar.startsAt) - countdownNow : 0;
    const parts = countdownParts(msToNext);
    const countdown = nextWebinar
        ? parts.unit === 'days'
            ? t('countdownDays', { d: parts.d, h: parts.h })
            : parts.unit === 'hours'
              ? t('countdownHours', { h: parts.h, m: parts.m })
              : t('countdownMinutes', { m: parts.m })
        : undefined;

    const openRoadmap = () => {
        togglePanel('roadmap');
        if (roadmapMeta.data?.updatedAt) {
            try {
                localStorage.setItem(ROADMAP_SEEN_KEY, roadmapMeta.data.updatedAt);
            } catch {
                // private mode / storage disabled — the "new" badge just won't persist
            }
            setRoadmapSeenAt(roadmapMeta.data.updatedAt);
        }
    };

    return (
        <>
            {minimized ? (
                /* Collapsed pull-tab. Same edge/vertical anchor as the full rail so it
                   doesn't jump around when toggled. */
                <button
                    type="button"
                    aria-label={t('expandGuidesAndSupport')}
                    onClick={() => setMinimized(false)}
                    className="fixed end-0 top-24 z-30 hidden items-center gap-1 rounded-s-lg border border-e-0 border-neutral-200 bg-white py-2 pe-1.5 ps-2 text-neutral-600 shadow-sm transition-colors hover:text-neutral-900 md:flex"
                >
                    <CaretLeft size={14} />
                    {totalBadge > 0 ? (
                        <span className="flex h-4 min-w-4 items-center justify-center rounded-full bg-danger-500 px-1 text-2xs font-semibold leading-none text-white">
                            {totalBadge}
                        </span>
                    ) : null}
                    {hasNewRoadmap ? (
                        <span className="absolute -end-1 -top-1 size-2.5 rounded-full bg-primary-500 ring-2 ring-white" />
                    ) : null}
                    {webinarLive ? <LiveDot className="absolute -start-1 -top-1" /> : null}
                    {nextWebinar ? <UpcomingDot className="absolute -start-1 -top-1" /> : null}
                </button>
            ) : (
                /* Thin fixed rail — a full-height column flush to the right edge. The
                    layout (LayoutContainer main content) reserves w-14 so content never
                    slides under it. pt-20 clears the top navbar. Hidden by default on
                    mobile (< md): a right rail wastes horizontal space on phones, and
                    the layout drops its right gutter to match. */
                <aside
                    // Guides and support rail: not part of the page the assistant works on.
                    data-agent-ignore
                    className="fixed inset-y-0 end-0 z-30 hidden w-14 flex-col items-center gap-1 overflow-y-auto bg-desk px-1 pb-4 pt-20 md:flex"
                >
                    <button
                        type="button"
                        aria-label={t('minimize')}
                        onClick={() => setMinimized(true)}
                        className="mb-1 flex size-6 shrink-0 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-200/60 hover:text-neutral-900"
                    >
                        <CaretRight size={14} />
                    </button>

                    <RailButton
                        label={t('training')}
                        active={panel === 'training'}
                        onClick={() => togglePanel('training')}
                    >
                        <PlayCircle size={20} weight={panel === 'training' ? 'fill' : 'regular'} />
                    </RailButton>

                    <RailButton
                        label={webinarLive ? t('webinarLive') : t('webinars')}
                        ariaLabel={
                            webinarLive
                                ? t('webinarLiveAria')
                                : countdown
                                  ? t('webinarUpcomingAria', { time: countdown })
                                  : undefined
                        }
                        active={panel === 'webinars'}
                        onClick={() => togglePanel('webinars')}
                        live={webinarLive}
                        upcoming={!!nextWebinar}
                        countdown={countdown}
                    >
                        <VideoCamera
                            size={20}
                            weight={panel === 'webinars' || webinarLive ? 'fill' : 'regular'}
                        />
                    </RailButton>

                    <RailButton
                        label={t('issues')}
                        active={panel === 'support'}
                        onClick={() => togglePanel('support')}
                        badge={supportConfig.data?.openTicketCount || undefined}
                    >
                        <Question size={20} weight={panel === 'support' ? 'fill' : 'regular'} />
                    </RailButton>

                    <div className="my-1 h-px w-8 shrink-0 bg-neutral-200" />

                    <RailButton
                        label={t('whatsNew')}
                        active={panel === 'roadmap'}
                        onClick={openRoadmap}
                        dot={hasNewRoadmap}
                    >
                        <RocketLaunch size={20} weight={panel === 'roadmap' ? 'fill' : 'regular'} />
                    </RailButton>

                    <RailButton
                        label={t('explore')}
                        active={panel === 'explore'}
                        onClick={() => togglePanel('explore')}
                    >
                        <Compass size={20} weight={panel === 'explore' ? 'fill' : 'regular'} />
                    </RailButton>

                    <RailButton
                        label={t('adminApp')}
                        active={panel === 'adminApp'}
                        onClick={() => togglePanel('adminApp')}
                    >
                        <DeviceMobile
                            size={20}
                            weight={panel === 'adminApp' ? 'fill' : 'regular'}
                        />
                    </RailButton>

                    {/* The assistant's one door on a wide screen, at the foot of the rail. The
                        floating button takes this place on phones and while the rail is folded. */}
                    <div className="mt-auto flex shrink-0 flex-col items-center gap-1">
                        <button
                            type="button"
                            aria-label={t('assist')}
                            aria-pressed={panel === 'assistant'}
                            onClick={() => togglePanel('assistant')}
                            className="flex size-10 shrink-0 items-center justify-center rounded-full bg-neutral-800 text-white shadow-button transition-colors hover:bg-neutral-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                        >
                            <ChatCircleDots size={22} />
                        </button>
                        {/* The same small caption as the items above, so the door has a name. */}
                        <span
                            aria-hidden="true"
                            className="text-2xs font-medium leading-none text-neutral-600"
                        >
                            {t('assist')}
                        </span>
                    </div>
                </aside>
            )}

            <SupportPanel
                open={panel === 'support'}
                onOpenChange={(v) => setPanel(v ? 'support' : 'none')}
            />

            <RoadmapViewer
                open={panel === 'roadmap'}
                html={roadmap.data?.htmlContent ?? ''}
                loading={roadmap.isPending || roadmap.isFetching}
                onClose={() => setPanel('none')}
            />

            <ExploreViewer open={panel === 'explore'} onClose={() => setPanel('none')} />

            <AdminAppViewer open={panel === 'adminApp'} onClose={() => setPanel('none')} />

            <TrainingViewer open={panel === 'training'} onClose={() => setPanel('none')} />

            <WebinarsPanel
                open={panel === 'webinars'}
                onClose={() => setPanel('none')}
                webinars={webinars.data}
                // isFetching too: after an error, Retry shows the skeleton instead of a frozen error.
                loading={webinars.isPending || webinars.isFetching}
                error={webinars.isError}
                onRetry={() => webinars.refetch()}
                now={webinarNow}
            />
        </>
    );
}

function RailButton({
    label,
    ariaLabel,
    children,
    onClick,
    active,
    badge,
    dot,
    live,
    upcoming,
    countdown,
}: {
    label: string;
    /** Longer screen-reader label when the visible one is a single word like "Live". */
    ariaLabel?: string;
    children: React.ReactNode;
    onClick: () => void;
    active?: boolean;
    badge?: number;
    /** A small unread indicator, for when there's something new but no count to show. */
    dot?: boolean;
    /** Something is happening right now (a webinar is live): red tint + pulsing dot. */
    live?: boolean;
    /** Something is scheduled (a webinar is coming up): a blinking primary light. */
    upcoming?: boolean;
    /** A short line under the label, e.g. the time left before that webinar. */
    countdown?: string;
}) {
    return (
        <button
            type="button"
            onClick={onClick}
            aria-label={ariaLabel ?? label}
            className={cn(
                'relative flex w-full shrink-0 flex-col items-center gap-1 rounded-md px-0.5 py-2 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                live
                    ? 'bg-danger-50 text-danger-600 hover:bg-danger-100'
                    : active
                      ? 'bg-white text-neutral-900 shadow-sm'
                      : 'text-neutral-600 hover:bg-neutral-200/60 hover:text-neutral-900'
            )}
        >
            {children}
            <span className="text-2xs font-medium leading-none">{label}</span>
            {countdown ? (
                <span className="whitespace-nowrap text-2xs font-semibold tabular-nums leading-none text-primary-500">
                    {countdown}
                </span>
            ) : null}
            {badge ? (
                <span className="absolute end-1 top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-danger-500 px-1 text-2xs font-semibold leading-none text-white">
                    {badge}
                </span>
            ) : null}
            {dot ? (
                <span className="absolute end-2 top-1.5 size-2 rounded-full bg-primary-500 ring-2 ring-desk" />
            ) : null}
            {live ? <LiveDot className="absolute end-2 top-1.5" /> : null}
            {upcoming ? <UpcomingDot className="absolute end-2 top-1.5" /> : null}
        </button>
    );
}

/**
 * The Webinars button's "coming up" light: the primary twin of the red LIVE dot, in the same
 * corner. It blinks (the dot dims and brightens inside a fading ring) the whole time a webinar
 * is coming up, so admins keep noticing it. Stills under prefers-reduced-motion.
 */
function UpcomingDot({ className }: { className?: string }) {
    return (
        <span className={cn('relative flex size-2.5', className)} data-upcoming-light="">
            <span className="absolute inline-flex size-full animate-ping rounded-full bg-primary-400 opacity-75 motion-reduce:animate-none" />
            <span className="relative inline-flex size-2.5 animate-pulse rounded-full bg-primary-500 ring-2 ring-white motion-reduce:animate-none" />
        </span>
    );
}
