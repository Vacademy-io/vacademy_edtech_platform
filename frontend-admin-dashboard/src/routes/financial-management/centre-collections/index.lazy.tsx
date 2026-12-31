import { Fragment, useEffect, useMemo, useState } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { CaretDown, CaretRight, DownloadSimple } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Skeleton } from '@/components/ui/skeleton';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { BASE_URL } from '@/constants/urls';
import { formatCurrency } from '@/lib/formatters';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { PageHeader } from '@/components/design-system/page-header';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { Meter } from '@/components/design-system/meter';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';
import { FeeStatusPill } from '../pay-installments/-components/parts';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

export const Route = createLazyFileRoute('/financial-management/centre-collections/')({
    component: RouteComponent,
});

const PAGE_SIZE = 500;
const MAX_ROWS = 5000;
const NO_CENTRE = '__none__';

interface FeeRow {
    student_id?: string | null;
    student_name?: string | null;
    phone?: string | null;
    cpo_name?: string | null;
    package_session_ids?: string[] | null;
    total_expected_amount?: number | null;
    total_paid_amount?: number | null;
    due_amount?: number | null;
    overdue_amount?: number | null;
    status?: string | null;
    sub_org_id?: string | null;
    sub_org_name?: string | null;
}

interface CentreGroup {
    key: string;
    name: string;
    students: FeeRow[];
    total: number;
    collected: number;
    outstanding: number;
    overdue: number;
}

const num = (value: unknown): number => {
    const n = Number(value);
    return Number.isFinite(n) ? n : 0;
};

async function fetchAllFeeRows(): Promise<FeeRow[]> {
    const instituteId = getInstituteId();
    if (!instituteId) throw new Error('Institute ID not found');
    const rows: FeeRow[] = [];
    for (let page = 0; rows.length < MAX_ROWS; page++) {
        const response = await authenticatedAxiosInstance.post(
            `${BASE_URL}/admin-core-service/v1/admin/student-fee/search`,
            { page, size: PAGE_SIZE, filters: {} },
            { params: { instituteId } }
        );
        const data = response.data || {};
        const content: FeeRow[] = Array.isArray(data.content) ? data.content : [];
        rows.push(...content);
        const total = num(data.totalElements ?? data.total_elements);
        const last = data.last === true || content.length < PAGE_SIZE;
        if (last || content.length === 0 || (total > 0 && rows.length >= total)) break;
    }
    return rows.slice(0, MAX_ROWS);
}

function csvCell(value: string | number): string {
    const text = String(value ?? '');
    return /[",\n]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
}

function RouteComponent() {
    const { t } = useTranslation('centreCollections');
    const { setNavHeading } = useNavHeadingStore();
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const [royaltyPercent, setRoyaltyPercent] = useState(20);
    const [open, setOpen] = useState<Record<string, boolean>>({});

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    const query = useQuery({
        queryKey: ['CENTRE_COLLECTIONS', getInstituteId()],
        queryFn: fetchAllFeeRows,
        staleTime: 60 * 1000,
        retry: 1,
    });

    const currency = (instituteDetails as { currency?: string | null } | null)?.currency || 'INR';
    /** Paise only when there are any. */
    const money = (amount: number) =>
        formatCurrency(
            amount,
            currency,
            Number.isInteger(amount)
                ? { minimumFractionDigits: 0, maximumFractionDigits: 0 }
                : undefined
        ) || String(amount);

    const batchNames = useMemo(() => {
        const names: Record<string, string> = {};
        (instituteDetails?.batches_for_sessions || []).forEach((batch) => {
            if (!batch?.id) return;
            const name = (batch.level?.level_name || batch.package_dto?.package_name || '').trim();
            if (name) names[batch.id] = name;
        });
        return names;
    }, [instituteDetails]);

    const groups = useMemo<CentreGroup[]>(() => {
        const byKey: Record<string, CentreGroup> = {};
        (query.data || []).forEach((row) => {
            if (!row) return;
            const subOrg = (row.sub_org_name || '').trim();
            const firstBatch = Array.isArray(row.package_session_ids)
                ? row.package_session_ids[0]
                : undefined;
            const batchName = firstBatch ? batchNames[firstBatch] : undefined;
            const name = subOrg || batchName || '';
            const key = name || NO_CENTRE;
            const group =
                byKey[key] ||
                (byKey[key] = {
                    key,
                    name,
                    students: [],
                    total: 0,
                    collected: 0,
                    outstanding: 0,
                    overdue: 0,
                });
            group.students.push(row);
            group.total += num(row.total_expected_amount);
            group.collected += num(row.total_paid_amount);
            group.outstanding += num(row.due_amount);
            group.overdue += num(row.overdue_amount);
        });
        return Object.keys(byKey)
            .map((key) => byKey[key] as CentreGroup)
            .sort((a, b) => b.collected - a.collected);
    }, [query.data, batchNames]);

    const totals = useMemo(
        () =>
            groups.reduce(
                (sum, g) => ({
                    students: sum.students + g.students.length,
                    total: sum.total + g.total,
                    collected: sum.collected + g.collected,
                    outstanding: sum.outstanding + g.outstanding,
                    overdue: sum.overdue + g.overdue,
                }),
                { students: 0, total: 0, collected: 0, outstanding: 0, overdue: 0 }
            ),
        [groups]
    );

    const rate = Math.min(100, Math.max(0, num(royaltyPercent))) / 100;
    const percentOf = (collected: number, total: number) =>
        total > 0 ? Math.min(100, Math.round((collected / total) * 100)) : 0;
    const centreName = (g: CentreGroup) => g.name || t('noCentre');

    const exportCsv = () => {
        const header = [
            t('col.centre'),
            t('col.students'),
            t('col.total'),
            t('col.collected'),
            t('col.outstanding'),
            t('col.overdue'),
            t('col.percent'),
            t('col.royalty'),
        ];
        const lines = groups.map((g) => [
            centreName(g),
            g.students.length,
            g.total,
            g.collected,
            g.outstanding,
            g.overdue,
            percentOf(g.collected, g.total),
            Math.round(g.collected * rate * 100) / 100,
        ]);
        const csv = [header, ...lines].map((line) => line.map(csvCell).join(',')).join('\n');
        const url = URL.createObjectURL(
            new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
        );
        const link = document.createElement('a');
        link.href = url;
        link.download = 'centre-wise-collection.csv';
        document.body.appendChild(link);
        link.click();
        link.remove();
        URL.revokeObjectURL(url);
    };

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-4">
                <PageHeader title={t('title')} description={t('subtitle')} />

                {query.isLoading ? (
                    <>
                        <StatStripSkeleton count={4} />
                        <Skeleton className="h-64 rounded-xl" />
                    </>
                ) : query.isError ? (
                    <ErrorState title={t('error')} onRetry={() => void query.refetch()} />
                ) : groups.length === 0 ? (
                    <EmptyState title={t('empty')} />
                ) : (
                    <>
                        <StatStrip columns={4}>
                            <Stat label={t('kpi.total')} value={money(totals.total)} />
                            <Stat label={t('kpi.collected')} value={money(totals.collected)} />
                            <Stat label={t('kpi.outstanding')} value={money(totals.outstanding)} />
                            <Stat
                                label={t('kpi.overdue')}
                                value={money(totals.overdue)}
                                tone={totals.overdue > 0 ? 'danger' : 'neutral'}
                            />
                        </StatStrip>

                        <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
                            <div className="flex flex-col gap-1">
                                <label
                                    htmlFor="centre-royalty-percent"
                                    className="text-caption font-medium text-neutral-600"
                                >
                                    {t('royaltyLabel')}
                                </label>
                                <Input
                                    id="centre-royalty-percent"
                                    type="number"
                                    min={0}
                                    max={100}
                                    className="w-28"
                                    value={royaltyPercent}
                                    onChange={(e) =>
                                        setRoyaltyPercent(
                                            Math.min(100, Math.max(0, num(e.target.value)))
                                        )
                                    }
                                />
                                <p className="text-caption text-neutral-500">{t('royaltyNote')}</p>
                            </div>
                            <MyButton buttonType="secondary" scale="medium" onClick={exportCsv}>
                                <DownloadSimple size={16} />
                                {t('exportCsv')}
                            </MyButton>
                        </div>

                        <div className="overflow-x-auto rounded-xl border border-neutral-200">
                            <Table className="min-w-max">
                                <TableHeader className="bg-neutral-50">
                                    <TableRow>
                                        <TableHead>{t('col.centre')}</TableHead>
                                        <TableHead className="text-end">
                                            {t('col.students')}
                                        </TableHead>
                                        <TableHead className="text-end">{t('col.total')}</TableHead>
                                        <TableHead className="text-end">
                                            {t('col.collected')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('col.outstanding')}
                                        </TableHead>
                                        <TableHead className="text-end">
                                            {t('col.overdue')}
                                        </TableHead>
                                        <TableHead>{t('col.percent')}</TableHead>
                                        <TableHead className="text-end">
                                            {t('col.royalty')}
                                        </TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {groups.map((g) => {
                                        const percent = percentOf(g.collected, g.total);
                                        const expanded = !!open[g.key];
                                        return (
                                            <Fragment key={g.key}>
                                                <TableRow
                                                    className="cursor-pointer"
                                                    onClick={() =>
                                                        setOpen((old) => ({
                                                            ...old,
                                                            [g.key]: !old[g.key],
                                                        }))
                                                    }
                                                >
                                                    <TableCell className="font-semibold">
                                                        <span className="flex items-center gap-2">
                                                            {expanded ? (
                                                                <CaretDown size={14} />
                                                            ) : (
                                                                <CaretRight
                                                                    size={14}
                                                                    className="rtl:rotate-180"
                                                                />
                                                            )}
                                                            {centreName(g)}
                                                        </span>
                                                    </TableCell>
                                                    <TableCell className="text-end">
                                                        {g.students.length}
                                                    </TableCell>
                                                    <TableCell className="text-end">
                                                        {money(g.total)}
                                                    </TableCell>
                                                    <TableCell className="text-end">
                                                        {money(g.collected)}
                                                    </TableCell>
                                                    <TableCell className="text-end">
                                                        {money(g.outstanding)}
                                                    </TableCell>
                                                    <TableCell className="text-end">
                                                        {money(g.overdue)}
                                                    </TableCell>
                                                    <TableCell>
                                                        <span className="flex items-center gap-2">
                                                            <Meter
                                                                value={percent}
                                                                className="w-20"
                                                            />
                                                            <span className="tabular-nums">
                                                                {percent}%
                                                            </span>
                                                        </span>
                                                    </TableCell>
                                                    <TableCell className="text-end font-semibold">
                                                        {money(g.collected * rate)}
                                                    </TableCell>
                                                </TableRow>
                                                {expanded && (
                                                    <TableRow className="bg-neutral-50">
                                                        <TableCell colSpan={8}>
                                                            <Table compact className="min-w-max">
                                                                <TableHeader>
                                                                    <TableRow>
                                                                        <TableHead>
                                                                            {t('student.name')}
                                                                        </TableHead>
                                                                        <TableHead>
                                                                            {t('student.phone')}
                                                                        </TableHead>
                                                                        <TableHead>
                                                                            {t('student.plan')}
                                                                        </TableHead>
                                                                        <TableHead className="text-end">
                                                                            {t('student.total')}
                                                                        </TableHead>
                                                                        <TableHead className="text-end">
                                                                            {t('student.paid')}
                                                                        </TableHead>
                                                                        <TableHead className="text-end">
                                                                            {t('student.due')}
                                                                        </TableHead>
                                                                        <TableHead>
                                                                            {t('student.status')}
                                                                        </TableHead>
                                                                    </TableRow>
                                                                </TableHeader>
                                                                <TableBody>
                                                                    {g.students.map((s, i) => (
                                                                        <TableRow
                                                                            key={`${s.student_id || 'row'}-${i}`}
                                                                        >
                                                                            <TableCell>
                                                                                {s.student_name ||
                                                                                    '—'}
                                                                            </TableCell>
                                                                            <TableCell>
                                                                                {s.phone || '—'}
                                                                            </TableCell>
                                                                            <TableCell>
                                                                                {s.cpo_name || '—'}
                                                                            </TableCell>
                                                                            <TableCell className="text-end">
                                                                                {money(
                                                                                    num(
                                                                                        s.total_expected_amount
                                                                                    )
                                                                                )}
                                                                            </TableCell>
                                                                            <TableCell className="text-end">
                                                                                {money(
                                                                                    num(
                                                                                        s.total_paid_amount
                                                                                    )
                                                                                )}
                                                                            </TableCell>
                                                                            <TableCell className="text-end">
                                                                                {money(
                                                                                    num(
                                                                                        s.due_amount
                                                                                    )
                                                                                )}
                                                                            </TableCell>
                                                                            <TableCell>
                                                                                {s.status ? (
                                                                                    <FeeStatusPill
                                                                                        status={s.status.toUpperCase()}
                                                                                    />
                                                                                ) : (
                                                                                    '—'
                                                                                )}
                                                                            </TableCell>
                                                                        </TableRow>
                                                                    ))}
                                                                </TableBody>
                                                            </Table>
                                                        </TableCell>
                                                    </TableRow>
                                                )}
                                            </Fragment>
                                        );
                                    })}
                                    <TableRow className="bg-neutral-50 font-semibold">
                                        <TableCell>{t('totalRow')}</TableCell>
                                        <TableCell className="text-end">
                                            {totals.students}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {money(totals.total)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {money(totals.collected)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {money(totals.outstanding)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {money(totals.overdue)}
                                        </TableCell>
                                        <TableCell>
                                            {percentOf(totals.collected, totals.total)}%
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {money(totals.collected * rate)}
                                        </TableCell>
                                    </TableRow>
                                </TableBody>
                            </Table>
                        </div>
                    </>
                )}
            </div>
        </LayoutContainer>
    );
}
