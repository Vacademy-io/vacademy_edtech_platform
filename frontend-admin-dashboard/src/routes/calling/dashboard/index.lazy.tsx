import { useEffect, useMemo, useState } from 'react';
import { createLazyFileRoute, Link } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { InsightStrip, StatStrip, type Insight } from '@/components/shared/crm-enhance';
import {
    fetchCallMetrics,
    fetchDispositionCounts,
    type CallLogScope,
} from '@/routes/audience-manager/call-log/-services/call-log-service';
import {
    fetchCallsDaily,
    fetchCallsHeatmap,
} from '@/routes/audience-manager/reports/-components/calling/calling-reports-service';
import { CallsCard } from '@/routes/dashboard/-components/crm/crm-cards';
import { BarRow } from '@/components/design-system/bar-row';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { Initials } from '@/components/design-system/initials';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import {
    CRM_RANGE_OPTIONS,
    formatNumber,
    formatPercent,
    formatTalkTime,
    isoDay,
    pctChange,
    type CrmRangeDays,
} from '@/routes/dashboard/-utils/crm-dashboard';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/calling/dashboard/')({
    component: CallingDashboardPage,
});

const STALE = 5 * 60 * 1000;

const dayShift = (d: Date, n: number) => {
    const x = new Date(d);
    x.setDate(x.getDate() + n);
    return x;
};

/**
 * Calling Dashboard: dials, connect rate, talk time, when calls connect and who is
 * calling — built only from the endpoints the Call Log page already uses, so every
 * number is scoped exactly like the Call Log (the caller's team for a counsellor).
 */
function CallingDashboardPage() {
    const { t } = useTranslation('crmPages');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(t('calling.title'));
    }, [setNavHeading, t]);

    const instituteId = getCurrentInstituteId() || '';
    const [days, setDays] = useState<CrmRangeDays>(30);
    const range = useMemo(() => {
        const today = new Date();
        const from = dayShift(today, -(days - 1));
        const prevTo = dayShift(from, -1);
        const prevFrom = dayShift(prevTo, -(days - 1));
        return {
            cur: { instituteId, fromDate: isoDay(from), toDate: isoDay(today) } as CallLogScope,
            prev: {
                instituteId,
                fromDate: isoDay(prevFrom),
                toDate: isoDay(prevTo),
            } as CallLogScope,
        };
    }, [days, instituteId]);
    const enabled = !!instituteId;
    const opts = { enabled, staleTime: STALE, refetchOnWindowFocus: false } as const;

    const metrics = useQuery({
        queryKey: ['calling-dash-metrics', range.cur],
        queryFn: () => fetchCallMetrics(range.cur, {}),
        ...opts,
    });
    const prev = useQuery({
        queryKey: ['calling-dash-metrics', range.prev],
        queryFn: () => fetchCallMetrics(range.prev, {}),
        ...opts,
    });
    const daily = useQuery({
        queryKey: ['calling-dash-daily', range.cur],
        queryFn: () => fetchCallsDaily(range.cur),
        ...opts,
    });
    const heat = useQuery({
        queryKey: ['calling-dash-heat', range.cur],
        queryFn: () => fetchCallsHeatmap(range.cur),
        ...opts,
    });
    const outcomes = useQuery({
        queryKey: ['calling-dash-outcomes', range.cur],
        queryFn: () => fetchDispositionCounts(range.cur, {}),
        ...opts,
    });

    const m = metrics.data;
    const p = prev.data;
    const loading = metrics.isLoading;
    const dialsSpark = daily.data?.days.map((d) => d.dials);
    const connectedSpark = daily.data?.days.map((d) => d.connected);

    const insights: Insight[] = [];
    if (m && m.missed_inbound_due > 0) {
        insights.push({
            key: 'missed',
            tone: 'danger',
            title: t('calling.insights.missed.title', {
                total: formatNumber(m.missed_inbound_due),
            }),
            text: t('calling.insights.missed.text'),
            href: '/audience-manager/call-log',
        });
    }
    if (m && m.callbacks_due > 0) {
        insights.push({
            key: 'callbacks',
            tone: 'warning',
            title: t('calling.insights.callbacks.title', { total: formatNumber(m.callbacks_due) }),
            text: t('calling.insights.callbacks.text'),
            href: '/audience-manager/call-log',
        });
    }
    // calls-daily groups by counsellor_user_id, so calls nobody owns (AI calls,
    // unattributed inbound) come back as one row with user_id and name null.
    // That row is not a counsellor: keep it out of the counsellor views.
    const counsellorRows = (daily.data?.by_counsellor ?? []).filter((c) => !!c.user_id);
    const top = [...counsellorRows].sort((a, b) => b.connected - a.connected)[0];
    if (top && top.connected > 0) {
        insights.push({
            key: 'top',
            tone: 'success',
            title: t('calling.insights.top.title', { name: top.name }),
            text: t('calling.insights.top.text', {
                total: formatNumber(top.connected),
                talk: formatTalkTime(top.talk_seconds),
            }),
        });
    }
    if (m && m.total_calls > 0 && m.ai_calls > 0) {
        insights.push({
            key: 'ai',
            tone: 'info',
            title: t('calling.insights.ai.title', {
                share: formatPercent(m.ai_calls, m.total_calls, 0),
            }),
            text: t('calling.insights.ai.text', { total: formatNumber(m.ai_calls) }),
            href: '/calling/ai-agents',
        });
    }

    const counsellors = [...counsellorRows]
        .sort((a, b) => b.dials - a.dials)
        .slice(0, 8);
    const maxDials = Math.max(1, ...counsellors.map((c) => c.dials));
    const disp = [...(outcomes.data ?? [])]
        .filter((d) => d.count > 0)
        .sort((a, b) => b.count - a.count)
        .slice(0, 8);
    const maxDisp = Math.max(1, ...disp.map((d) => d.count));
    // Nobody called: one message, not a page of empty cards.
    const quiet = !!m && m.total_calls === 0 && disp.length === 0 && counsellors.length === 0;

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-5">
                <PageHeader
                    title={t('calling.title')}
                    description={t('calling.subtitle')}
                    actions={
                        <Segmented
                            label={t('calling.period')}
                            options={CRM_RANGE_OPTIONS.map((d) => ({
                                value: d,
                                label: t('common.days', { count: d }),
                            }))}
                            value={days}
                            onChange={setDays}
                        />
                    }
                />

                <StatStrip
                    deltaTitle={t('common.vsPrevious')}
                    items={[
                        {
                            key: 'dials',
                            label: t('calling.stats.dials'),
                            value: m?.total_calls,
                            delta: m && p ? pctChange(m.total_calls, p.total_calls) : undefined,
                            spark: dialsSpark,
                            href: '/audience-manager/call-log',
                            loading,
                        },
                        {
                            key: 'connected',
                            label: t('calling.stats.connected'),
                            value: m
                                ? formatPercent(m.connected_calls, m.total_calls, 0)
                                : undefined,
                            detail: m?.total_calls
                                ? t('calling.stats.connectedDetail', {
                                      total: formatNumber(m.connected_calls),
                                  })
                                : undefined,
                            spark: connectedSpark,
                            loading,
                        },
                        {
                            key: 'talk',
                            label: t('calling.stats.talk'),
                            value: m ? formatTalkTime(m.total_talk_seconds) : undefined,
                            delta:
                                m && p
                                    ? pctChange(m.total_talk_seconds, p.total_talk_seconds)
                                    : undefined,
                            detail: m?.connected_calls
                                ? t('calling.stats.talkDetail', {
                                      avg: formatTalkTime(m.avg_talk_seconds),
                                  })
                                : undefined,
                            loading,
                        },
                        {
                            key: 'leads',
                            label: t('calling.stats.leads'),
                            value: m?.unique_leads,
                            detail: m?.inbound_calls
                                ? t('calling.stats.leadsDetail', {
                                      total: formatNumber(m.inbound_calls),
                                  })
                                : undefined,
                            loading,
                        },
                    ]}
                />
                <InsightStrip insights={insights} />

                {quiet ? (
                    <EmptyState
                        title={t('calling.empty')}
                        description={t('calling.emptyHint')}
                        action={
                            <MyButton asChild buttonType="secondary" scale="medium">
                                <Link to="/audience-manager/recent-leads">
                                    {t('calling.emptyAction')}
                                </Link>
                            </MyButton>
                        }
                    />
                ) : (
                    <>
                        <div className="grid gap-4 xl:grid-cols-2">
                            <CallsCard
                                hoursOnly
                                calls={{
                                    total: m?.total_calls ?? 0,
                                    connected: m?.connected_calls ?? 0,
                                    talk_seconds: m?.total_talk_seconds ?? 0,
                                    heatmap: (heat.data?.cells ?? []).map((c) => ({
                                        dow: c.dow,
                                        hour: c.hour,
                                        n: c.connected,
                                    })),
                                }}
                            />
                            <SectionCard
                                title={t('calling.outcomes.title')}
                                description={t('calling.outcomes.subtitle')}
                            >
                                {disp.length === 0 ? (
                                    <EmptyState compact title={t('calling.outcomes.empty')} />
                                ) : (
                                    disp.map((d) => (
                                        <BarRow
                                            key={d.key || 'none'}
                                            label={d.label || t('calling.outcomes.none')}
                                            value={d.count}
                                            max={maxDisp}
                                        />
                                    ))
                                )}
                            </SectionCard>
                        </div>

                        {counsellors.length > 0 && (
                            <SectionCard
                                title={t('calling.byCounsellor.title')}
                                description={t('calling.byCounsellor.subtitle')}
                            >
                                <div className="grid gap-x-8 gap-y-3 md:grid-cols-2">
                                    {counsellors.map((c) => (
                                        <div
                                            key={c.user_id}
                                            className="flex min-w-0 items-center gap-3"
                                        >
                                            <Initials name={c.name} className="size-8" />
                                            <BarRow
                                                stacked
                                                label={c.name}
                                                value={c.dials}
                                                max={maxDials}
                                                part={c.connected}
                                                hint={
                                                    c.connect_rate === null
                                                        ? undefined
                                                        : t('calling.byCounsellor.connected', {
                                                              rate: `${Math.round(c.connect_rate)}%`,
                                                          })
                                                }
                                                className="min-w-0 flex-1 py-0"
                                            />
                                        </div>
                                    ))}
                                </div>
                            </SectionCard>
                        )}
                    </>
                )}
            </div>
        </LayoutContainer>
    );
}
