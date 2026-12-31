import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CheckCircle, Tag, Warning } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { cn } from '@/lib/utils';
import type { PurchaseQuote } from '@/services/ai-plans/storefront';

const inr = (amount: number) =>
    new Intl.NumberFormat('en-IN', {
        style: 'currency',
        currency: 'INR',
        maximumFractionDigits: 2,
        minimumFractionDigits: 0,
    }).format(amount);

/**
 * A purchase line by line, as the server priced it: the plan or pages, the one-time setup charge
 * on a first payment, what a coupon took off, GST and the total. Shared by the plan checkout and
 * the add-pages dialog.
 */
export function PurchaseQuoteSummary({ quote }: { quote: PurchaseQuote }) {
    const { t } = useTranslation('aiPlans');
    return (
        <dl className="space-y-1 text-sm">
            {quote.lines.map((line) => (
                <div key={line.kind} className="flex flex-col gap-0.5">
                    <div className="flex justify-between gap-3 text-neutral-700">
                        <dt className="min-w-0">
                            {line.kind === 'SETUP' ? t('quote.setup', line.label) : line.label}
                        </dt>
                        <dd
                            className={cn(
                                'shrink-0 tabular-nums',
                                line.discount_inr > 0 && 'text-neutral-400 line-through'
                            )}
                        >
                            {inr(line.list_inr)}
                        </dd>
                    </div>
                    {line.discount_inr > 0 && (
                        <div className="flex justify-between gap-3 text-success-700">
                            <dt>
                                {line.base_inr <= 0
                                    ? t('quote.waived', 'Waived with your coupon')
                                    : t('quote.discount', 'Coupon discount')}
                            </dt>
                            <dd className="shrink-0 tabular-nums">−{inr(line.discount_inr)}</dd>
                        </div>
                    )}
                </div>
            ))}
            <div className="flex justify-between gap-3 border-t border-dashed border-neutral-200 pt-2 text-neutral-600">
                <dt>{t('quote.gst', 'GST (18%)')}</dt>
                <dd className="tabular-nums">{inr(quote.tax_inr)}</dd>
            </div>
            <div className="flex justify-between gap-3 font-semibold text-neutral-900">
                <dt>{t('checkout.total')}</dt>
                <dd className="tabular-nums">{inr(quote.total_inr)}</dd>
            </div>
        </dl>
    );
}

/** "Have a coupon code?": applies on demand; the parent re-quotes with the applied code. */
export function CouponField({
    applied,
    result,
    onApply,
    busy,
}: {
    /** The code currently applied (sent with the quote), or ''. */
    applied: string;
    /** What the server said about it. */
    result: PurchaseQuote['coupon'];
    onApply: (code: string) => void;
    busy?: boolean;
}) {
    const { t } = useTranslation('aiPlans');
    const [open, setOpen] = useState(!!applied);
    const [code, setCode] = useState(applied);
    if (!open) {
        return (
            <button
                type="button"
                className="flex items-center gap-1 text-caption font-medium text-primary-500"
                onClick={() => setOpen(true)}
            >
                <Tag size={14} />
                {t('quote.haveCoupon', 'Have a coupon code?')}
            </button>
        );
    }
    return (
        <div className="flex flex-col gap-1">
            <div className="flex items-end gap-2">
                <MyInput
                    label={t('quote.couponLabel', 'Coupon code')}
                    inputType="text"
                    input={code}
                    onChangeFunction={(e) =>
                        setCode(e.target.value.toUpperCase().replace(/\s/g, ''))
                    }
                    className="w-full sm:w-full"
                />
                {applied && applied === code ? (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => {
                            setCode('');
                            onApply('');
                        }}
                    >
                        {t('quote.remove', 'Remove')}
                    </MyButton>
                ) : (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        disable={busy || code.trim().length < 3}
                        onClick={() => onApply(code.trim())}
                    >
                        {t('quote.apply', 'Apply')}
                    </MyButton>
                )}
            </div>
            {applied && result && (
                <p
                    className={cn(
                        'flex items-center gap-1 text-caption',
                        result.applied ? 'text-success-700' : 'text-danger-600'
                    )}
                >
                    {result.applied ? (
                        <CheckCircle size={14} weight="fill" />
                    ) : (
                        <Warning size={14} weight="fill" />
                    )}
                    {result.applied
                        ? t('quote.applied', {
                              amount: inr(result.discount_inr),
                              defaultValue: 'Coupon applied: {{amount}} off',
                          })
                        : result.message}
                </p>
            )}
        </div>
    );
}
