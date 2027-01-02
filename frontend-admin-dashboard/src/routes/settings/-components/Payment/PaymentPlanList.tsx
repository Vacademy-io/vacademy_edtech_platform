import React, { useState } from 'react';
import { useTranslation } from 'react-i18next';
import i18next from 'i18next';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { CaretDown, CircleNotch, Eye, Globe, PencilSimple, Trash } from '@phosphor-icons/react';
import { PaymentPlan, PaymentPlans } from '@/types/payment';
import { getCurrencySymbol } from './utils/utils';
import { useCPOFullDetails } from '@/routes/financial-management/fee-plans/-services/cpo-service';
import type { CPOPackage } from '@/routes/financial-management/fee-plans/-types/cpo-types';
import { roundDiscountedPrice } from '@/utils/discounted-price';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill } from '@/components/design-system/status-chips';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table';

const getPlanPriceDetails = (plan: PaymentPlan) => {
    const symbol = getCurrencySymbol(plan.currency);
    const details = [];

    // Handle case where config is undefined
    if (!plan.config) {
        details.push(i18next.t('settingsPaymentPlanList:priceDetails.noConfig'));
        return details;
    }

    switch (plan.type) {
        case PaymentPlans.SUBSCRIPTION: {
            if (plan.config?.subscription?.customIntervals?.length > 0) {
                plan.config.subscription.customIntervals.forEach(
                    (
                        interval: {
                            price: string;
                            originalPrice?: string;
                            title?: string;
                            value: number;
                            unit: string;
                        },
                        idx: number
                    ) => {
                        const originalPrice =
                            interval.originalPrice !== undefined
                                ? parseFloat(interval.originalPrice)
                                : parseFloat(interval.price || '0');
                        let discountedPrice = parseFloat(interval.price || '0');
                        const discount = plan.config?.planDiscounts?.[`interval_${idx}`];

                        if (discount && discount.type !== 'none' && discount.amount) {
                            let discountText = '';

                            if (discount.type === 'percentage') {
                                discountedPrice =
                                    originalPrice * (1 - parseFloat(discount.amount) / 100);
                                discountText = i18next.t('settingsPaymentPlanList:priceDetails.percentOff', {
                                    amount: discount.amount,
                                });
                            } else if (discount.type === 'fixed') {
                                discountedPrice = Math.max(
                                    0,
                                    originalPrice - parseFloat(discount.amount)
                                );
                                discountText = i18next.t('settingsPaymentPlanList:priceDetails.amountOff', {
                                    symbol,
                                    amount: discount.amount,
                                });
                            }

                            discountedPrice = roundDiscountedPrice(discountedPrice, plan.currency);

                            const intervalTitle =
                                interval.title || `${interval.value} ${interval.unit}`;
                            details.push(
                                <div key={idx} className="flex items-center gap-2">
                                    <span className="text-sm text-gray-600">{intervalTitle}:</span>
                                    <span className="text-sm font-medium text-gray-400 line-through">
                                        {symbol}
                                        {originalPrice.toFixed(2)}
                                    </span>
                                    <span className="text-sm font-semibold text-success-600">
                                        {symbol}
                                        {discountedPrice.toFixed(2)}
                                    </span>
                                    <Badge
                                        variant="outline"
                                        className="border-success-200 text-xs text-success-600"
                                    >
                                        {discountText}
                                    </Badge>
                                </div>
                            );
                        } else {
                            const intervalTitle =
                                interval.title || `${interval.value} ${interval.unit}`;
                            details.push(
                                <div key={idx} className="text-sm text-gray-600">
                                    {intervalTitle}: {symbol}
                                    {originalPrice.toFixed(2)}
                                </div>
                            );
                        }
                    }
                );
            }
            break;
        }

        case PaymentPlans.UPFRONT: {
            const originalPrice = parseFloat(plan.config?.upfront?.fullPrice || '0');
            const upfrontDiscount = plan.config?.planDiscounts?.upfront;

            if (upfrontDiscount && upfrontDiscount.type !== 'none' && upfrontDiscount.amount) {
                let discountedPrice = originalPrice;
                let discountText = '';

                if (upfrontDiscount.type === 'percentage') {
                    discountedPrice =
                        originalPrice * (1 - parseFloat(upfrontDiscount.amount) / 100);
                    discountText = i18next.t('settingsPaymentPlanList:priceDetails.percentOff', {
                        amount: upfrontDiscount.amount,
                    });
                } else if (upfrontDiscount.type === 'fixed') {
                    discountedPrice = Math.max(
                        0,
                        originalPrice - parseFloat(upfrontDiscount.amount)
                    );
                    discountText = i18next.t('settingsPaymentPlanList:priceDetails.amountOff', {
                        symbol,
                        amount: upfrontDiscount.amount,
                    });
                }

                discountedPrice = roundDiscountedPrice(discountedPrice, plan.currency);

                details.push(
                    <div key="upfront-discounted" className="flex items-center gap-2">
                        <span className="text-sm text-gray-600">
                            {i18next.t('settingsPaymentPlanList:priceDetails.fullPriceLabel')}
                        </span>
                        <span className="text-sm font-medium text-gray-400 line-through">
                            {symbol}
                            {originalPrice.toFixed(2)}
                        </span>
                        <span className="text-sm font-semibold text-success-600">
                            {symbol}
                            {discountedPrice.toFixed(2)}
                        </span>
                        <Badge
                            variant="outline"
                            className="border-success-200 text-xs text-success-600"
                        >
                            {discountText}
                        </Badge>
                    </div>
                );
            } else {
                details.push(
                    i18next.t('settingsPaymentPlanList:priceDetails.fullPriceValue', {
                        symbol,
                        price: originalPrice.toFixed(2),
                    })
                );
            }
            break;
        }

        case PaymentPlans.DONATION: {
            if (plan.config?.donation?.suggestedAmounts) {
                details.push(
                    i18next.t('settingsPaymentPlanList:priceDetails.suggestedAmounts', {
                        symbol,
                        amount: plan.config.donation.suggestedAmounts,
                    })
                );
            }
            if (plan.config?.donation?.minimumAmount) {
                details.push(
                    i18next.t('settingsPaymentPlanList:priceDetails.minimumAmount', {
                        symbol,
                        amount: plan.config.donation.minimumAmount,
                    })
                );
            }
            break;
        }

        case PaymentPlans.CPO: {
            // Summary shown beneath the name before the accordion is opened.
            // Full detail (fee types + installments) is loaded on-demand via CPOExpandedDetails.
            const cpoForm = plan.config?.cpoForm;
            if (cpoForm?.feeTypes?.length) {
                // eslint-disable-next-line @typescript-eslint/no-explicit-any
                const total = cpoForm.feeTypes.reduce((s: number, ft: any) => s + (parseFloat(ft.amount ?? '0') || 0), 0);
                details.push(
                    i18next.t('settingsPaymentPlanList:priceDetails.feeTypeCount', {
                        count: cpoForm.feeTypes.length,
                    })
                );
                if (total > 0)
                    details.push(
                        i18next.t('settingsPaymentPlanList:priceDetails.total', {
                            total: total.toLocaleString('en-IN'),
                        })
                    );
                if (cpoForm.packageSessionIds?.length > 0) {
                    details.push(
                        i18next.t('settingsPaymentPlanList:priceDetails.batchLinked', {
                            count: cpoForm.packageSessionIds.length,
                        })
                    );
                }
            }
            break;
        }
    }

    return details;
};

// ─── CPO accordion helpers ────────────────────────────────────────────────────

interface NormalizedFeeType {
    id: string;
    name: string;
    code: string;
    description: string;
    totalAmount: number;
    hasInstallment: boolean;
    isRefundable: boolean;
    hasPenalty: boolean;
    penaltyPercentage: number | null;
    installments: { number: number; amount: number }[];
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
function normalizeFeeTypesFromAPI(cpoData: CPOPackage): NormalizedFeeType[] {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    return cpoData.fee_types.map((ft: any, i: number) => {
        const afv = ft.assigned_fee_value ?? {};
        return {
            id: ft.id ?? String(i),
            name: ft.name,
            code: ft.code,
            description: ft.description,
            totalAmount: afv.amount ?? 0,
            hasInstallment: afv.has_installment ?? false,
            isRefundable: afv.is_refundable ?? false,
            hasPenalty: afv.has_penalty ?? false,
            penaltyPercentage: afv.penalty_percentage ?? null,
            installments: (afv.installments ?? []).map((inst: any) => ({
                number: inst.installment_number,
                amount: inst.amount,
            })),
        };
    });
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
function normalizeFeeTypesFromForm(cpoForm: any): NormalizedFeeType[] {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    return cpoForm.feeTypes.map((ft: any) => ({
        id: String(ft.id),
        name: ft.name,
        code: ft.code,
        description: ft.description,
        totalAmount: parseFloat(ft.amount ?? '0') || 0,
        hasInstallment: ft.hasInstallment ?? false,
        isRefundable: ft.isRefundable ?? false,
        hasPenalty: ft.hasPenalty ?? false,
        penaltyPercentage: ft.penaltyPercentage ? parseFloat(ft.penaltyPercentage) : null,
        installments: (ft.installments ?? []).map((inst: any, idx: number) => ({
            number: idx + 1,
            amount: parseFloat(inst.amount ?? '0') || 0,
        })),
    }));
}

function CPOFeeTypeAccordion({ ft }: { ft: NormalizedFeeType }) {
    const { t } = useTranslation('settingsPaymentPlanList');
    const [open, setOpen] = useState(false);
    const installmentTotal = ft.installments.reduce((s, i) => s + i.amount, 0);

    return (
        <div className="overflow-hidden rounded-lg border border-gray-200">
            <button
                type="button"
                onClick={() => setOpen((v) => !v)}
                className="flex w-full cursor-pointer items-center justify-between bg-gray-50 px-4 py-3 text-left transition-colors hover:bg-gray-100"
            >
                <div className="flex items-center gap-3">
                    <div className="flex size-6 items-center justify-center rounded-full bg-neutral-100 text-xs font-medium text-neutral-700">
                        {ft.code?.slice(0, 1) || 'F'}
                    </div>
                    <div>
                        <p className="text-sm font-semibold text-gray-900">{ft.name}</p>
                        {ft.description && (
                            <p className="text-xs text-neutral-500">{ft.description}</p>
                        )}
                    </div>
                </div>
                <div className="flex items-center gap-3">
                    <div className="text-right">
                        <p className="text-sm font-semibold text-gray-800">
                            ₹{ft.totalAmount.toLocaleString('en-IN')}
                        </p>
                        {ft.hasInstallment && ft.installments.length > 0 && (
                            <p className="text-xs text-neutral-500">
                                {t('cpo.installmentCount', { count: ft.installments.length })}
                            </p>
                        )}
                    </div>
                    <div className="flex gap-1">
                        {ft.isRefundable && (
                            <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                {t('cpo.refundable')}
                            </span>
                        )}
                        {ft.hasPenalty && ft.penaltyPercentage != null && (
                            <span className="rounded-full bg-danger-50 px-2 py-0.5 text-caption font-medium text-danger-700">
                                {t('cpo.penalty', { percent: ft.penaltyPercentage })}
                            </span>
                        )}
                    </div>
                    <CaretDown
                        className={`size-4 text-gray-400 transition-transform ${open ? 'rotate-180' : ''}`}
                    />
                </div>
            </button>

            {open && (
                <div className="px-4 pb-3 pt-2">
                    {ft.hasInstallment && ft.installments.length > 0 ? (
                        <Table flush>
                            <TableHeader>
                                <TableRow>
                                    <TableHead>
                                        {t('cpo.columnNumber')}
                                    </TableHead>
                                    <TableHead>
                                        {t('cpo.columnAmount')}
                                    </TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {ft.installments.map((inst) => (
                                    <TableRow key={inst.number}>
                                        <TableCell className="text-neutral-500">{inst.number}</TableCell>
                                        <TableCell className="font-medium">
                                            ₹{inst.amount.toLocaleString('en-IN')}
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                            <TableFooter>
                                <TableRow>
                                    <TableCell className="font-semibold text-neutral-600">
                                        {t('cpo.totalLabel')}
                                    </TableCell>
                                    <TableCell className={`font-semibold ${installmentTotal === ft.totalAmount ? 'text-success-700' : 'text-neutral-800'}`}>
                                        ₹{installmentTotal.toLocaleString('en-IN')}
                                    </TableCell>
                                </TableRow>
                            </TableFooter>
                        </Table>
                    ) : (
                        <p className="text-sm text-gray-500">
                            {t('cpo.oneTimePayment', {
                                amount: ft.totalAmount.toLocaleString('en-IN'),
                            })}
                        </p>
                    )}
                </div>
            )}
        </div>
    );
}

function CPOExpandedDetails({ plan, isOpen }: { plan: PaymentPlan; isOpen: boolean }) {
    const { t } = useTranslation('settingsPaymentPlanList');
    // cpoId is the ComplexPaymentOption ID (from complex_payment_option_id on the mirror).
    // plan.id is the mirror PaymentOption ID used for makeDefault — different from the CPO id.
    const cpoId = plan.config?.cpoId || null;
    const isSavedCpo = !!cpoId;
    const { data: fullCpo, isLoading } = useCPOFullDetails(
        isSavedCpo ? cpoId : null,
        isOpen
    );

    if (!isOpen) return null;

    let feeTypes: NormalizedFeeType[] = [];
    if (isSavedCpo) {
        if (fullCpo?.fee_types?.length) {
            feeTypes = normalizeFeeTypesFromAPI(fullCpo);
        }
    } else if (plan.config?.cpoForm?.feeTypes?.length) {
        feeTypes = normalizeFeeTypesFromForm(plan.config.cpoForm);
    }

    return (
        <div className="mt-3 flex flex-col gap-2 rounded-lg bg-neutral-50 p-3">
            <p className="mb-1 text-caption font-medium text-neutral-500">
                {t('cpo.feeTypesTitle')}
            </p>
            {isLoading ? (
                <div className="flex items-center gap-2 py-4 text-sm text-neutral-500">
                    <CircleNotch className="size-4 animate-spin" />
                    {t('cpo.loadingDetails')}
                </div>
            ) : feeTypes.length === 0 ? (
                <p className="py-2 text-sm text-neutral-500">{t('cpo.noFeeTypes')}</p>
            ) : (
                feeTypes.map((ft) => <CPOFeeTypeAccordion key={ft.id} ft={ft} />)
            )}
        </div>
    );
}

function IconAction({
    label,
    onClick,
    className,
    children,
}: {
    label: string;
    onClick: () => void;
    className?: string;
    children: React.ReactNode;
}) {
    return (
        <Button
            type="button"
            variant="ghost"
            size="sm"
            aria-label={label}
            title={label}
            onClick={onClick}
            className={cn('p-2', className)}
        >
            {children}
        </Button>
    );
}

interface PaymentPlanListProps {
    title: string;
    plans: PaymentPlan[];
    onEdit?: (plan: PaymentPlan) => void;
    onDelete?: (planId: string) => void;
    onSetDefault?: (planId: string) => void;
    onPreview?: (plan: PaymentPlan) => void;
    /** Opens regional (country-based) pricing for a paid, non-CPO option. */
    onRegionalPricing?: (plan: PaymentPlan) => void;
}

export const PaymentPlanList: React.FC<PaymentPlanListProps> = ({
    title,
    plans,
    onEdit,
    onDelete,
    onSetDefault,
    onPreview,
    onRegionalPricing,
}) => {
    const { t } = useTranslation('settingsPaymentPlanList');
    const { t: tRegional } = useTranslation('settingsRegionalPricing');
    const [expandedCpoIds, setExpandedCpoIds] = useState<Set<string>>(new Set());

    const toggleCpo = (id: string) => {
        setExpandedCpoIds((prev) => {
            const next = new Set(prev);
            if (next.has(id)) next.delete(id);
            else next.add(id);
            return next;
        });
    };

    return (
        <SectionCard
            title={title}
            actions={
                <span className="text-body tabular-nums text-neutral-600">{plans.length}</span>
            }
            flush={plans.length > 0}
        >
            {plans.length === 0 ? (
                <EmptyState
                    compact
                    title={t('emptyState.title')}
                    description={t('emptyState.subtitle')}
                />
            ) : (
                <ul className="divide-y divide-neutral-200">
                    {plans.map((plan) => {
                        const isFeePlan = plan.type === PaymentPlans.CPO;
                        const isOpen = expandedCpoIds.has(plan.id);
                        const details = getPlanPriceDetails(plan);
                        const facts = [
                            t(`types.${plan.type}`, { defaultValue: plan.type }),
                            ...details.filter((detail) => typeof detail === 'string'),
                            plan.type !== PaymentPlans.FREE && !isFeePlan
                                ? t('currency', { currency: plan.currency })
                                : null,
                        ].filter(Boolean);
                        return (
                            <li key={plan.id} className="px-4 py-3 md:px-5">
                                <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
                                    <div className="min-w-0 flex-1 basis-60 space-y-0.5">
                                        <div className="flex flex-wrap items-center gap-2">
                                            <h3 className="text-body font-medium text-neutral-900">
                                                {plan.name}
                                            </h3>
                                            {plan.tag === 'DEFAULT' && (
                                                <StatusPill tone="success">
                                                    {t('badge.default')}
                                                </StatusPill>
                                            )}
                                        </div>
                                        <p className="text-caption text-neutral-600">
                                            {facts.join(' · ')}
                                        </p>
                                        {details.filter((detail) => typeof detail !== 'string')}
                                    </div>
                                    <div className="flex shrink-0 flex-wrap items-center gap-1">
                                        {isFeePlan && (
                                            <MyButton
                                                type="button"
                                                buttonType="text"
                                                scale="small"
                                                aria-expanded={isOpen}
                                                onClick={() => toggleCpo(plan.id)}
                                            >
                                                {isOpen
                                                    ? t('actions.hide')
                                                    : t('actions.viewDetails')}
                                                <CaretDown
                                                    aria-hidden
                                                    className={cn(
                                                        'size-3.5 transition-transform',
                                                        isOpen && 'rotate-180'
                                                    )}
                                                />
                                            </MyButton>
                                        )}
                                        {onSetDefault && plan.tag !== 'DEFAULT' && (
                                            <MyButton
                                                type="button"
                                                buttonType="secondary"
                                                scale="small"
                                                onClick={() => onSetDefault(plan.id)}
                                            >
                                                {t('actions.makeDefault')}
                                            </MyButton>
                                        )}
                                        {onPreview &&
                                            (plan.type === PaymentPlans.SUBSCRIPTION ||
                                                plan.type === PaymentPlans.DONATION) && (
                                                <IconAction
                                                    label={t('actions.preview')}
                                                    onClick={() => onPreview(plan)}
                                                >
                                                    <Eye className="size-4" />
                                                </IconAction>
                                            )}
                                        {onRegionalPricing &&
                                            (plan.type === PaymentPlans.SUBSCRIPTION ||
                                                plan.type === PaymentPlans.UPFRONT) && (
                                                <IconAction
                                                    label={tRegional('actions.openDialog')}
                                                    onClick={() => onRegionalPricing(plan)}
                                                >
                                                    <Globe className="size-4" />
                                                </IconAction>
                                            )}
                                        {onEdit && !isFeePlan && (
                                            <IconAction
                                                label={t('actions.edit')}
                                                onClick={() => onEdit(plan)}
                                            >
                                                <PencilSimple className="size-4" />
                                            </IconAction>
                                        )}
                                        {onDelete && !isFeePlan && (
                                            <IconAction
                                                label={t('actions.delete')}
                                                onClick={() => onDelete(plan.id)}
                                                className="text-danger-600 hover:text-danger-700"
                                            >
                                                <Trash className="size-4" />
                                            </IconAction>
                                        )}
                                    </div>
                                </div>
                                <CPOExpandedDetails plan={plan} isOpen={isOpen} />
                            </li>
                        );
                    })}
                </ul>
            )}
        </SectionCard>
    );
};
