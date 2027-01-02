import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { getInstituteId } from '@/constants/helper';
import { MoneyCell } from '@/components/design-system/money-cell';
import { ERP_KEY } from '@/routes/erp/-shared/hr-service';
import {
    fetchEsiReturn,
    fetchPfEcr,
    fetchPtReturn,
    fetchWpsExport,
} from '@/routes/erp/-shared/hr-service';
import type { MonthValue } from '@/components/design-system/month-picker';
import {
    HrEmptyState,
    HrErrorState,
    HrLoadingRows,
} from '@/routes/erp/people/-components/HrStates';
import { ComplianceSkipped, ComplianceStat, ComplianceWarnings } from './compliance-shared';
import { StatStrip } from '@/components/design-system/stat-strip';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

/** Shared frame: loading / error / empty, then the caller's summary + table. */
const PreviewFrame = ({
    isLoading,
    isError,
    onRetry,
    isEmpty,
    emptyText,
    children,
}: {
    isLoading: boolean;
    isError: boolean;
    onRetry: () => void;
    isEmpty: boolean;
    emptyText: string;
    children: React.ReactNode;
}) => {
    const { t } = useTranslation('erpMonthlyFilingPreviews');
    if (isLoading) return <HrLoadingRows rows={5} />;
    if (isError) {
        return <HrErrorState message={t('errors.build')} onRetry={onRetry} />;
    }
    if (isEmpty) return <HrEmptyState title={t('empty.nothingToFile')} description={emptyText} />;
    return <>{children}</>;
};

const TableShell = ({
    headers,
    children,
}: {
    headers: string[];
    children: React.ReactNode;
}) => (
    <div className="overflow-x-auto rounded-xl border border-neutral-200">
        <Table>
            <TableHeader className="bg-neutral-50">
                <TableRow className="capitalize">
                    {headers.map((h, i) => (
                        <TableHead
                            key={h}
                            className={`${i === 0 ? '' : 'text-end'}`}
                        >
                            {h}
                        </TableHead>
                    ))}
                </TableRow>
            </TableHeader>
            <TableBody>{children}</TableBody>
        </Table>
    </div>
);

export const EcrPreview = ({ period }: { period: MonthValue }) => {
    const { t } = useTranslation('erpMonthlyFilingPreviews');
    const query = useQuery({
        queryKey: [...ERP_KEY, 'ecr', period.year, period.month],
        queryFn: () => fetchPfEcr(period.month, period.year),
        enabled: !!getInstituteId(),
        staleTime: 5 * 60 * 1000,
    });
    const data = query.data;
    const rows = data?.rows ?? [];

    return (
        <PreviewFrame
            isLoading={query.isLoading}
            isError={query.isError}
            onRetry={() => void query.refetch()}
            isEmpty={rows.length === 0 && !data?.skipped?.length}
            emptyText={t('ecr.emptyText')}
        >
            <div className="flex flex-col gap-4">
                <ComplianceWarnings warnings={data?.warnings} />
                <StatStrip compact>
                    <ComplianceStat
                        label={t('stats.members')}
                        value={data?.memberCount ?? rows.length}
                    />
                    <ComplianceStat label={t('stats.epfWages')} value={data?.totalEpfWages} isMoney />
                    <ComplianceStat
                        label={t('stats.epfContribution')}
                        value={data?.totalEpfContri}
                        isMoney
                    />
                    <ComplianceStat
                        label={t('stats.epsContribution')}
                        value={data?.totalEpsContri}
                        isMoney
                    />
                </StatStrip>
                <ComplianceSkipped skipped={data?.skipped} />
                <TableShell
                    headers={[
                        t('table.member'),
                        t('table.uan'),
                        t('table.epfWages'),
                        t('table.employeeShare'),
                        t('table.eps'),
                        t('table.diff'),
                        t('table.ncp'),
                    ]}
                >
                    {rows.map((r, i) => (
                        <TableRow
                            key={`${r.uan ?? r.employeeCode ?? i}`}
                        >
                            <TableCell>
                                {r.memberName || r.employeeCode || '—'}
                            </TableCell>
                            <TableCell className="text-end text-neutral-600">
                                {r.uan || '—'}
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.epfWages ?? null} />
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.epfContriRemitted ?? null} />
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.epsContriRemitted ?? null} />
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.epfEpsDiffRemitted ?? null} />
                            </TableCell>
                            <TableCell className="text-end text-neutral-600">
                                {r.ncpDays ?? 0}
                            </TableCell>
                        </TableRow>
                    ))}
                </TableShell>
            </div>
        </PreviewFrame>
    );
};

export const EsiPreview = ({ period }: { period: MonthValue }) => {
    const { t } = useTranslation('erpMonthlyFilingPreviews');
    const query = useQuery({
        queryKey: [...ERP_KEY, 'esi', period.year, period.month],
        queryFn: () => fetchEsiReturn(period.month, period.year),
        enabled: !!getInstituteId(),
        staleTime: 5 * 60 * 1000,
    });
    const data = query.data;
    const rows = data?.rows ?? [];

    return (
        <PreviewFrame
            isLoading={query.isLoading}
            isError={query.isError}
            onRetry={() => void query.refetch()}
            isEmpty={rows.length === 0 && !data?.skipped?.length}
            emptyText={t('esi.emptyText')}
        >
            <div className="flex flex-col gap-4">
                <ComplianceWarnings warnings={data?.warnings} />
                <StatStrip compact>
                    <ComplianceStat
                        label={t('stats.insuredPersons')}
                        value={data?.ipCount ?? rows.length}
                    />
                    <ComplianceStat label={t('stats.totalWages')} value={data?.totalWages} isMoney />
                    <ComplianceStat
                        label={t('stats.ipContribution')}
                        value={data?.totalIpContribution}
                        isMoney
                    />
                    <ComplianceStat
                        label={t('stats.employerContribution')}
                        value={data?.totalEmployerContribution}
                        isMoney
                    />
                </StatStrip>
                <ComplianceSkipped skipped={data?.skipped} />
                <TableShell
                    headers={[
                        t('table.employee'),
                        t('table.ipNumber'),
                        t('table.days'),
                        t('table.wage'),
                        t('table.ip'),
                        t('table.employer'),
                    ]}
                >
                    {rows.map((r, i) => (
                        <TableRow
                            key={`${r.ipNumber ?? r.employeeCode ?? i}`}
                        >
                            <TableCell>
                                {r.name || r.employeeCode || '—'}
                            </TableCell>
                            <TableCell className="text-end text-neutral-600">
                                {r.ipNumber || '—'}
                            </TableCell>
                            <TableCell className="text-end text-neutral-600">
                                {r.daysWorked ?? '—'}
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.monthlyWage ?? null} />
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.ipContribution ?? null} />
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.employerContribution ?? null} />
                            </TableCell>
                        </TableRow>
                    ))}
                </TableShell>
            </div>
        </PreviewFrame>
    );
};

export const PtPreview = ({ period }: { period: MonthValue }) => {
    const { t } = useTranslation('erpMonthlyFilingPreviews');
    const query = useQuery({
        queryKey: [...ERP_KEY, 'pt', period.year, period.month],
        queryFn: () => fetchPtReturn(period.month, period.year),
        enabled: !!getInstituteId(),
        staleTime: 5 * 60 * 1000,
    });
    const data = query.data;
    const rows = data?.rows ?? [];

    return (
        <PreviewFrame
            isLoading={query.isLoading}
            isError={query.isError}
            onRetry={() => void query.refetch()}
            isEmpty={rows.length === 0}
            emptyText={t('pt.emptyText')}
        >
            <div className="flex flex-col gap-4">
                <ComplianceWarnings warnings={data?.warnings} />
                <StatStrip columns={3} compact>
                    <ComplianceStat label={t('stats.state')} value={data?.stateCode ?? '—'} />
                    <ComplianceStat
                        label={t('stats.employees')}
                        value={data?.employeeCount ?? rows.length}
                    />
                    <ComplianceStat label={t('stats.totalPt')} value={data?.grandTotalPt} isMoney />
                </StatStrip>

                {data?.slabs?.length ? (
                    <div className="flex flex-col gap-2">
                        <span className="text-caption text-neutral-500">
                            {t('pt.slabSummary')}
                        </span>
                        <TableShell
                            headers={[t('table.slabAmount'), t('table.employees'), t('table.total')]}
                        >
                            {data.slabs.map((s, i) => (
                                <TableRow key={i}>
                                    <TableCell>
                                        <MoneyCell value={s.ptAmount ?? null} className="text-start" />
                                    </TableCell>
                                    <TableCell className="text-end text-neutral-600">
                                        {s.employeeCount ?? '—'}
                                    </TableCell>
                                    <TableCell>
                                        <MoneyCell value={s.totalAmount ?? null} />
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableShell>
                    </div>
                ) : null}

                <TableShell headers={[t('table.employee'), t('table.gross'), t('table.pt')]}>
                    {rows.map((r, i) => (
                        <TableRow
                            key={`${r.employeeCode ?? i}`}
                        >
                            <TableCell>
                                {r.name || r.employeeCode || '—'}
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.grossSalary ?? null} />
                            </TableCell>
                            <TableCell>
                                <MoneyCell value={r.ptAmount ?? null} />
                            </TableCell>
                        </TableRow>
                    ))}
                </TableShell>
            </div>
        </PreviewFrame>
    );
};

export const WpsPreview = ({ period }: { period: MonthValue }) => {
    const { t } = useTranslation('erpMonthlyFilingPreviews');
    const query = useQuery({
        queryKey: [...ERP_KEY, 'wps', period.year, period.month],
        queryFn: () => fetchWpsExport(period.month, period.year),
        enabled: !!getInstituteId(),
        staleTime: 5 * 60 * 1000,
    });
    const data = query.data;
    const isSaudi = (data?.format ?? '').toUpperCase().includes('SAUDI');
    const rows = isSaudi ? (data?.saudiRows ?? []) : (data?.edrRows ?? []);

    return (
        <PreviewFrame
            isLoading={query.isLoading}
            isError={query.isError}
            onRetry={() => void query.refetch()}
            isEmpty={rows.length === 0 && !data?.skipped?.length}
            emptyText={t('wps.emptyText')}
        >
            <div className="flex flex-col gap-4">
                <ComplianceWarnings warnings={data?.warnings} />
                <StatStrip columns={3} compact>
                    <ComplianceStat
                        label={t('stats.employees')}
                        value={data?.employeeCount ?? rows.length}
                    />
                    <ComplianceStat
                        label={t('stats.totalNetPay')}
                        value={data?.totalNetPay}
                        currency={data?.currency}
                        isMoney
                    />
                    <ComplianceStat
                        label={t('stats.establishment')}
                        value={data?.establishmentId ?? '—'}
                    />
                </StatStrip>
                <ComplianceSkipped skipped={data?.skipped} />

                {isSaudi ? (
                    <TableShell
                        headers={[
                            t('table.employee'),
                            t('table.iban'),
                            t('table.basic'),
                            t('table.other'),
                            t('table.deductions'),
                            t('table.net'),
                        ]}
                    >
                        {(data?.saudiRows ?? []).map((r, i) => (
                            <TableRow
                                key={`${r.employeeCode ?? i}`}
                            >
                                <TableCell>
                                    {r.employeeName || r.employeeCode || '—'}
                                </TableCell>
                                <TableCell className="text-end text-neutral-600">
                                    {r.iban || '—'}
                                </TableCell>
                                <TableCell>
                                    <MoneyCell value={r.basicSalary ?? null} currency={r.currency} />
                                </TableCell>
                                <TableCell>
                                    <MoneyCell value={r.otherEarnings ?? null} currency={r.currency} />
                                </TableCell>
                                <TableCell>
                                    <MoneyCell value={r.deductions ?? null} currency={r.currency} />
                                </TableCell>
                                <TableCell>
                                    <MoneyCell value={r.netSalary ?? null} currency={r.currency} />
                                </TableCell>
                            </TableRow>
                        ))}
                    </TableShell>
                ) : (
                    <TableShell
                        headers={[
                            t('table.employee'),
                            t('table.iban'),
                            t('table.days'),
                            t('table.fixed'),
                            t('table.variable'),
                            t('table.net'),
                        ]}
                    >
                        {(data?.edrRows ?? []).map((r, i) => (
                            <TableRow
                                key={`${r.employeeCode ?? i}`}
                            >
                                <TableCell>
                                    {r.employeeName || r.employeeCode || '—'}
                                </TableCell>
                                <TableCell className="text-end text-neutral-600">
                                    {r.iban || '—'}
                                </TableCell>
                                <TableCell className="text-end text-neutral-600">
                                    {r.daysInPeriod ?? '—'}
                                </TableCell>
                                <TableCell>
                                    <MoneyCell value={r.fixedIncome ?? null} currency={r.currency} />
                                </TableCell>
                                <TableCell>
                                    <MoneyCell
                                        value={r.variableIncome ?? null}
                                        currency={r.currency}
                                    />
                                </TableCell>
                                <TableCell>
                                    <MoneyCell value={r.netPay ?? null} currency={r.currency} />
                                </TableCell>
                            </TableRow>
                        ))}
                    </TableShell>
                )}
            </div>
        </PreviewFrame>
    );
};
