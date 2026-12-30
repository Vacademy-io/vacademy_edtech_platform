import { useCallback, useMemo, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowClockwise } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    GroupDashboardShell,
    useIsInstituteAdmin,
} from '@/components/shared/crm-enhance/group-dashboard-shell';
import { SidebarProvider } from '@/components/ui/sidebar';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import { StudentSidebar } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-side-view';
import { StudentSidebarProvider } from '@/routes/manage-students/students-list/-providers/student-sidebar-provider';
import { useHeldBack, type HeldBackRow } from '@/services/engagement-held-back';
import { useOpenLeadProfile } from '../../outcomes/-hooks/use-open-lead-profile';
import { DashboardActions } from '../DashboardActions';

const LEAD_SHEET_STYLE = { ['--sidebar-width' as string]: '565px' };

/** The order reasons are shown in: what a person can act on first. */
const REASON_ORDER = [
    'CONTACT_LIMIT',
    'CALL_WAITING',
    'CALL_SKIPPED',
    'WAITING_ACTION',
    'OTHER_ENGINE',
    'CAMPAIGN_GAP',
    'ENGINE_LIMIT',
    'SEQUENCE_DONE',
    'NO_CHANNEL',
];

const REASON_TONE: Record<string, string> = {
    CONTACT_LIMIT: 'bg-warning-50 text-warning-700',
    CALL_WAITING: 'bg-primary-50 text-primary-700',
    CALL_SKIPPED: 'bg-danger-50 text-danger-700',
    WAITING_ACTION: 'bg-warning-50 text-warning-700',
    NO_CHANNEL: 'bg-danger-50 text-danger-700',
};

const when = (iso: string | null, locale: string) =>
    iso
        ? new Date(iso).toLocaleString(locale, {
              day: 'numeric',
              month: 'short',
              hour: 'numeric',
              minute: '2-digit',
          })
        : null;

/**
 * Held back: every lead an engine is not contacting right now (the weekly limit, the gap between AI
 * calls, another engine reaching them, a campaign the same day, a draft still waiting, a finished
 * sequence), why, and when it is contacted next. Skipped engine calls of the last 7 days too.
 * Admins only, like the other views. A lead opens its side sheet.
 */
export function HeldBackPage({ viewSwitch }: { viewSwitch: ReactNode }) {
    const { t: tCrm } = useTranslation('crmPages');
    const { t } = useTranslation('engagementHeldBack');
    const isAdmin = useIsInstituteAdmin();
    return (
        <GroupDashboardShell
            title={tCrm('engageDash.title')}
            subtitle={t('subtitle')}
            isAdmin={isAdmin}
            isLoading={false}
            isError={false}
            actions={<DashboardActions viewSwitch={viewSwitch} />}
        >
            {/* The lead side sheet's context: the dashboard is not inside the layout that provides it. */}
            <StudentSidebarProvider>
                <HeldBackBody enabled={isAdmin} />
            </StudentSidebarProvider>
        </GroupDashboardShell>
    );
}

function HeldBackBody({ enabled }: { enabled: boolean }) {
    const { t, i18n } = useTranslation('engagementHeldBack');
    const instituteId = getCurrentInstituteId() ?? '';
    const q = useHeldBack(instituteId, enabled);
    const [reason, setReason] = useState<string | null>(null);
    const [engineId, setEngineId] = useState<string | null>(null);
    const [sheetOpen, setSheetOpen] = useState(false);
    const openSheet = useCallback(() => setSheetOpen(true), []);
    const openLead = useOpenLeadProfile(openSheet);
    const locale = i18n.language || 'en';

    const counts = q.data?.counts ?? {};
    const reasons = useMemo(() => {
        const known = REASON_ORDER.filter((r) => (counts[r] ?? 0) > 0);
        const other = Object.keys(counts).filter(
            (r) => !REASON_ORDER.includes(r) && (counts[r] ?? 0) > 0
        );
        return [...known, ...other];
    }, [counts]);
    const total = reasons.reduce((sum, r) => sum + (counts[r] ?? 0), 0);

    const engines = useMemo(() => {
        const seen = new Map<string, string>();
        for (const r of q.data?.rows ?? []) {
            if (r.engineId && !seen.has(r.engineId))
                seen.set(r.engineId, r.engineName ?? r.engineId);
        }
        return [...seen.entries()];
    }, [q.data]);

    const rows = useMemo(
        () =>
            (q.data?.rows ?? []).filter(
                (r) => (!reason || r.reason === reason) && (!engineId || r.engineId === engineId)
            ),
        [q.data, reason, engineId]
    );

    const chip = (active: boolean) =>
        cn(
            'rounded-full border px-3 py-1 text-caption',
            active
                ? 'border-primary-500 bg-primary-50 text-primary-700'
                : 'border-neutral-200 bg-white text-neutral-700 hover:border-primary-300'
        );

    return (
        <SidebarProvider
            style={LEAD_SHEET_STYLE}
            defaultOpen={false}
            open={sheetOpen}
            onOpenChange={setSheetOpen}
        >
            <div className="flex min-w-0 flex-1 flex-col gap-4">
                <div className="flex flex-wrap items-start justify-between gap-2">
                    <p className="max-w-3xl text-caption text-neutral-600">{t('intro')}</p>
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        onClick={() => q.refetch()}
                        disable={q.isFetching}
                    >
                        <ArrowClockwise size={14} className={cn(q.isFetching && 'animate-spin')} />
                        <span className="text-caption">{t('refresh')}</span>
                    </MyButton>
                </div>

                {/* Why, with how many: one click filters the list. */}
                <div className="flex flex-wrap gap-2" role="group" aria-label={t('reasonsLabel')}>
                    <button
                        type="button"
                        className={chip(reason === null)}
                        onClick={() => setReason(null)}
                    >
                        {t('all', { count: total })}
                    </button>
                    {reasons.map((r) => (
                        <button
                            key={r}
                            type="button"
                            className={chip(reason === r)}
                            onClick={() => setReason(reason === r ? null : r)}
                        >
                            {t(`reason.${r}.label`, { defaultValue: r })} · {counts[r]}
                        </button>
                    ))}
                </div>

                {engines.length > 1 && (
                    <div
                        className="flex flex-wrap gap-2"
                        role="group"
                        aria-label={t('enginesLabel')}
                    >
                        <button
                            type="button"
                            className={chip(engineId === null)}
                            onClick={() => setEngineId(null)}
                        >
                            {t('allEngines')}
                        </button>
                        {engines.map(([id, name]) => (
                            <button
                                key={id}
                                type="button"
                                className={chip(engineId === id)}
                                onClick={() => setEngineId(engineId === id ? null : id)}
                            >
                                {name}
                            </button>
                        ))}
                    </div>
                )}

                {q.isLoading ? (
                    <p className="text-caption text-neutral-500">{t('loading')}</p>
                ) : q.isError ? (
                    <p className="text-caption text-danger-600" role="alert">
                        {t('loadFailed')}
                    </p>
                ) : rows.length === 0 ? (
                    <p className="rounded-lg border border-dashed border-neutral-200 p-6 text-center text-caption text-neutral-500">
                        {t('empty')}
                    </p>
                ) : (
                    <div className="overflow-x-auto rounded-lg border border-neutral-200">
                        <table className="w-full min-w-[760px] text-left">
                            <thead className="bg-neutral-50 text-caption text-neutral-500">
                                <tr>
                                    <th className="px-3 py-2 font-medium">{t('col.lead')}</th>
                                    <th className="px-3 py-2 font-medium">{t('col.engine')}</th>
                                    <th className="px-3 py-2 font-medium">{t('col.why')}</th>
                                    <th className="px-3 py-2 font-medium">{t('col.next')}</th>
                                    <th className="px-3 py-2 font-medium">{t('col.since')}</th>
                                </tr>
                            </thead>
                            <tbody>
                                {rows.map((r, i) => (
                                    <HeldRow
                                        key={`${r.kind}-${r.leadRowId ?? i}-${r.engineId ?? ''}-${i}`}
                                        row={r}
                                        locale={locale}
                                        onOpen={() =>
                                            openLead({
                                                userId: r.leadUserId,
                                                audienceResponseId: r.leadRowId,
                                                leadName: r.name,
                                                email: null,
                                                phone: null,
                                            })
                                        }
                                    />
                                ))}
                            </tbody>
                        </table>
                    </div>
                )}
                {q.data?.truncated && (
                    <p className="text-caption text-neutral-500">{t('truncated')}</p>
                )}
            </div>
            <StudentSidebar defaultLeadProfile />
        </SidebarProvider>
    );
}

function HeldRow({
    row,
    locale,
    onOpen,
}: {
    row: HeldBackRow;
    locale: string;
    onOpen: () => void;
}) {
    const { t } = useTranslation('engagementHeldBack');
    const next = when(row.nextAt, locale);
    return (
        <tr className="border-t border-neutral-100 align-top">
            <td className="px-3 py-2">
                <button
                    type="button"
                    onClick={onOpen}
                    disabled={!row.leadRowId && !row.leadUserId}
                    className="flex flex-col text-left hover:text-primary-600 disabled:cursor-default"
                >
                    <span className="text-subtitle font-medium text-neutral-800">
                        {row.name || row.contact || t('unnamed')}
                    </span>
                    {row.name && row.contact && (
                        <span className="text-caption text-neutral-500">{row.contact}</span>
                    )}
                </button>
            </td>
            <td className="px-3 py-2 text-caption text-neutral-700">{row.engineName ?? ''}</td>
            <td className="px-3 py-2">
                <span
                    className={cn(
                        'inline-block rounded-full px-2 py-0.5 text-caption',
                        REASON_TONE[row.reason] ?? 'bg-neutral-100 text-neutral-700'
                    )}
                >
                    {t(`reason.${row.reason}.label`, { defaultValue: row.reason })}
                </span>
                {row.detail && (
                    <p className="mt-1 max-w-md text-caption text-neutral-600">{row.detail}</p>
                )}
            </td>
            <td className="px-3 py-2 text-caption text-neutral-800">
                {next ? (
                    <>
                        <span className="font-medium">{next}</span>
                        <span className="block text-neutral-500">
                            {t(`nextKind.${row.kind}`, { defaultValue: '' })}
                        </span>
                    </>
                ) : (
                    <span className="text-neutral-500">{t('nothingPlanned')}</span>
                )}
            </td>
            <td className="px-3 py-2 text-caption text-neutral-500">
                {when(row.since, locale) ?? ''}
            </td>
        </tr>
    );
}
