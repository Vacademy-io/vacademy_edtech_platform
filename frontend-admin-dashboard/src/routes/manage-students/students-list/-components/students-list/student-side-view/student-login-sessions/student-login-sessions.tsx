import { useMemo, useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { format, formatDistanceToNow } from 'date-fns';
import { toast } from 'sonner';
import {
    ArrowClockwise,
    Copy,
    Desktop,
    DeviceMobile,
    DeviceTablet,
    Globe,
    MapPin,
    MapTrifold,
    CellSignalFull,
    CircleNotch,
    CaretDown,
    Question,
    ShieldCheck,
    SignIn,
} from '@phosphor-icons/react';
import type { Icon as PhosphorIcon } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { StatusChip } from '@/components/design-system/status-chips';
import {
    getLoginSessionsQuery,
    type LoginSession,
    type LoginSessionsResponse,
    type LoginSessionsSummary,
} from '@/services/login-sessions';
import {
    ProfileEmpty,
    ProfileError,
    ProfileHero,
    ProfileSectionCard,
    ProfileSkeleton,
    ProfileStat,
} from '../profile-ui';

const PAGE_SIZE = 10;
const HOUR = 60 * 60 * 1000;
const DAY = 24 * HOUR;
/** Matches the server's "online now" window. */
const ONLINE_WINDOW_MS = 5 * 60 * 1000;

// The same quick choices as the portal's shared date filter (24 hours / 7 / 15 / 30 days).
const RANGES = [
    { id: '24h', label: '24 hours', ms: DAY },
    { id: '7d', label: '7 days', ms: 7 * DAY },
    { id: '15d', label: '15 days', ms: 15 * DAY },
    { id: '30d', label: '30 days', ms: 30 * DAY },
] as const;
type RangeId = (typeof RANGES)[number]['id'];

// ── Formatting ────────────────────────────────────────────────────────────────

const formatWhen = (iso: string | null) => {
    if (!iso) return null;
    try {
        return format(new Date(iso), 'd MMM yyyy, h:mm a');
    } catch {
        return null;
    }
};

const formatAgo = (iso: string | null) => {
    if (!iso) return null;
    try {
        return formatDistanceToNow(new Date(iso), { addSuffix: true });
    } catch {
        return null;
    }
};

const formatDuration = (minutes: number | null) => {
    if (minutes == null) return null;
    if (minutes < 1) return 'under a minute';
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    if (h === 0) return `${m} min`;
    return m === 0 ? `${h} h` : `${h} h ${m} min`;
};

const isOnline = (s: LoginSession) =>
    s.active &&
    !!s.last_activity_time &&
    Date.now() - new Date(s.last_activity_time).getTime() <= ONLINE_WINDOW_MS;

const DEVICE_ICON: Record<LoginSession['device_type'], PhosphorIcon> = {
    mobile: DeviceMobile,
    tablet: DeviceTablet,
    desktop: Desktop,
    unknown: Question,
};

const deviceTitle = (s: LoginSession) => {
    const parts = [s.device_name, s.os].filter(Boolean);
    return parts.length > 0 ? parts.join(' · ') : 'Device not recorded';
};

const placeOf = (s: LoginSession) => [s.city, s.region, s.country].filter(Boolean).join(', ');

const formatExact = (iso: string | null) => {
    if (!iso) return null;
    try {
        return format(new Date(iso), 'd MMM yyyy, h:mm:ss a');
    } catch {
        return null;
    }
};

/** "IN" -> the India flag, from the two regional-indicator letters. */
const flagOf = (countryCode: string | null) =>
    countryCode && /^[A-Za-z]{2}$/.test(countryCode)
        ? String.fromCodePoint(
              ...countryCode
                  .toUpperCase()
                  .split('')
                  .map((c) => 0x1f1e6 + c.charCodeAt(0) - 65)
          )
        : null;

/** Google Maps at the approximate centre of the IP's place (not the device's exact spot). */
const mapUrlOf = (s: LoginSession) =>
    s.latitude != null && s.longitude != null
        ? `https://www.google.com/maps?q=${s.latitude},${s.longitude}`
        : null;

// ── Session card ──────────────────────────────────────────────────────────────
// Split into small pieces, one decision each, so no single function carries all of them.

function DeviceBadge({ type, online }: { type: LoginSession['device_type']; online: boolean }) {
    const Icon = DEVICE_ICON[type] ?? Question;
    return (
        <span
            className={cn(
                'flex size-9 shrink-0 items-center justify-center rounded-md',
                online ? 'bg-success-50 text-success-600' : 'bg-neutral-100 text-neutral-500'
            )}
        >
            <Icon className="size-5" weight="duotone" />
        </span>
    );
}

function SessionStatus({ active, online }: { active: boolean; online: boolean }) {
    if (online) {
        return (
            <StatusChip text="Online" textSize="text-caption" status="SUCCESS" showIcon={false} />
        );
    }
    if (active) {
        return (
            <StatusChip
                text="Active today"
                textSize="text-caption"
                status="INFO"
                showIcon={false}
            />
        );
    }
    return <span className="text-caption text-neutral-400">Ended</span>;
}

function SessionTitleRow({ session, online }: { session: LoginSession; online: boolean }) {
    return (
        <div className="flex flex-wrap items-center gap-2">
            <span className="truncate text-body font-semibold text-neutral-800">
                {deviceTitle(session)}
            </span>
            {session.browser && (
                <span className="rounded-sm bg-neutral-100 px-1.5 py-0.5 text-2xs font-medium text-neutral-600">
                    {session.app ? 'Mobile app' : session.browser}
                </span>
            )}
            <span className="ml-auto shrink-0">
                <SessionStatus active={session.active} online={online} />
            </span>
        </div>
    );
}

function IpLabel({ ip }: { ip: string | null }) {
    if (!ip) {
        return (
            <span className="inline-flex items-center gap-1 text-neutral-400">
                <Globe className="size-3.5" />
                IP not recorded
            </span>
        );
    }
    const copyIp = () => {
        navigator.clipboard
            ?.writeText(ip)
            .then(() => toast.success('IP address copied'))
            .catch(() => toast.error('Could not copy the IP address'));
    };
    return (
        <button
            type="button"
            onClick={copyIp}
            className="inline-flex items-center gap-1 font-mono text-neutral-700 hover:text-primary-600"
            title="Copy IP address"
        >
            <Globe className="size-3.5" />
            {ip}
            <Copy className="size-3 text-neutral-400" />
        </button>
    );
}

function PlaceLabel({ session, locating }: { session: LoginSession; locating: boolean }) {
    const place = placeOf(session);
    if (place) {
        const flag = flagOf(session.country_code);
        return (
            <span className="inline-flex items-center gap-1">
                <MapPin className="size-3.5" />
                {flag && <span aria-hidden="true">{flag}</span>}
                {place}
            </span>
        );
    }
    if (!session.ip_address || !locating) return null;
    return (
        <span className="inline-flex items-center gap-1 text-neutral-400">
            <CircleNotch className="size-3.5 animate-spin" />
            Finding location…
        </span>
    );
}

function NetworkRow({ session }: { session: LoginSession }) {
    const mapUrl = mapUrlOf(session);
    if (!session.network && !mapUrl) return null;
    return (
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-caption text-neutral-600">
            {session.network && (
                <span className="inline-flex items-center gap-1" title="Internet provider">
                    <CellSignalFull className="size-3.5" />
                    {session.network}
                    {session.asn != null && (
                        <span className="text-neutral-400">· AS{session.asn}</span>
                    )}
                </span>
            )}
            {mapUrl && (
                <a
                    href={mapUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="inline-flex items-center gap-1 text-primary-500 hover:text-primary-600 hover:underline"
                    title="Approximate area of this IP, not the exact location of the device"
                >
                    <MapTrifold className="size-3.5" />
                    View area on map
                </a>
            )}
        </div>
    );
}

function TimesRow({ session }: { session: LoginSession }) {
    const loggedIn = formatWhen(session.login_time);
    const lastActive = formatAgo(session.last_activity_time);
    const loggedOut =
        !session.active && session.logout_time ? formatWhen(session.logout_time) : null;
    const duration = formatDuration(session.duration_minutes);
    return (
        <div className="flex flex-wrap gap-x-3 gap-y-0.5 text-2xs text-neutral-500">
            {loggedIn && <span>Logged in {loggedIn}</span>}
            {lastActive && <span>Last active {lastActive}</span>}
            {loggedOut && <span>Logged out {loggedOut}</span>}
            {duration && (
                <span>
                    {session.active ? 'Active for' : 'Lasted'} {duration}
                </span>
            )}
        </div>
    );
}

function DetailsToggle({ open, onToggle }: { open: boolean; onToggle: () => void }) {
    return (
        <button
            type="button"
            onClick={onToggle}
            aria-expanded={open}
            className="inline-flex w-fit items-center gap-1 text-2xs font-medium text-primary-500 hover:text-primary-600"
        >
            {open ? 'Hide details' : 'More details'}
            <CaretDown className={cn('size-3 transition-transform', open && 'rotate-180')} />
        </button>
    );
}

function SessionCard({ session, locating }: { session: LoginSession; locating: boolean }) {
    const online = isOnline(session);
    const [showDetails, setShowDetails] = useState(false);
    return (
        <li className="flex gap-3 rounded-lg border border-neutral-200 bg-white p-3">
            <DeviceBadge type={session.device_type} online={online} />
            <div className="flex min-w-0 flex-1 flex-col gap-1">
                <SessionTitleRow session={session} online={online} />
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-caption text-neutral-600">
                    <IpLabel ip={session.ip_address} />
                    <PlaceLabel session={session} locating={locating} />
                </div>
                <NetworkRow session={session} />
                <TimesRow session={session} />
                <DetailsToggle open={showDetails} onToggle={() => setShowDetails((v) => !v)} />
                {showDetails && <SessionDetails session={session} />}
            </div>
        </li>
    );
}

const countryText = (s: LoginSession) =>
    s.country ? `${s.country}${s.country_code ? ` (${s.country_code})` : ''}` : null;

const coordinatesText = (s: LoginSession) =>
    s.latitude != null && s.longitude != null
        ? `${s.latitude.toFixed(4)}, ${s.longitude.toFixed(4)}`
        : null;

function SessionDetails({ session }: { session: LoginSession }) {
    const rows: Array<[string, ReactNode]> = [
        ['Logged in', formatExact(session.login_time)],
        ['Last active', formatExact(session.last_activity_time)],
        ['Logged out', session.active ? null : formatExact(session.logout_time)],
        ['Duration', formatDuration(session.duration_minutes)],
        ['Status', session.active ? 'Open (used in the last 24 hours)' : 'Ended or idle'],
        ['Device type', session.device_type !== 'unknown' ? session.device_type : null],
        ['Device', session.device_name],
        ['Operating system', session.os],
        ['Browser / app', session.app ? 'Mobile app' : session.browser],
        ['IP address', session.ip_address],
        ['IP version', session.ip_version],
        ['Internet provider', session.network],
        ['Provider number', session.asn != null ? `AS${session.asn}` : null],
        ['Area', session.city],
        ['State / region', session.region],
        ['Country', countryText(session)],
        ['Approx. coordinates', coordinatesText(session)],
    ];
    const shown = rows.filter(([, v]) => v != null && v !== '');
    return (
        <div className="mt-1 rounded-md border border-neutral-100 bg-neutral-50 p-3">
            <dl className="grid grid-cols-1 gap-x-4 gap-y-1.5 text-caption sm:grid-cols-2">
                {shown.map(([label, value]) => (
                    <div key={label} className="flex min-w-0 flex-col">
                        <dt className="text-2xs text-neutral-400">{label}</dt>
                        <dd className="break-words text-neutral-700">{value}</dd>
                    </div>
                ))}
            </dl>
            {session.user_agent && (
                <div className="mt-2 flex flex-col">
                    <span className="text-2xs text-neutral-400">
                        Browser / app string (User-Agent)
                    </span>
                    <code className="break-all font-mono text-2xs text-neutral-600">
                        {session.user_agent}
                    </code>
                </div>
            )}
        </div>
    );
}

// ── Header pieces ─────────────────────────────────────────────────────────────

function RangeButtons({ value, onChange }: { value: RangeId; onChange: (id: RangeId) => void }) {
    return (
        <div className="flex flex-wrap gap-1" role="group" aria-label="Date range">
            {RANGES.map((r) => (
                <MyButton
                    key={r.id}
                    buttonType={r.id === value ? 'primary' : 'secondary'}
                    scale="small"
                    onClick={() => onChange(r.id)}
                    aria-pressed={r.id === value}
                >
                    {r.label}
                </MyButton>
            ))}
        </div>
    );
}

function LocationNote({ status }: { status: LoginSessionsResponse['location_status'] }) {
    if (status === 'READY') return null;
    return (
        <p className="rounded-md border border-info-200 bg-info-50 px-3 py-2 text-caption text-info-600">
            {status === 'LOADING'
                ? 'Finding the area and network for each IP. This updates by itself in a few seconds.'
                : 'Places are not available right now. IP addresses and devices are shown.'}
        </p>
    );
}

// ── Tab pieces ────────────────────────────────────────────────────────────────

type Range = (typeof RANGES)[number];

function Toolbar({
    rangeId,
    onRange,
    onRefresh,
    fetching,
}: {
    rangeId: RangeId;
    onRange: (id: RangeId) => void;
    onRefresh: () => void;
    fetching: boolean;
}) {
    return (
        <div className="flex flex-wrap items-center justify-between gap-2">
            <RangeButtons value={rangeId} onChange={onRange} />
            <MyButton
                buttonType="secondary"
                scale="small"
                onClick={onRefresh}
                disable={fetching}
                aria-label="Refresh"
            >
                <ArrowClockwise className={cn('size-4', fetching && 'animate-spin')} />
                Refresh
            </MyButton>
        </div>
    );
}

function LoadError({ error, onRetry }: { error: unknown; onRetry: () => void }) {
    const forbidden =
        (error as { response?: { status?: number } } | null)?.response?.status === 403;
    if (forbidden) {
        return (
            <ProfileError
                title="You can't see this person's logins"
                hint="Only staff of this institute can see a learner’s logins, and only an admin can see a staff member’s."
            />
        );
    }
    return (
        <ProfileError
            title="Couldn't load login sessions"
            hint="Something went wrong fetching the login history."
            onRetry={onRetry}
        />
    );
}

function heroTitle(summary: LoginSessionsSummary) {
    if (summary.online) return 'Online now';
    const ago = formatAgo(summary.last_active_time);
    return ago ? `Last active ${ago}` : 'Never logged in';
}

function SummaryHero({ summary }: { summary: LoginSessionsSummary }) {
    return (
        <ProfileHero
            eyebrow="Login sessions"
            title={heroTitle(summary)}
            subtitle={
                summary.last_login_time
                    ? `Last login ${formatWhen(summary.last_login_time)}`
                    : 'No login has been recorded for this institute yet'
            }
            icon={summary.online ? ShieldCheck : SignIn}
            tone={summary.online ? 'success' : 'primary'}
        />
    );
}

/** Warn when a count is above what one learner normally has. */
const toneAbove = (value: number, limit: number) => (value > limit ? 'warning' : 'neutral');

function SummaryStats({
    summary,
    activeCount,
    range,
    placesReady,
}: {
    summary: LoginSessionsSummary;
    activeCount: number;
    range: Range;
    placesReady: boolean;
}) {
    return (
        <div className="grid grid-cols-2 gap-2 sm:grid-cols-3 lg:grid-cols-5">
            <ProfileStat
                label="Active · 24 hours"
                value={activeCount}
                tone={activeCount > 0 ? 'success' : 'neutral'}
            />
            <ProfileStat label={`Logins · ${range.label}`} value={summary.sessions_in_range} />
            <ProfileStat
                label="Devices"
                value={summary.devices_in_range}
                tone={toneAbove(summary.devices_in_range, 2)}
            />
            <ProfileStat
                label="IP addresses"
                value={summary.ips_in_range}
                tone={toneAbove(summary.ips_in_range, 3)}
            />
            <ProfileStat
                label="Places"
                value={placesReady ? summary.locations_in_range : '—'}
                tone={toneAbove(summary.locations_in_range, 2)}
            />
        </div>
    );
}

function SessionList({
    sessions,
    locating,
    keyPrefix = '',
}: {
    sessions: LoginSession[];
    locating: boolean;
    keyPrefix?: string;
}) {
    return (
        <ul className="flex flex-col gap-2">
            {sessions.map((s) => (
                <SessionCard key={`${keyPrefix}${s.id}`} session={s} locating={locating} />
            ))}
        </ul>
    );
}

function HistorySection({
    sessions,
    total,
    page,
    onPage,
    range,
    locating,
}: {
    sessions: LoginSession[];
    total: number;
    page: number;
    onPage: (page: number) => void;
    range: Range;
    locating: boolean;
}) {
    const totalPages = Math.max(1, Math.ceil(total / PAGE_SIZE));
    return (
        <ProfileSectionCard icon={SignIn} heading={`Login history · last ${range.label}`}>
            {sessions.length === 0 ? (
                <ProfileEmpty
                    icon={SignIn}
                    title="No logins in this period"
                    hint="Pick a longer range above to see older logins."
                />
            ) : (
                <div className="flex flex-col gap-3">
                    <SessionList sessions={sessions} locating={locating} />
                    {totalPages > 1 && (
                        <MyPagination
                            currentPage={page}
                            totalPages={totalPages}
                            onPageChange={onPage}
                            totalElements={total}
                            pageSize={PAGE_SIZE}
                            compactOnPhone
                        />
                    )}
                </div>
            )}
        </ProfileSectionCard>
    );
}

function Attribution() {
    return (
        <p className="text-2xs text-neutral-400">
            Places are approximate and come from the IP address (mobile data often shows the
            operator&apos;s city), and the map shows the area, not the device. IP location and
            network by{' '}
            <a
                href="https://db-ip.com"
                target="_blank"
                rel="noopener noreferrer"
                className="underline hover:text-neutral-600"
            >
                DB-IP
            </a>
            .
        </p>
    );
}

/** Range, page and the query; the window end is fixed when a range is picked or Refresh pressed. */
function useLoginSessions(userId: string, instituteId: string) {
    const [rangeId, setRangeId] = useState<RangeId>('30d');
    const [page, setPage] = useState(0);
    // The window end is fixed when the range is picked or Refresh is pressed, so the query
    // key stays stable between renders.
    const [windowEnd, setWindowEnd] = useState(() => Date.now());

    const range = RANGES.find((r) => r.id === rangeId) ?? RANGES[3];
    const params = useMemo(
        () => ({
            userId,
            instituteId,
            from: windowEnd - range.ms,
            to: windowEnd,
            page,
            size: PAGE_SIZE,
        }),
        [userId, instituteId, windowEnd, range.ms, page]
    );

    const query = useQuery({
        ...getLoginSessionsQuery(params),
        // A pod that has not loaded the IP-location files yet answers LOADING; ask again every
        // 10 s (for up to about 3 minutes) so places appear without pressing Refresh.
        refetchInterval: (q) =>
            q.state.data?.location_status === 'LOADING' && q.state.dataUpdateCount < 18
                ? 10_000
                : false,
    });

    const pickRange = (id: RangeId) => {
        setRangeId(id);
        setPage(0);
        setWindowEnd(Date.now());
    };
    const refresh = () => {
        setWindowEnd(Date.now());
        void query.refetch();
    };

    return { query, rangeId, range, page, setPage, pickRange, refresh };
}

// ── Tab ───────────────────────────────────────────────────────────────────────

interface StudentLoginSessionsProps {
    userId: string;
    instituteId: string;
}

/**
 * Login Sessions tab: every login of this learner in this institute — IP, device, city —
 * with who is online now and when they were last active. Read-only. Shown only when the
 * role's Display Settings turn it on (Settings → Display Settings → Student Side View).
 */
export const StudentLoginSessions = ({ userId, instituteId }: StudentLoginSessionsProps) => {
    const { query, rangeId, range, page, setPage, pickRange, refresh } = useLoginSessions(
        userId,
        instituteId
    );
    const { data, isLoading, isFetching, error, refetch } = query;

    const toolbar = (
        <Toolbar rangeId={rangeId} onRange={pickRange} onRefresh={refresh} fetching={isFetching} />
    );

    if (isLoading) {
        return (
            <div className="flex flex-col gap-3">
                {toolbar}
                <ProfileSkeleton blocks={3} />
            </div>
        );
    }

    if (error || !data) {
        return (
            <div className="flex flex-col gap-3">
                {toolbar}
                <LoadError error={error} onRetry={() => void refetch()} />
            </div>
        );
    }

    const locating = data.location_status === 'LOADING';
    const active = data.active_sessions;

    return (
        <div className="flex flex-col gap-3">
            {toolbar}
            <SummaryHero summary={data.summary} />
            <SummaryStats
                summary={data.summary}
                activeCount={active.length}
                range={range}
                placesReady={data.location_status === 'READY'}
            />
            <LocationNote status={data.location_status} />
            {active.length > 0 && (
                <ProfileSectionCard
                    icon={ShieldCheck}
                    heading={`Active in the last 24 hours (${active.length})`}
                >
                    <SessionList sessions={active} locating={locating} keyPrefix="active-" />
                </ProfileSectionCard>
            )}
            <HistorySection
                sessions={data.sessions}
                total={data.total}
                page={page}
                onPage={setPage}
                range={range}
                locating={locating}
            />
            <Attribution />
        </div>
    );
};
