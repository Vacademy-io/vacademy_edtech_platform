import { useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowClockwise } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { LMS_CONNECTION_HEALTH } from '@/constants/urls';

// ── API shape (snake_case from LmsConnectionHealthDTO) ────────────────────────

type ConnectionStatus = 'HEALTHY' | 'UNHEALTHY' | 'NOT_APPLICABLE';

interface ConnectionHealth {
    id: string | null;
    name: string;
    type: string;
    status: ConnectionStatus;
    message: string | null;
    detail: string | null;
    /** Host only — never credentials. */
    target: string | null;
    latency_ms: number | null;
    is_default: boolean;
}

interface LmsConnectionHealthResponse {
    checked_at: string;
    config_source: string;
    total: number;
    healthy: number;
    unhealthy: number;
    not_applicable: number;
    connections: ConnectionHealth[];
}

async function fetchLmsConnectionHealth(
    instituteId: string,
    force = false
): Promise<LmsConnectionHealthResponse> {
    const response = await authenticatedAxiosInstance.get(LMS_CONNECTION_HEALTH, {
        // force=true skips the backend's 1-minute cache. Only the manual refresh sets it —
        // the 60s poll must stay cacheable, or every open dashboard would probe the
        // customer's LMS independently every minute.
        params: force ? { instituteId, force: true } : { instituteId },
    });
    return response.data;
}

// ── Presentation ──────────────────────────────────────────────────────────────

const STATUS: Record<ConnectionStatus, { tone: StatusTone; label: string }> = {
    HEALTHY: { tone: 'success', label: 'Reachable' },
    UNHEALTHY: { tone: 'danger', label: 'Not reachable' },
    NOT_APPLICABLE: { tone: 'neutral', label: 'Not checkable' },
};

/**
 * "checked 1 min ago". `now` is passed in rather than read from Date.now() inside so the label
 * re-renders on a ticking clock — otherwise it would only change when the query refetched, and
 * a poll that is paused (backgrounded tab) or failing would keep claiming the data is fresh.
 */
const relativeTime = (iso: string, now: number): string => {
    try {
        const diffMs = now - new Date(iso).getTime();
        if (diffMs < 0) return 'just now';
        const secs = Math.floor(diffMs / 1000);
        if (secs < 30) return 'just now';
        const mins = Math.floor(secs / 60);
        if (mins < 1) return 'less than a min ago';
        if (mins === 1) return '1 min ago';
        if (mins < 60) return `${mins} mins ago`;
        const hours = Math.floor(mins / 60);
        return hours === 1 ? '1 hour ago' : `${hours} hours ago`;
    } catch {
        return '';
    }
};

function ConnectionRow({ connection }: { connection: ConnectionHealth }) {
    const isDown = connection.status === 'UNHEALTHY';
    const status = STATUS[connection.status] ?? STATUS.NOT_APPLICABLE;
    return (
        <li className="flex items-start justify-between gap-4 py-2.5 first:pt-0 last:pb-0">
            <div className="min-w-0">
                <p className="truncate text-body font-medium text-neutral-900">
                    {connection.name}
                    {connection.is_default && (
                        <span className="font-normal text-neutral-500"> · default</span>
                    )}
                </p>
                {connection.target && (
                    <p className="truncate text-caption text-neutral-500">{connection.target}</p>
                )}
                {/* The message is written for admins by the backend's connection test —
                    show it verbatim, it already says what to do about a failure. */}
                {connection.message && (
                    <p
                        className={cn(
                            'text-pretty text-caption',
                            isDown ? 'text-danger-600' : 'text-neutral-600'
                        )}
                    >
                        {connection.message}
                    </p>
                )}
            </div>
            <div className="flex shrink-0 items-center gap-3">
                {connection.latency_ms != null && !isDown && (
                    <span className="text-caption tabular-nums text-neutral-500">
                        {connection.latency_ms} ms
                    </span>
                )}
                <StatusPill tone={status.tone}>{status.label}</StatusPill>
            </div>
        </li>
    );
}

interface LmsConnectionHealthWidgetProps {
    instituteId: string;
}

const POLL_INTERVAL_MS = 60_000;

/**
 * Dashboard widget: are the institute's LMS connections actually reachable right now?
 *
 * The check runs server-side against the SAVED credentials (see
 * `/admin-core-service/lms/v1/connection-health`) — the browser never sees a key or token, and
 * the LMS hosts aren't CORS-open to this origin anyway.
 *
 * Renders nothing when the institute has no external LMS connected: an institute on the built-in
 * Vacademy LMS has no integration to be unhealthy, and an empty card would be noise on every
 * dashboard. Same self-hiding convention the sub-org widgets use.
 *
 * Renders first on the dashboard and full-bleed: a broken LMS connection silently breaks
 * enrolment for every course wired to it. It nonetheless ships hidden for every role — only an
 * institute that has actually connected an LMS wants it, and turning it on starts polling that
 * customer's site every minute.
 */
export const LmsConnectionHealthWidget = ({ instituteId }: LmsConnectionHealthWidgetProps) => {
    const queryClient = useQueryClient();
    const QUERY_KEY = ['LMS_CONNECTION_HEALTH', instituteId];
    const [isRefreshing, setIsRefreshing] = useState(false);

    // Ticking clock behind the "checked N ago" label. Without it the label would only change
    // when the query refetched, so a paused poll (backgrounded tab) or a failing one would go on
    // claiming the data was fresh. 15s is fine for a minute-granularity label.
    const [now, setNow] = useState(() => Date.now());
    useEffect(() => {
        const id = setInterval(() => setNow(Date.now()), 15_000);
        return () => clearInterval(id);
    }, []);

    const { data, isLoading, isFetching, error, refetch } = useQuery({
        queryKey: QUERY_KEY,
        queryFn: () => fetchLmsConnectionHealth(instituteId),
        enabled: !!instituteId,
        // Poll every minute. Each poll is served by the backend's 1-minute per-institute cache,
        // so N open dashboards still cost the customer's LMS one probe per minute, not N.
        refetchInterval: POLL_INTERVAL_MS,
        // Left at the default (false): polling pauses while the tab is backgrounded. Nobody is
        // reading the widget then, and the ticking label above keeps the age honest on return.
        refetchIntervalInBackground: false,
        staleTime: POLL_INTERVAL_MS,
        refetchOnWindowFocus: false,
        retry: 1,
    });

    /**
     * Manual refresh: fetch with force=true (skipping the backend's 1-minute cache) and write the
     * result straight into the query cache.
     *
     * Not `refetch()` with a flag threaded through the queryFn — the force flag must NOT reach the
     * query key, or a forced fetch would populate a separate cache entry and the polled one would
     * keep showing the stale failure it was meant to replace.
     */
    const refreshNow = async () => {
        setIsRefreshing(true);
        try {
            const fresh = await fetchLmsConnectionHealth(instituteId, true);
            queryClient.setQueryData(QUERY_KEY, fresh);
        } catch {
            // Let the normal query surface the failure through its own error state.
            await refetch();
        } finally {
            setIsRefreshing(false);
        }
    };

    if (isLoading) {
        return (
            <SectionCard title="LMS connections">
                <Skeleton className="h-10 w-full" />
            </SectionCard>
        );
    }

    const recheck = (
        <MyButton
            buttonType="secondary"
            scale="small"
            onClick={refreshNow}
            disable={isFetching || isRefreshing}
        >
            <ArrowClockwise
                className={cn('size-4', (isFetching || isRefreshing) && 'animate-spin')}
            />
            Check again
        </MyButton>
    );

    // A failed health *request* is not the same as an unhealthy LMS — don't imply the customer's
    // LMS is down because our own endpoint errored. Offer a retry and say what actually happened.
    if (error) {
        return (
            <SectionCard title="LMS connections" actions={recheck}>
                <p className="text-body text-neutral-600">
                    Couldn&apos;t run the connection check just now. This doesn&apos;t mean your LMS
                    is down.
                </p>
            </SectionCard>
        );
    }

    // Self-hide when there is no health to report: either nothing is connected, or the only
    // connections are ones with no automated probe (the built-in Vacademy LMS, a custom LMS).
    // A card that can only say "we can't tell" is noise on every dashboard load.
    const tested = (data?.healthy ?? 0) + (data?.unhealthy ?? 0);
    if (!data || tested === 0) return null;

    const allHealthy = data.unhealthy === 0;
    const connections = `${tested} connection${tested === 1 ? '' : 's'}`;

    return (
        <SectionCard
            title="LMS connections"
            invalid={!allHealthy}
            description={
                <>
                    {/* Count only the connections actually probed. Saying "all N
                        reachable" when some of the N have no automated test would
                        be claiming a check that never ran. */}
                    <span className={cn(!allHealthy && 'font-medium text-danger-600')}>
                        {allHealthy
                            ? `All ${connections} reachable`
                            : `${data.unhealthy} of ${connections} not reachable`}
                    </span>
                    {data.not_applicable > 0 && ` · ${data.not_applicable} not checkable`}
                    {data.checked_at && ` · checked ${relativeTime(data.checked_at, now)}`}
                </>
            }
            actions={recheck}
            footer={
                // Straight to the LMS tab (SettingsTabs.Lms), not the settings root — the point
                // of the link is the connection that broke.
                !allHealthy && (
                    <CardLink href="/settings?selectedTab=lms">Fix in LMS settings</CardLink>
                )
            }
        >
            <ul className="divide-y divide-neutral-100">
                {data.connections.map((connection, idx) => (
                    <ConnectionRow
                        key={connection.id ?? `${connection.type}:${idx}`}
                        connection={connection}
                    />
                ))}
            </ul>
        </SectionCard>
    );
};

export default LmsConnectionHealthWidget;
