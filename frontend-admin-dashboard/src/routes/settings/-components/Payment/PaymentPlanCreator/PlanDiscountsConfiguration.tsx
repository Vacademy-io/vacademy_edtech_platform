import React from 'react';
import { useTranslation } from 'react-i18next';
import { Input } from '@/components/ui/input';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Info } from '@phosphor-icons/react';
import { PaymentPlans } from '@/types/payment';
import { roundDiscountedPrice } from '@/utils/discounted-price';
import { SectionCard } from '@/components/design-system/section-card';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { formatCurrency } from '@/lib/formatters';

interface CustomInterval {
    value: number;
    unit: 'days' | 'months';
    price: number;
    features?: string[];
    newFeature?: string;
    title?: string;
}

interface PlanDiscountsConfigurationProps {
    planType: string;
    currency: string;
    customIntervals: CustomInterval[];
    upfrontPrice: string;
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    planDiscounts: Record<string, any>;
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    onPlanDiscountsChange: (discounts: Record<string, any>) => void;
    getCurrencySymbol: (currency: string) => string;
}

export const PlanDiscountsConfiguration: React.FC<PlanDiscountsConfigurationProps> = ({
    planType,
    currency,
    customIntervals,
    upfrontPrice,
    planDiscounts,
    onPlanDiscountsChange,
    getCurrencySymbol,
}) => {
    const { t } = useTranslation('settingsPlanDiscountsConfiguration');

    /** Whole prices without .00; rupees in lakhs. */
    const price = (amount: number) =>
        formatCurrency(amount, currency, { minimumFractionDigits: 0 });

    const updateDiscount = (key: string, type: string, amount: string) => {
        const updatedDiscounts = {
            ...planDiscounts,
            [key]: {
                type,
                amount: type === 'none' ? '' : amount,
            },
        };
        onPlanDiscountsChange(updatedDiscounts);
    };

    const calculateFinalPrice = (
        originalPrice: number,
        discountType: string,
        discountAmount: string
    ) => {
        let finalPrice = originalPrice;
        if (discountType === 'percentage' && discountAmount) {
            finalPrice = originalPrice * (1 - parseFloat(discountAmount) / 100);
        } else if (discountType === 'fixed' && discountAmount) {
            finalPrice = Math.max(0, originalPrice - parseFloat(discountAmount));
        }
        return discountType === 'none' || !discountAmount
            ? finalPrice
            : roundDiscountedPrice(finalPrice, currency);
    };

    return (
        <SectionCard title={t('header.title')} description={t('header.subtitle')}>
            {planType === PaymentPlans.SUBSCRIPTION && customIntervals.length > 0 ? (
                <Table flush>
                    <TableHeader>
                        <TableRow>
                            <TableHead>{t('table.headers.subscriptionInterval')}</TableHead>
                            <TableHead>{t('table.headers.originalPrice')}</TableHead>
                            <TableHead>{t('table.headers.discountType')}</TableHead>
                            <TableHead>{t('table.headers.discountAmount')}</TableHead>
                            <TableHead>{t('table.headers.finalPrice')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {customIntervals.map((interval, idx) => {
                            const originalPrice = parseFloat(String(interval.price || '0'));
                            const discountKey = `interval_${idx}`;
                            const discountType = planDiscounts[discountKey]?.type || 'none';
                            const discountAmount = planDiscounts[discountKey]?.amount || '';
                            const finalPrice = calculateFinalPrice(
                                originalPrice,
                                discountType,
                                discountAmount
                            );

                            return (
                                <TableRow key={idx}>
                                    <TableCell>
                                        <span className="font-medium">
                                            {interval.title ||
                                                t('table.intervalPlanFallback', {
                                                    value: interval.value,
                                                    unit: interval.unit,
                                                })}
                                        </span>
                                    </TableCell>
                                    <TableCell>
                                        <span className="font-medium">{price(originalPrice)}</span>
                                    </TableCell>
                                    <TableCell>
                                        <Select
                                            value={discountType}
                                            onValueChange={(value) =>
                                                updateDiscount(discountKey, value, discountAmount)
                                            }
                                        >
                                            <SelectTrigger className="w-32">
                                                <SelectValue />
                                            </SelectTrigger>
                                            <SelectContent>
                                                <SelectItem value="none">
                                                    {t('discountOptions.none')}
                                                </SelectItem>
                                                <SelectItem value="percentage">
                                                    {t('discountOptions.percentage')}
                                                </SelectItem>
                                                <SelectItem value="fixed">
                                                    {t('discountOptions.fixed')}
                                                </SelectItem>
                                            </SelectContent>
                                        </Select>
                                    </TableCell>
                                    <TableCell>
                                        {discountType !== 'none' ? (
                                            <div className="flex items-center space-x-2">
                                                {discountType === 'fixed' && (
                                                    <span className="text-sm">
                                                        {getCurrencySymbol(currency)}
                                                    </span>
                                                )}
                                                <Input
                                                    type="number"
                                                    min="0"
                                                    max={
                                                        discountType === 'percentage'
                                                            ? 100
                                                            : originalPrice
                                                    }
                                                    placeholder={
                                                        discountType === 'percentage'
                                                            ? t('placeholders.percentage')
                                                            : t('placeholders.fixed')
                                                    }
                                                    value={discountAmount}
                                                    onChange={(e) =>
                                                        updateDiscount(
                                                            discountKey,
                                                            discountType,
                                                            e.target.value
                                                        )
                                                    }
                                                    className="w-20"
                                                />
                                                {discountType === 'percentage' && (
                                                    <span className="text-sm">%</span>
                                                )}
                                            </div>
                                        ) : (
                                            <span className="text-gray-400">-</span>
                                        )}
                                    </TableCell>
                                    <TableCell>
                                        <span
                                            className={`font-medium ${finalPrice < originalPrice ? 'text-success-600' : 'text-gray-900'}`}
                                        >
                                            {price(finalPrice)}
                                        </span>
                                        {finalPrice < originalPrice && (
                                            <div className="text-xs text-gray-500">
                                                {t('table.savePrefix')}{' '}
                                                {price(originalPrice - finalPrice)}
                                            </div>
                                        )}
                                    </TableCell>
                                </TableRow>
                            );
                        })}
                    </TableBody>
                </Table>
            ) : planType === PaymentPlans.UPFRONT ? (
                <Table flush>
                    <TableHeader>
                        <TableRow>
                            <TableHead>{t('table.headers.planType')}</TableHead>
                            <TableHead>{t('table.headers.originalPrice')}</TableHead>
                            <TableHead>{t('table.headers.discountType')}</TableHead>
                            <TableHead>{t('table.headers.discountAmount')}</TableHead>
                            <TableHead>{t('table.headers.finalPrice')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        <TableRow>
                            <TableCell>
                                <span className="font-medium">{t('table.oneTimePayment')}</span>
                            </TableCell>
                            <TableCell>
                                <span className="font-medium">
                                    {price(parseFloat(upfrontPrice || '0'))}
                                </span>
                            </TableCell>
                            <TableCell>
                                <Select
                                    value={planDiscounts.upfront?.type || 'none'}
                                    onValueChange={(value) =>
                                        updateDiscount(
                                            'upfront',
                                            value,
                                            planDiscounts.upfront?.amount || ''
                                        )
                                    }
                                >
                                    <SelectTrigger className="w-32">
                                        <SelectValue />
                                    </SelectTrigger>
                                    <SelectContent>
                                        <SelectItem value="none">
                                            {t('discountOptions.none')}
                                        </SelectItem>
                                        <SelectItem value="percentage">
                                            {t('discountOptions.percentage')}
                                        </SelectItem>
                                        <SelectItem value="fixed">
                                            {t('discountOptions.fixed')}
                                        </SelectItem>
                                    </SelectContent>
                                </Select>
                            </TableCell>
                            <TableCell>
                                {planDiscounts.upfront?.type !== 'none' ? (
                                    <div className="flex items-center gap-x-2">
                                        {planDiscounts.upfront?.type === 'fixed' && (
                                            <span className="text-sm">
                                                {getCurrencySymbol(currency)}
                                            </span>
                                        )}
                                        <Input
                                            type="number"
                                            min="0"
                                            max={
                                                planDiscounts.upfront?.type === 'percentage'
                                                    ? 100
                                                    : parseFloat(upfrontPrice || '0')
                                            }
                                            placeholder={
                                                planDiscounts.upfront?.type === 'percentage'
                                                    ? t('placeholders.percentage')
                                                    : t('placeholders.fixed')
                                            }
                                            value={planDiscounts.upfront?.amount || ''}
                                            onChange={(e) =>
                                                updateDiscount(
                                                    'upfront',
                                                    planDiscounts.upfront?.type || 'percentage',
                                                    e.target.value
                                                )
                                            }
                                            className="w-20"
                                        />
                                        {planDiscounts.upfront?.type === 'percentage' && (
                                            <span className="text-sm">%</span>
                                        )}
                                    </div>
                                ) : (
                                    <span className="text-gray-400">-</span>
                                )}
                            </TableCell>
                            <TableCell>
                                {(() => {
                                    const originalPrice = parseFloat(upfrontPrice || '0');
                                    const discountType = planDiscounts.upfront?.type || 'none';
                                    const discountAmount = planDiscounts.upfront?.amount || '';
                                    const finalPrice = calculateFinalPrice(
                                        originalPrice,
                                        discountType,
                                        discountAmount
                                    );

                                    return (
                                        <>
                                            <span
                                                className={`font-medium ${finalPrice < originalPrice ? 'text-success-600' : 'text-gray-900'}`}
                                            >
                                                {price(finalPrice)}
                                            </span>
                                            {finalPrice < originalPrice && (
                                                <div className="text-xs text-gray-500">
                                                    {t('table.savePrefix')}{' '}
                                                    {price(originalPrice - finalPrice)}
                                                </div>
                                            )}
                                        </>
                                    );
                                })()}
                            </TableCell>
                        </TableRow>
                    </TableBody>
                </Table>
            ) : (
                <Alert>
                    <Info className="size-4" />
                    <AlertDescription>{t('emptyState')}</AlertDescription>
                </Alert>
            )}
        </SectionCard>
    );
};
