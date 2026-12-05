import { Fragment, useEffect, useMemo, useState } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import {
    CaretDown,
    CaretRight,
    DownloadSimple,
    Spinner,
    WarningCircle,
} from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { Input } from '@/components/ui/input';
import { Progress } from '@/components/ui/progress';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { BASE_URL } from '@/constants/urls';
import { formatCurrency } from '@/lib/formatters';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';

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
        setNavHeading(<h1 className="text-lg">{t('title')}</h1>);
    }, [setNavHeading, t]);

    const query = useQuery({
        queryKey: ['CENTRE_COLLECTIONS', getInstituteId()],
        queryFn: fetchAllFeeRows,
        staleTime: 60 * 1000,
        retry: 1,
    });

    const currency = (instituteDetails as { currency?: string | null } | null)?.currency || 'INR';
    const money = (amount: number) => formatCurrency(amount, currency) || String(amount);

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

    const statusOf = (status?: string | null) => {
        const s = (status || '').toUpperCase();
        if (s === 'PAID') return 'SUCCESS' as const;
        if (s === 'OVERDUE') return 'DANGER' as const;
        if (s.includes('PARTIAL') || s === 'PENDING' || s === 'DUE') return 'WARNING' as const;
        return 'INFO' as const;
    };

    const kpis = [
        { label: t('kpi.total'), value: totals.total, tone: 'text-neutral-700' },
        { label: t('kpi.collected'), value: totals.collected, tone: 'text-success-600' },
        { label: t('kpi.outstanding'), value: totals.outstanding, tone: 'text-warning-600' },
        { label: t('kpi.overdue'), value: totals.overdue, tone: 'text-danger-600' },
    ];

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-4 p-2 sm:p-4">
                <div className="flex flex-col gap-1">
                    <h1 className="text-h3 font-semibold text-neutral-700">{t('title')}</h1>
                    <p className="text-caption text-neutral-500">{t('subtitle')}</p>
                </div>

                {query.isLoading ? (
                    <div className="flex items-center justify-center gap-2 py-20 text-body text-neutral-500">
                        <Spinner size={22} className="animate-spin" />
                        {t('loading')}
                    </div>
                ) : query.isError ? (
                    <div className="flex flex-col items-center gap-3 py-20 text-center">
                        <WarningCircle size={30} className="text-danger-500" />
                        <p className="text-body text-neutral-600">{t('error')}</p>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => void query.refetch()}
                        >
                            {t('retry')}
                        </MyButton>
                    </div>
                ) : groups.length === 0 ? (
                    <p className="py-20 text-center text-body text-neutral-500">{t('empty')}</p>
                ) : (
                    <>
                        <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
                            {kpis.map((kpi) => (
                                <div
                                    key={kpi.label}
                                    className="flex flex-col gap-1 rounded-lg border border-neutral-200 bg-white p-4"
                                >
                                    <span className="text-caption text-neutral-500">
                                        {kpi.label}
                                    </span>
                                    <span
                                        className={`break-words text-h3 font-semibold ${kpi.tone}`}
                                    >
                                        {money(kpi.value)}
                                    </span>
                                </div>
                            ))}
                        </div>

                        <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
                            <div className="flex flex-col gap-1">
                                <label
                                    htmlFor="centre-royalty-percent"
                                    className="text-caption font-semibold text-neutral-600"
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

                        <div className="overflow-x-auto rounded-lg border border-neutral-200 bg-white">
                            <table className="w-full min-w-max text-start text-body text-neutral-700">
                                <thead className="bg-neutral-50 text-caption text-neutral-500">
                                    <tr>
                                        <th className="p-3 text-start">{t('col.centre')}</th>
                                        <th className="p-3 text-end">{t('col.students')}</th>
                                        <th className="p-3 text-end">{t('col.total')}</th>
                                        <th className="p-3 text-end">{t('col.collected')}</th>
                                        <th className="p-3 text-end">{t('col.outstanding')}</th>
                                        <th className="p-3 text-end">{t('col.overdue')}</th>
                                        <th className="p-3 text-start">{t('col.percent')}</th>
                                        <th className="p-3 text-end">{t('col.royalty')}</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    {groups.map((g) => {
                                        const percent = percentOf(g.collected, g.total);
                                        const expanded = !!open[g.key];
                                        return (
                                            <Fragment key={g.key}>
                                                <tr
                                                    className="cursor-pointer border-t border-neutral-100 hover:bg-primary-50"
                                                    onClick={() =>
                                                        setOpen((old) => ({
                                                            ...old,
                                                            [g.key]: !old[g.key],
                                                        }))
                                                    }
                                                >
                                                    <td className="p-3 font-semibold">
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
                                                    </td>
                                                    <td className="p-3 text-end tabular-nums">
                                                        {g.students.length}
                                                    </td>
                                                    <td className="p-3 text-end tabular-nums">
                                                        {money(g.total)}
                                                    </td>
                                                    <td className="p-3 text-end tabular-nums text-success-600">
                                                        {money(g.collected)}
                                                    </td>
                                                    <td className="p-3 text-end tabular-nums">
                                                        {money(g.outstanding)}
                                                    </td>
                                                    <td className="p-3 text-end tabular-nums text-danger-600">
                                                        {money(g.overdue)}
                                                    </td>
                                                    <td className="p-3">
                                                        <span className="flex items-center gap-2">
                                                            <Progress
                                                                value={percent}
                                                                className="h-1 w-20 !bg-neutral-200"
                                                            />
                                                            <span className="tabular-nums">
                                                                {percent}%
                                                            </span>
                                                        </span>
                                                    </td>
                                                    <td className="p-3 text-end font-semibold tabular-nums">
                                                        {money(g.collected * rate)}
                                                    </td>
                                                </tr>
                                                {expanded && (
                                                    <tr className="border-t border-neutral-100 bg-neutral-50">
                                                        <td colSpan={8} className="p-3">
                                                            <div className="overflow-x-auto">
                                                                <table className="w-full min-w-max text-caption text-neutral-600">
                                                                    <thead className="text-neutral-500">
                                                                        <tr>
                                                                            <th className="p-2 text-start">
                                                                                {t('student.name')}
                                                                            </th>
                                                                            <th className="p-2 text-start">
                                                                                {t('student.phone')}
                                                                            </th>
                                                                            <th className="p-2 text-start">
                                                                                {t('student.plan')}
                                                                            </th>
                                                                            <th className="p-2 text-end">
                                                                                {t('student.total')}
                                                                            </th>
                                                                            <th className="p-2 text-end">
                                                                                {t('student.paid')}
                                                                            </th>
                                                                            <th className="p-2 text-end">
                                                                                {t('student.due')}
                                                                            </th>
                                                                            <th className="p-2 text-start">
                                                                                {t(
                                                                                    'student.status'
                                                                                )}
                                                                            </th>
                                                                        </tr>
                                                                    </thead>
                                                                    <tbody>
                                                                        {g.students.map((s, i) => (
                                                                            <tr
                                                                                key={`${s.student_id || 'row'}-${i}`}
                                                                                className="border-t border-neutral-200"
                                                                            >
                                                                                <td className="p-2">
                                                                                    {s.student_name ||
                                                                                        '—'}
                                                                                </td>
                                                                                <td className="p-2">
                                                                                    {s.phone || '—'}
                                                                                </td>
                                                                                <td className="p-2">
                                                                                    {s.cpo_name ||
                                                                                        '—'}
                                                                                </td>
                                                                                <td className="p-2 text-end tabular-nums">
                                                                                    {money(
                                                                                        num(
                                                                                            s.total_expected_amount
                                                                                        )
                                                                                    )}
                                                                                </td>
                                                                                <td className="p-2 text-end tabular-nums">
                                                                                    {money(
                                                                                        num(
                                                                                            s.total_paid_amount
                                                                                        )
                                                                                    )}
                                                                                </td>
                                                                                <td className="p-2 text-end tabular-nums">
                                                                                    {money(
                                                                                        num(
                                                                                            s.due_amount
                                                                                        )
                                                                                    )}
                                                                                </td>
                                                                                <td className="p-2">
                                                                                    {s.status ? (
                                                                                        <StatusChip
                                                                                            text={
                                                                                                s.status
                                                                                            }
                                                                                            textSize="text-caption"
                                                                                            status={statusOf(
                                                                                                s.status
                                                                                            )}
                                                                                            showIcon={
                                                                                                false
                                                                                            }
                                                                                        />
                                                                                    ) : (
                                                                                        '—'
                                                                                    )}
                                                                                </td>
                                                                            </tr>
                                                                        ))}
                                                                    </tbody>
                                                                </table>
                                                            </div>
                                                        </td>
                                                    </tr>
                                                )}
                                            </Fragment>
                                        );
                                    })}
                                    <tr className="border-t border-neutral-300 bg-neutral-50 font-semibold">
                                        <td className="p-3">{t('totalRow')}</td>
                                        <td className="p-3 text-end tabular-nums">
                                            {totals.students}
                                        </td>
                                        <td className="p-3 text-end tabular-nums">
                                            {money(totals.total)}
                                        </td>
                                        <td className="p-3 text-end tabular-nums">
                                            {money(totals.collected)}
                                        </td>
                                        <td className="p-3 text-end tabular-nums">
                                            {money(totals.outstanding)}
                                        </td>
                                        <td className="p-3 text-end tabular-nums">
                                            {money(totals.overdue)}
                                        </td>
                                        <td className="p-3 tabular-nums">
                                            {percentOf(totals.collected, totals.total)}%
                                        </td>
                                        <td className="p-3 text-end tabular-nums">
                                            {money(totals.collected * rate)}
                                        </td>
                                    </tr>
                                </tbody>
                            </table>
                        </div>
                    </>
                )}
            </div>
        </LayoutContainer>
    );
}
