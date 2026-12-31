import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowLeft } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Initials } from '@/components/design-system/initials';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { codeToWords } from '@/lib/formatters';

/** Rupees, with paise only when there are any. */
export const rupees = (amount: number) =>
    new Intl.NumberFormat('en-IN', {
        style: 'currency',
        currency: 'INR',
        minimumFractionDigits: Number.isInteger(amount) ? 0 : 2,
    }).format(amount);

const FEE_STATUS: Record<string, { tone: StatusTone; label: string }> = {
    PAID: { tone: 'success', label: 'filters.paid' },
    OVERDUE: { tone: 'danger', label: 'filters.overdue' },
    PARTIAL: { tone: 'warning', label: 'filters.partial' },
    PARTIAL_PAID: { tone: 'warning', label: 'filters.partial' },
    PENDING: { tone: 'neutral', label: 'filters.due' },
};

export function FeeStatusPill({ status }: { status: string }) {
    const { t } = useTranslation('financialManagementInstallmentSelectionStep');
    const known = FEE_STATUS[status];
    return (
        <StatusPill tone={known?.tone ?? 'neutral'}>
            {known ? t(known.label) : codeToWords(status)}
        </StatusPill>
    );
}

export const ADJUSTMENT_TONE: Record<string, StatusTone> = {
    PENDING_FOR_APPROVAL: 'warning',
    APPROVED: 'success',
    REJECTED: 'danger',
};

/** What was taken off an instalment (a concession) or added to it (a penalty). */
export function AdjustmentAmount({
    type,
    amount,
}: {
    type: string | null | undefined;
    amount: number;
}) {
    const { t } = useTranslation('financialManagementPaymentDetailsStep');
    const penalty = type === 'PENALTY';
    return (
        <span className="block">
            <span className="tabular-nums">
                {penalty ? '+' : '\u2212'}
                {rupees(amount)}
            </span>
            <span className="block text-caption text-neutral-600">
                {t(penalty ? 'adjustmentType.penalty' : 'adjustmentType.concession')}
            </span>
        </span>
    );
}

/** Whose fees these are, and the way back. The same line on every step. */
export function StudentLine({
    name,
    phone,
    backLabel,
    onBack,
}: {
    name: string;
    phone?: string | null;
    backLabel: string;
    onBack: () => void;
}) {
    return (
        <div className="flex flex-wrap items-center gap-3">
            <Initials name={name} />
            <div className="min-w-0 flex-1">
                <p className="truncate text-title text-neutral-900">{name}</p>
                {phone && <p className="text-caption text-neutral-600">{phone}</p>}
            </div>
            <MyButton type="button" buttonType="secondary" scale="medium" onClick={onBack}>
                <ArrowLeft size={16} className="rtl:-scale-x-100" />
                {backLabel}
            </MyButton>
        </div>
    );
}

/** Facts read one under the other: what it is on the left, the value on the right. */
export function Facts({ children }: { children: ReactNode }) {
    return <dl className="divide-y divide-neutral-100">{children}</dl>;
}

export function Fact({ label, children }: { label: ReactNode; children: ReactNode }) {
    return (
        <div className="flex items-baseline justify-between gap-4 py-2 text-body">
            <dt className="text-neutral-600">{label}</dt>
            <dd className="min-w-0 break-words text-end font-medium tabular-nums text-neutral-900">
                {children}
            </dd>
        </div>
    );
}
