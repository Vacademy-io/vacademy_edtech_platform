import { useCallback, useMemo, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowClockwise } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { FilterSelect } from '@/components/design-system/filter-select';
import { QuickViews } from '@/components/shared/crm-enhance';
import { Skeleton } from '@/components/ui/skeleton';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { codeToWords, formatDateTime } from '@/lib/formatters';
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
    'COVERED',
];

const REASON_TONE: Record<string, string> = {
    CONTACT_LIMIT: 'bg-warning-50 text-warning-700',
    CALL_SKIPPED: 'bg-danger-50 text-danger-700',
    WAITING_ACTION: 'bg-warning-50 text-warning-700',
    NO_CHANNEL: 'bg-danger-50 text-danger-700',
    COVERED: 'bg-success-50 text-success-700',
};

const when = (iso: string | null) => (iso ? formatDateTime(iso, { year: undefined }) : null);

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
    const { t } = useTranslation('engagementHeldBack');
    const { t: tCrm } = useTranslation('crmPages');
    const instituteId = getCurrentInstituteId() ?? '';
    const q = useHeldBack(instituteId, enabled);
    const [reason, setReason] = useState<string | null>(null);
    const [engineId, setEngineId] = useState<string | null>(null);
    const [sheetOpen, setSheetOpen] = useState(false);
    const openSheet = useCallback(() => setSheetOpen(true), []);
    const openLead = useOpenLeadProfile(openSheet);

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

    return (
        <SidebarProvider
            style={LEAD_SHEET_STYLE}
            defaultOpen={false}
            open={sheetOpen}
            onOpenChange={setSheetOpen}
        >
            <div className="flex min-w-0 flex-1 flex-col gap-4">
                <div className="flex flex-wrap items-start justify-between gap-3">
                    <p className="max-w-3xl text-body text-neutral-600">{t('intro')}</p>
                    <div className="flex items-center gap-2">
                        {engines.length > 1 && (
                            <FilterSelect
                                label={t('allEngines')}
                                ariaLabel={t('enginesLabel')}
                                value={engineId ?? ''}
                                onChange={(id) => setEngineId(id || null)}
                                options={engines.map(([value, label]) => ({ value, label }))}
                            />
                        )}
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => q.refetch()}
                            disable={q.isFetching}
                        >
                            <ArrowClockwise
                                size={16}
                                className={cn(q.isFetching && 'animate-spin')}
                            />
                            {t('refresh')}
                        </MyButton>
                    </div>
                </div>

                {/* Why, with how many: one click filters the list. */}
                <div role="group" aria-label={t('reasonsLabel')}>
                    <QuickViews
                        look="tabs"
                        views={[
                            {
                                key: 'ALL',
                                label: tCrm('announcements.status.ALL'),
                                count: q.data ? total : null,
                                active: reason === null,
                                onSelect: () => setReason(null),
                            },
                            ...reasons.map((r) => ({
                                key: r,
                                label: t(`reason.${r}.label`, { defaultValue: codeToWords(r) }),
                                count: counts[r] ?? 0,
                                active: reason === r,
                                onSelect: () => setReason(reason === r ? null : r),
                            })),
                        ]}
                    />
                </div>

                {q.isLoading ? (
                    <div role="status" aria-label={t('loading')} className="flex flex-col gap-3">
                        {[0, 1, 2, 3, 4].map((i) => (
                            <Skeleton key={i} className="h-10 w-full rounded-lg" />
                        ))}
                    </div>
                ) : q.isError ? (
                    <ErrorState
                        title={t('loadFailed')}
                        onRetry={() => q.refetch()}
                        retrying={q.isFetching}
                    />
                ) : rows.length === 0 ? (
                    <EmptyState title={t('empty')} />
                ) : (
                    <Table>
                        <TableHeader>
                            <TableRow>
                                <TableHead>{t('col.lead')}</TableHead>
                                <TableHead>{t('col.engine')}</TableHead>
                                <TableHead>{t('col.why')}</TableHead>
                                <TableHead>{t('col.next')}</TableHead>
                                <TableHead>{t('col.since')}</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {rows.map((r, i) => (
                                <HeldRow
                                    key={`${r.kind}-${r.leadRowId ?? i}-${r.engineId ?? ''}-${i}`}
                                    row={r}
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
                        </TableBody>
                    </Table>
                )}
                {q.data?.truncated && (
                    <p className="text-caption text-neutral-500">{t('truncated')}</p>
                )}
            </div>
            <StudentSidebar defaultLeadProfile />
        </SidebarProvider>
    );
}

function HeldRow({ row, onOpen }: { row: HeldBackRow; onOpen: () => void }) {
    const { t } = useTranslation('engagementHeldBack');
    const next = when(row.nextAt);
    return (
        <TableRow className="align-top">
            <TableCell>
                <button
                    type="button"
                    onClick={onOpen}
                    disabled={!row.leadRowId && !row.leadUserId}
                    className="flex flex-col text-start enabled:hover:underline disabled:cursor-default"
                >
                    <span className="font-medium text-neutral-900">
                        {row.name || row.contact || t('unnamed')}
                    </span>
                    {row.name && row.contact && (
                        <span className="text-caption text-neutral-600">{row.contact}</span>
                    )}
                </button>
            </TableCell>
            <TableCell>{row.engineName ?? ''}</TableCell>
            <TableCell>
                <span
                    className={cn(
                        'inline-block rounded-full px-2 py-0.5 text-caption font-medium',
                        REASON_TONE[row.reason] ?? 'bg-neutral-100 text-neutral-700'
                    )}
                >
                    {t(`reason.${row.reason}.label`, { defaultValue: codeToWords(row.reason) })}
                </span>
                {row.detail && (
                    <p className="mt-1 max-w-md text-caption text-neutral-600">{row.detail}</p>
                )}
            </TableCell>
            <TableCell>
                {next ? (
                    <>
                        <span className="block text-neutral-900">{next}</span>
                        <span className="block text-caption text-neutral-600">
                            {t(`nextKind.${row.kind}`, { defaultValue: '' })}
                        </span>
                    </>
                ) : (
                    <span className="text-neutral-600">{t('nothingPlanned')}</span>
                )}
            </TableCell>
            <TableCell className="text-neutral-600">{when(row.since) ?? ''}</TableCell>
        </TableRow>
    );
}
