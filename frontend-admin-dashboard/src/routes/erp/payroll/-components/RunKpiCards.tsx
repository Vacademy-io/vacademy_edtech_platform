import { useTranslation } from 'react-i18next';
import { MoneyCell } from '@/components/design-system/money-cell';
import type { PayrollRunDTO } from '@/routes/erp/-shared/hr-types';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';

/**
 * The five numbers a run is judged on.
 *
 * Gross → deductions → net is the payslip identity, so they sit in that order and
 * read left to right as an equation. Employer cost is separate on purpose: it is
 * what the institute spends, not what anyone is paid, and mixing it into the same
 * visual group is how people end up reporting the wrong figure to finance.
 *
 * Every amount uses the run's own `currency` — a run is single-currency, but which
 * one differs by institute.
 */
export const RunKpiCards = ({
    run,
    isLoading,
}: {
    run: PayrollRunDTO | undefined;
    isLoading: boolean;
}) => {
    const { t } = useTranslation('erpRunKpiCards');

    if (isLoading || !run) {
        return <StatStripSkeleton count={5} />;
    }

    const currency = run.currency;

    return (
        <StatStrip columns={5}>
            <Stat
                label={t('totalGross.label')}
                hint={t('totalGross.hint')}
                value={
                    <MoneyCell value={run.total_gross} currency={currency} className="text-start" />
                }
            />
            <Stat
                label={t('totalDeductions.label')}
                hint={t('totalDeductions.hint')}
                value={
                    <MoneyCell
                        value={run.total_deductions}
                        currency={currency}
                        className="text-start"
                    />
                }
            />
            <Stat
                label={t('totalNetPay.label')}
                hint={t('totalNetPay.hint')}
                value={
                    <MoneyCell
                        value={run.total_net_pay}
                        currency={currency}
                        className="text-start font-semibold"
                    />
                }
            />
            <Stat
                label={t('totalEmployerCost.label')}
                hint={t('totalEmployerCost.hint')}
                value={
                    <MoneyCell
                        value={run.total_employer_cost}
                        currency={currency}
                        className="text-start"
                    />
                }
            />
            <Stat
                label={t('employees.label')}
                hint={t('employees.hint')}
                value={<span className="tabular-nums">{run.total_employees ?? 0}</span>}
            />
        </StatStrip>
    );
};
