/**
 * Presentational blocks for the session detail page.
 *
 * Split out of `$sessionId.tsx` (2,400+ lines) so the new layout can be read
 * and tested on its own. Everything here is presentation only — no fetching,
 * no navigation decisions — except the single avatar lookup in
 * {@link AssignedTeacherCard}, which is one call for one person.
 */
import { useEffect, useState, type ReactNode } from 'react';
import { Initials } from '@/components/design-system/initials';
import { Meter } from '@/components/design-system/meter';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { cn } from '@/lib/utils';
import { getPublicUrl } from '@/services/upload_file';

interface Instructor {
    user_id: string;
    full_name?: string | null;
    email?: string | null;
    profile_pic_file_id?: string | null;
}

interface PackageSessionDetail {
    package_session_id: string;
    package_name: string;
    level_name: string;
    session_name: string;
}

const TIME_TONE: Record<string, StatusTone> = { Live: 'danger', Upcoming: 'brand' };

/** 'Live' | 'Upcoming' | 'Past', already resolved by the caller. */
export function SessionTimePill({ status }: { status?: string | null }) {
    if (!status) return null;
    return <StatusPill tone={TIME_TONE[status] ?? 'neutral'}>{status}</StatusPill>;
}

/** One fact about the class: what it is, and under it the answer. */
export function Fact({
    label,
    className,
    children,
}: {
    label: string;
    className?: string;
    children: ReactNode;
}) {
    return (
        <div className={cn('min-w-0', className)}>
            <dt className="text-caption text-neutral-600">{label}</dt>
            <dd className="mt-0.5 break-words text-body font-medium text-neutral-900">{children}</dd>
        </div>
    );
}

/** One class on the timetable: when it is, how long it runs, and the way in. */
export function ClassTimeRow({
    when,
    minutes,
    live = false,
    action,
}: {
    when: ReactNode;
    minutes?: string | number | null;
    live?: boolean;
    action?: ReactNode;
}) {
    return (
        <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
            <div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
                <span className="text-body font-medium tabular-nums text-neutral-900">{when}</span>
                {minutes ? (
                    <span className="text-caption tabular-nums text-neutral-600">
                        {minutes} mins
                    </span>
                ) : null}
                {live && <SessionTimePill status="Live" />}
            </div>
            {action}
        </div>
    );
}

interface ClassDefaults {
    default_class_link?: string | null;
    defaultClassName?: string | null;
    learner_button_config?: {
        text: string;
        url: string;
        background_color: string;
        text_color: string;
        visible: boolean;
    } | null;
}

/** What a day's classes share: the class they open and the button learners see. */
export function DefaultClassFacts({
    session,
    labels,
}: {
    session?: ClassDefaults;
    labels: { name: string; link: string; button: string };
}) {
    const link = session?.default_class_link;
    const button = session?.learner_button_config;
    if (!link && !button?.visible) return null;
    return (
        <dl className="grid gap-x-8 gap-y-3 rounded-lg bg-neutral-50 p-3 sm:grid-cols-2">
            {session?.defaultClassName && <Fact label={labels.name}>{session.defaultClassName}</Fact>}
            {link && (
                <Fact label={labels.link}>
                    <a
                        href={link}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="break-all text-primary-600 underline-offset-4 hover:underline"
                    >
                        {link}
                    </a>
                </Fact>
            )}
            {button?.visible && (
                <Fact label={labels.button} className="sm:col-span-2">
                    <span className="flex flex-wrap items-center gap-2">
                        <span
                            className="inline-block rounded-md px-2.5 py-1 text-caption font-medium"
                            // design-lint-ignore: the institute picked these two colours
                            style={{
                                backgroundColor: button.background_color,
                                color: button.text_color,
                            }}
                        >
                            {button.text}
                        </span>
                        <span className="break-all text-caption font-normal text-neutral-600">
                            {button.url}
                        </span>
                    </span>
                </Fact>
            )}
        </dl>
    );
}

/**
 * "Assigned Teacher".
 *
 * The instructor has been on the detail response all along
 * (`GetSessionByIdService` sets it) — this page just never rendered it.
 *
 * The subtitle is the instructor's email rather than a job title: the DTO
 * carries no designation, and inventing one would put a label on screen that
 * nothing in the system can keep true.
 *
 * Renders nothing when nobody is assigned — a card whose whole content is a
 * greyed-out "Not assigned" is noise. Somebody assigned but unnamed still
 * renders, because that is a data problem worth seeing.
 */
export function AssignedTeacherCard({
    instructors,
    label,
    unknownLabel,
}: {
    instructors?: Instructor[] | null;
    label: string;
    unknownLabel: string;
}) {
    const assigned = instructors ?? [];
    const named = assigned.filter((i) => !!i?.full_name?.trim());
    const lead = named[0];
    const leadName = lead?.full_name?.trim() ?? '';
    const extra = named.length - 1;

    const [avatarUrl, setAvatarUrl] = useState<string>('');
    const fileId = lead?.profile_pic_file_id ?? '';

    useEffect(() => {
        let cancelled = false;
        if (!fileId) {
            setAvatarUrl('');
            return;
        }
        (async () => {
            try {
                const url = await getPublicUrl(fileId);
                if (!cancelled) setAvatarUrl(url || '');
            } catch {
                if (!cancelled) setAvatarUrl('');
            }
        })();
        return () => {
            cancelled = true;
        };
    }, [fileId]);

    if (!assigned.length) return null;

    return (
        <SectionCard title={label}>
            <div className="flex items-center gap-3">
                {avatarUrl ? (
                    <img
                        src={avatarUrl}
                        alt=""
                        className="size-10 shrink-0 rounded-full object-cover"
                    />
                ) : (
                    <Initials name={leadName} className="size-10" />
                )}
                <div className="min-w-0">
                    <div
                        className={cn(
                            'truncate text-body font-medium',
                            leadName ? 'text-neutral-900' : 'text-neutral-600'
                        )}
                    >
                        {leadName || unknownLabel}
                        {extra > 0 ? (
                            <span className="font-normal text-neutral-600"> +{extra}</span>
                        ) : null}
                    </div>
                    {lead?.email ? (
                        <div className="truncate text-caption text-neutral-600" title={lead.email}>
                            {lead.email}
                        </div>
                    ) : null}
                </div>
            </div>
        </SectionCard>
    );
}

/**
 * "Associated Batches" summary — count plus chips, overflow behind a toggle.
 *
 * "+N more" is a button, not a label: it used to be a plain <span>, so on a
 * session with seven batches you could click it all day and never see the other
 * four.
 *
 * Expanding shows every batch and lets the card grow. A capped scroll area was
 * tried and removed: macOS hides overlay scrollbars, so two batches sat below
 * the fold with nothing on screen saying they were there — worse than the
 * unclickable badge it replaced. Height only grows when you ask it to; the
 * collapsed card is what keeps a seven-batch session compact by default.
 */
export function LinkedBatchesCard({
    batches,
    label,
    linkedLabel,
    maxVisible = 3,
}: {
    batches: PackageSessionDetail[];
    label: string;
    /** e.g. "3 batches linked" — already pluralised by the caller. */
    linkedLabel: string;
    maxVisible?: number;
}) {
    const [expanded, setExpanded] = useState(false);
    const visible = expanded ? batches : batches.slice(0, maxVisible);
    const hidden = batches.length - Math.min(maxVisible, batches.length);
    const toggle =
        'rounded-md px-1.5 py-0.5 text-caption font-medium text-primary-600 hover:bg-primary-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring';

    return (
        <SectionCard title={label} description={linkedLabel}>
            {batches.length > 0 && (
                <div className="flex flex-wrap items-center gap-1.5">
                    {visible.map((b) => (
                        <span
                            key={b.package_session_id}
                            className="max-w-xs truncate rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700"
                            title={`${b.level_name} ${b.package_name}`}
                        >
                            {`${b.level_name} ${b.package_name}`.trim()}
                        </span>
                    ))}
                    {!expanded && hidden > 0 ? (
                        <button type="button" className={toggle} onClick={() => setExpanded(true)}>
                            +{hidden} more
                        </button>
                    ) : null}
                    {expanded ? (
                        <button type="button" className={toggle} onClick={() => setExpanded(false)}>
                            Show less
                        </button>
                    ) : null}
                </div>
            )}
        </SectionCard>
    );
}

/**
 * Registered / Attended / Attendance-rate.
 *
 * Rate is computed from the same rows the table below renders, so the headline
 * number and the list can never disagree. With nobody registered the rate is 0,
 * not NaN.
 */
export function AttendanceStatTiles({
    registered,
    attended,
    labels,
}: {
    registered: number;
    attended: number;
    labels: { registered: string; attended: string; rate: string };
}) {
    const rate = registered > 0 ? Math.round((attended / registered) * 100) : 0;
    return (
        <StatStrip columns={3} compact>
            <Stat label={labels.registered} value={registered} />
            <Stat label={labels.attended} value={attended} />
            <Stat label={labels.rate} value={`${rate}%`}>
                <Meter value={rate} className="mt-2" />
            </Stat>
        </StatStrip>
    );
}
