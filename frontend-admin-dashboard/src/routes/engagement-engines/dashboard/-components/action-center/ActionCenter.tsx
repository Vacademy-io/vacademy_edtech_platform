import { useCallback, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    ArrowClockwise,
    CalendarCheck,
    CaretDown,
    ChatCircleText,
    ChatsCircle,
    CheckCircle,
    Handshake,
    PhoneCall,
    Play,
    Trophy,
    UserFocus,
    WarningCircle,
    WhatsappLogo,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    InsightStrip,
    StatStrip,
    type Insight,
    type StatItem,
} from '@/components/shared/crm-enhance';
import { useIsInstituteAdmin } from '@/components/shared/crm-enhance/group-dashboard-shell';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { SidebarProvider } from '@/components/ui/sidebar';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import { pctChange } from '@/routes/dashboard/-utils/crm-dashboard';
import { StudentSidebar } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-side-view';
import { SectionCard } from '@/routes/study-library/live-session/-components/dashboard/dashboard-charts';
import {
    useActionCenter,
    useRefreshActionCenter,
    type ActionCenterCallCause,
    type ActionCenterCard,
    type ActionCenterDays,
    type ActionCenterPipeline,
    type ActionCenterTask,
} from '@/services/engagement-action-center';
import { StudentSidebarProvider } from '@/routes/manage-students/students-list/-providers/student-sidebar-provider';
import { useOpenLeadProfile } from '../../outcomes/-hooks/use-open-lead-profile';
import { formatDateTime } from '@/lib/formatters';

const PERIODS: ActionCenterDays[] = [1, 7, 30];
const LEAD_SHEET_STYLE = { ['--sidebar-width' as string]: '565px' };

const CARD_ICON: Record<string, StatItem['icon']> = {
    interested: UserFocus,
    demosBooked: CalendarCheck,
    demosHeld: Handshake,
    demoResults: CheckCircle,
    replies: ChatsCircle,
    positiveReplies: ChatCircleText,
    whatsappPositive: WhatsappLogo,
    answered: CheckCircle,
    won: Trophy,
};

const TASK_TONE: Record<string, string> = {
    SENSITIVE_REPLY: 'bg-danger-50 text-danger-700',
    INTERESTED_NOT_CONTACTED: 'bg-warning-50 text-warning-700',
    UNANSWERED_REPLY: 'bg-warning-50 text-warning-700',
    DEMO_RESULT_PENDING: 'bg-info-50 text-info-700',
    NO_NEXT_STEP: 'bg-info-50 text-info-700',
};

/**
 * The Action Center, folded on top of the Engagement Dashboard's overview: closed by default, and
 * opened when someone wants to see it. What a person has to do (each row opens the lead), the
 * headline numbers against the period before, the demo pipeline, why AI calls end, what has
 * stopped and what to change. Its data is fetched only once it is opened.
 */
export function ActionCenterPanel() {
    const { t } = useTranslation('engagementActionCenter');
    const [open, setOpen] = useState(false);
    return (
        <Collapsible open={open} onOpenChange={setOpen}>
            <CollapsibleTrigger asChild>
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    // A row that opens: the outline of the cards around it, not of a button.
                    className="h-auto w-full justify-between gap-2 rounded-xl border-neutral-200 bg-card py-2 shadow-none"
                >
                    <span className="flex flex-col items-start text-start">
                        <span className="font-semibold">{t('title')}</span>
                        <span className="text-caption font-normal text-neutral-500">
                            {open ? t('panel.hide') : t('panel.show')}
                        </span>
                    </span>
                    <CaretDown
                        size={16}
                        aria-hidden="true"
                        className={cn('shrink-0 transition-transform', open && 'rotate-180')}
                    />
                </MyButton>
            </CollapsibleTrigger>
            <CollapsibleContent className="pt-4">
                {/* Mounted only when open, so a closed panel costs no request. The lead side
                    sheet's context: the dashboard is not inside the layout that provides it. */}
                {open && (
                    <StudentSidebarProvider>
                        <ActionCenterBody />
                    </StudentSidebarProvider>
                )}
            </CollapsibleContent>
        </Collapsible>
    );
}

function ActionCenterBody() {
    const { t } = useTranslation('engagementActionCenter');
    const isAdmin = useIsInstituteAdmin();
    const instituteId = getCurrentInstituteId() ?? '';
    const [days, setDays] = useState<ActionCenterDays>(1);
    const q = useActionCenter(instituteId, days, isAdmin);
    const { refresh, refreshing } = useRefreshActionCenter(instituteId, days);
    const [sheetOpen, setSheetOpen] = useState(false);
    const openSheet = useCallback(() => setSheetOpen(true), []);
    const openLead = useOpenLeadProfile(openSheet);
    // While another period loads, the last one's numbers are not shown as this one's.
    const data = q.isPlaceholderData ? undefined : q.data;
    const loading = q.isLoading || q.isPlaceholderData;

    const stats = useMemo<StatItem[]>(
        () =>
            (data?.headline ?? []).map((c: ActionCenterCard) => ({
                key: c.key,
                label: t(`card.${c.key}.label`, { defaultValue: c.key }),
                value: c.value,
                delta: pctChange(c.value, c.previous),
                icon: CARD_ICON[c.key] ?? ChatsCircle,
                tint: c.warn > 0 ? 'warning' : 'primary',
                detail: cardDetail(c, t),
                hint: t(`card.${c.key}.hint`, { defaultValue: '' }) || undefined,
                loading,
            })),
        [data, loading, t]
    );

    const health: Insight[] = (data?.health ?? []).map((h, i) => ({
        key: `${h.stage}-${h.engineId ?? i}`,
        tone: h.stage === 'AUTOPILOT_PAUSED' ? 'warning' : 'danger',
        title: h.engineName
            ? `${h.engineName}: ${t(`health.${h.stage}.title`, { defaultValue: h.stage })}`
            : t(`health.${h.stage}.title`, { defaultValue: h.stage }),
        text: t(`health.${h.stage}.text`, {
            count: h.count,
            reason: h.reason && h.reason !== 'NOT_DIALLED' ? h.reason : '',
            defaultValue: h.reason ?? '',
        }),
        href: h.engineId ? `/engagement-engines/${h.engineId}` : undefined,
    }));

    const advice: Insight[] = (data?.recommendations ?? []).map((a) => ({
        key: a.key,
        tone: a.key.startsWith('CALLS_TECHNICAL') ? 'danger' : 'info',
        title: t(`advice.${a.key}.title`, { defaultValue: a.key }),
        text: t(`advice.${a.key}.text`, {
            count: a.count,
            affected: a.affected,
            defaultValue: '',
        }),
        href: adviceLink(a.key),
    }));

    const handleRefresh = async () => {
        try {
            await refresh();
        } catch {
            toast.error(t('refreshFailed'));
        }
    };

    return (
        <>
            <SidebarProvider
                style={LEAD_SHEET_STYLE}
                defaultOpen={false}
                open={sheetOpen}
                onOpenChange={setSheetOpen}
            >
                <div className="flex min-w-0 flex-1 flex-col gap-4">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                        <Tabs
                            value={String(days)}
                            onValueChange={(v) =>
                                setDays(
                                    (PERIODS.find((p) => String(p) === v) ?? 1) as ActionCenterDays
                                )
                            }
                        >
                            <TabsList aria-label={t('period.label')}>
                                {PERIODS.map((p) => (
                                    <TabsTrigger key={p} value={String(p)}>
                                        {t(`period.d${p}`)}
                                    </TabsTrigger>
                                ))}
                            </TabsList>
                        </Tabs>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={refreshing}
                            onClick={handleRefresh}
                        >
                            <ArrowClockwise className="size-3.5" />
                            {t('refresh')}
                        </MyButton>
                    </div>

                    {q.isError && !data ? (
                        <div className="flex items-center gap-2 rounded-lg border border-danger-100 bg-danger-50 p-4 text-danger-700">
                            <WarningCircle className="size-4" />
                            <span className="text-body">{t('loadFailed')}</span>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => q.refetch()}
                            >
                                {t('retry')}
                            </MyButton>
                        </div>
                    ) : (
                        <>
                            {health.length > 0 && <InsightStrip insights={health} />}

                            <SectionCard
                                title={t('needsYou.title', { count: data?.needsYou.length ?? 0 })}
                                subtitle={t('needsYou.subtitle')}
                            >
                                <NeedsYouList
                                    tasks={data?.needsYou ?? []}
                                    loading={loading}
                                    onOpen={(task) =>
                                        openLead({
                                            userId: task.leadUserId,
                                            audienceResponseId: task.leadRowId,
                                            leadName: task.leadName,
                                            email: null,
                                            phone: null,
                                        })
                                    }
                                />
                            </SectionCard>

                            <StatStrip items={stats} deltaTitle={t(`period.vs${days}`)} />

                            {data && <DemoPipeline p={data.demoPipeline} />}

                            {advice.length > 0 && <InsightStrip insights={advice} />}

                            {data && data.callCauses.length > 0 && (
                                <SectionCard
                                    title={t('calls.title')}
                                    subtitle={t('calls.subtitle')}
                                >
                                    <CallCauses causes={data.callCauses} />
                                </SectionCard>
                            )}

                            {data && data.positiveReplies.length > 0 && (
                                <SectionCard
                                    title={t('positive.title', {
                                        count: data.positiveReplies.length,
                                    })}
                                    subtitle={t('positive.subtitle')}
                                >
                                    <div className="flex flex-col divide-y divide-neutral-100">
                                        {data.positiveReplies.slice(0, 50).map((p) => (
                                            <button
                                                key={p.actionId}
                                                type="button"
                                                onClick={() =>
                                                    openLead({
                                                        userId: p.leadUserId,
                                                        audienceResponseId: p.leadRowId,
                                                        leadName: p.leadName,
                                                        email: null,
                                                        phone: null,
                                                    })
                                                }
                                                className="flex items-center gap-3 px-2 py-2 text-left hover:bg-neutral-50"
                                            >
                                                <span className="min-w-0 flex-1 truncate font-medium text-neutral-900">
                                                    <span className="text-body">
                                                        {p.leadName || t('aLead')}
                                                    </span>
                                                </span>
                                                <span className="text-caption text-neutral-500">
                                                    {t(`channel.${p.channel}`, {
                                                        defaultValue: p.channel ?? '',
                                                    })}
                                                </span>
                                                <span className="text-caption text-neutral-600">
                                                    {t(`label.${p.label}`, {
                                                        defaultValue: p.label ?? '',
                                                    })}
                                                </span>
                                                <span
                                                    className={cn(
                                                        'rounded-full px-2 py-0.5',
                                                        p.status === 'OPEN' || p.status === 'ACKED'
                                                            ? 'bg-warning-50 text-warning-700'
                                                            : 'bg-success-50 text-success-700'
                                                    )}
                                                >
                                                    <span className="text-caption">
                                                        {t(`replyStatus.${p.status}`, {
                                                            defaultValue: p.status ?? '',
                                                        })}
                                                    </span>
                                                </span>
                                                <span className="w-32 truncate text-caption text-neutral-500">
                                                    {p.ownerName ?? ''}
                                                </span>
                                            </button>
                                        ))}
                                    </div>
                                </SectionCard>
                            )}
                        </>
                    )}
                </div>
                <StudentSidebar defaultLeadProfile />
            </SidebarProvider>
        </>
    );
}

function cardDetail(
    c: ActionCenterCard,
    t: (k: string, o?: Record<string, unknown>) => string
): string | undefined {
    const parts = Object.entries(c.parts ?? {}).filter(([, v]) => v > 0);
    const text = parts.map(([k, v]) => `${t(`part.${k}`, { defaultValue: k })} ${v}`).join(' · ');
    const warn = c.warn > 0 ? t(`card.${c.key}.warn`, { count: c.warn, defaultValue: '' }) : '';
    return [text, warn].filter(Boolean).join(' · ') || undefined;
}

function adviceLink(key: string): string | undefined {
    if (key === 'ANSWER_REPLIES') return '/engagement-engines/inbox';
    if (key === 'UPLOAD_PRICE_SHEET' || key === 'UPLOAD_BROCHURE' || key === 'ADD_TO_BRIEF') {
        return '/engagement-engines';
    }
    return undefined;
}

function NeedsYouList({
    tasks,
    loading,
    onOpen,
}: {
    tasks: ActionCenterTask[];
    loading: boolean;
    onOpen: (task: ActionCenterTask) => void;
}) {
    const { t } = useTranslation('engagementActionCenter');
    if (loading) return <p className="px-2 py-3 text-caption text-neutral-500">{t('loading')}</p>;
    if (tasks.length === 0) {
        return (
            <p className="flex items-center gap-2 px-2 py-3 text-success-700">
                <CheckCircle className="size-4" />
                <span className="text-body">{t('needsYou.empty')}</span>
            </p>
        );
    }
    return (
        <div className="flex flex-col divide-y divide-neutral-100">
            {tasks.map((task, i) => (
                <div
                    key={`${task.kind}-${task.actionId ?? task.leadRowId ?? i}`}
                    className="flex items-center gap-3 px-2 py-2.5"
                >
                    <span
                        className={cn(
                            'shrink-0 rounded-full px-2 py-0.5',
                            TASK_TONE[task.kind] ?? 'bg-neutral-100 text-neutral-600'
                        )}
                    >
                        <span className="text-caption">
                            {t(`task.${task.kind}`, { defaultValue: task.kind })}
                        </span>
                    </span>
                    <div className="min-w-0 flex-1">
                        <p className="truncate font-medium text-neutral-900">
                            <span className="text-body">{task.leadName || t('aLead')}</span>
                        </p>
                        <p className="truncate text-neutral-500">
                            <span className="text-caption">
                                {[
                                    task.ownerName
                                        ? t('owner', { name: task.ownerName })
                                        : t('noOwner'),
                                    task.channel
                                        ? t(`channel.${task.channel}`, {
                                              defaultValue: task.channel,
                                          })
                                        : null,
                                    task.since ? formatDateTime(task.since) : null,
                                    task.detail,
                                ]
                                    .filter(Boolean)
                                    .join(' · ')}
                            </span>
                        </p>
                    </div>
                    {task.actionId &&
                    (task.kind === 'UNANSWERED_REPLY' || task.kind === 'SENSITIVE_REPLY') ? (
                        <a
                            href={`/engagement-engines/inbox?task=${encodeURIComponent(task.actionId)}`}
                            className="shrink-0 rounded-md border border-neutral-200 px-3 py-1.5 text-caption font-medium text-neutral-700 hover:border-primary-300 hover:text-primary-600"
                        >
                            {t('answer')}
                        </a>
                    ) : null}
                    {(task.leadRowId || task.leadUserId) && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() => onOpen(task)}
                        >
                            {task.kind === 'DEMO_RESULT_PENDING' || task.kind === 'NO_NEXT_STEP'
                                ? t('update')
                                : t('open')}
                        </MyButton>
                    )}
                </div>
            ))}
        </div>
    );
}

function DemoPipeline({ p }: { p: ActionCenterPipeline }) {
    const { t } = useTranslation('engagementActionCenter');
    const steps: { key: string; value: number }[] = [
        { key: 'booked', value: p.booked },
        { key: 'held', value: p.held },
        { key: 'positive', value: p.positive },
        { key: 'proposal', value: p.proposal },
        { key: 'won', value: p.won },
    ];
    const misses: { key: string; value: number }[] = [
        { key: 'noShow', value: p.noShow },
        { key: 'needsTime', value: p.needsTime },
        { key: 'notInterested', value: p.notInterested },
        { key: 'resultPending', value: p.resultPending },
        { key: 'noNextStep', value: p.noNextStep },
    ];
    return (
        <SectionCard title={t('pipeline.title')} subtitle={t('pipeline.subtitle')}>
            <div className="flex flex-wrap items-stretch gap-2">
                {steps.map((s, i) => (
                    <div key={s.key} className="flex items-center gap-2">
                        <div className="min-w-24 rounded-lg border border-neutral-200 px-3 py-2">
                            <p className="font-semibold tabular-nums text-neutral-900">
                                <span className="text-h3">{s.value}</span>
                            </p>
                            <p className="text-caption text-neutral-500">
                                {t(`pipeline.${s.key}`)}
                            </p>
                        </div>
                        {i < steps.length - 1 && <span className="text-neutral-500">→</span>}
                    </div>
                ))}
            </div>
            <div className="mt-3 flex flex-wrap gap-2">
                {misses.map((m) => (
                    <span
                        key={m.key}
                        className={cn(
                            'rounded-full px-2.5 py-1',
                            (m.key === 'resultPending' || m.key === 'noNextStep') && m.value > 0
                                ? 'bg-danger-50 text-danger-700'
                                : 'bg-neutral-100 text-neutral-600'
                        )}
                    >
                        <span className="text-caption">
                            {t(`pipeline.${m.key}`)}: {m.value}
                        </span>
                    </span>
                ))}
            </div>
        </SectionCard>
    );
}

function CallCauses({ causes }: { causes: ActionCenterCallCause[] }) {
    const { t } = useTranslation('engagementActionCenter');
    return (
        <div className="flex flex-col divide-y divide-neutral-100">
            {causes.map((c) => (
                <div key={c.bucket} className="flex flex-col gap-1.5 px-2 py-2.5">
                    <div className="flex items-center gap-3">
                        <PhoneCall className="size-4 shrink-0 text-neutral-400" />
                        <span className="min-w-0 flex-1 font-medium text-neutral-900">
                            <span className="text-body">
                                {t(`bucket.${c.bucket}.title`, { defaultValue: c.bucket })}
                            </span>
                        </span>
                        <span className="tabular-nums text-neutral-900">
                            <span className="text-body">{c.count}</span>
                        </span>
                        <span className="w-14 text-right tabular-nums text-neutral-500">
                            <span className="text-caption">{c.share}%</span>
                        </span>
                    </div>
                    <p className="ps-7 text-caption text-neutral-500">
                        {t(`bucket.${c.bucket}.fix`, { defaultValue: '' })}
                    </p>
                    {c.samples.length > 0 && (
                        <div className="flex flex-wrap gap-2 ps-7">
                            {c.samples.map((s, i) =>
                                s.recordingUrl ? (
                                    <a
                                        key={i}
                                        href={s.recordingUrl}
                                        target="_blank"
                                        rel="noopener noreferrer"
                                        title={s.summary ?? undefined}
                                        className="inline-flex items-center gap-1 rounded-md border border-neutral-200 px-2 py-1 text-caption text-neutral-700 hover:border-primary-300 hover:text-primary-600"
                                    >
                                        <Play className="size-3" />
                                        {s.leadName || t('aLead')}
                                        {s.seconds != null ? ` · ${s.seconds}s` : ''}
                                    </a>
                                ) : null
                            )}
                        </div>
                    )}
                </div>
            ))}
        </div>
    );
}
