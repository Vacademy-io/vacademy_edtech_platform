import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getCatalogueTags } from '@/routes/manage-pages/-services/catalogue-service';

/** Select value for "no course format": Radix Select items cannot have an empty value. */
const NO_FORMAT = '__none__';

export interface InvoiceItemDescriptionPatch {
    courseFormatSiteTag?: string;
    itemDescriptionShowPaymentMode?: boolean;
    itemDescriptionShowTransactionId?: boolean;
}

interface Props {
    courseFormatSiteTag: string | undefined;
    showPaymentMode: boolean;
    showTransactionId: boolean;
    onChange: (patch: InvoiceItemDescriptionPatch) => void;
}

/**
 * What an invoice item's Description shows: the course format taken from one of the
 * institute's websites (INVOICE_SETTING.courseFormatSiteTag), the payment mode and the
 * transaction id (INVOICE_SETTING.itemDescriptionShowPaymentMode / ...ShowTransactionId).
 */
export function InvoiceItemDescriptionSection({
    courseFormatSiteTag,
    showPaymentMode,
    showTransactionId,
    onChange,
}: Props) {
    const { t } = useTranslation('settingsInvoice');
    const instituteId = getCurrentInstituteId();
    const { data: sites, isLoading } = useQuery({
        queryKey: ['invoice-course-format-sites', instituteId],
        queryFn: () => getCatalogueTags(instituteId!),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    const siteTags = (sites ?? [])
        .filter((site) => site.tagName && site.status !== 'ARCHIVED')
        .map((site) => site.tagName);
    // A saved tag no website has; until the websites load it is shown as the bare tag.
    const missing = !!courseFormatSiteTag && !siteTags.includes(courseFormatSiteTag);

    return (
        <div className="space-y-3 border-t border-neutral-100 pt-4 first:border-t-0 first:pt-0">
            <div className="space-y-0.5">
                <Label>{t('general.itemDescription.label')}</Label>
                <p className="text-xs text-muted-foreground">{t('general.itemDescription.hint')}</p>
            </div>
            <div className="space-y-1.5">
                <Label>{t('general.itemDescription.formatLabel')}</Label>
                <Select
                    value={courseFormatSiteTag || NO_FORMAT}
                    onValueChange={(v) =>
                        onChange({ courseFormatSiteTag: v === NO_FORMAT ? undefined : v })
                    }
                >
                    <SelectTrigger aria-label={t('general.itemDescription.formatLabel')} className="sm:max-w-md">
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        <SelectItem value={NO_FORMAT}>{t('general.itemDescription.noFormat')}</SelectItem>
                        {siteTags.map((tag) => (
                            <SelectItem key={tag} value={tag}>
                                {tag}
                            </SelectItem>
                        ))}
                        {missing && (
                            <SelectItem value={courseFormatSiteTag!}>
                                {isLoading
                                    ? courseFormatSiteTag
                                    : t('general.itemDescription.missingSite', {
                                          tag: courseFormatSiteTag,
                                      })}
                            </SelectItem>
                        )}
                    </SelectContent>
                </Select>
                <p className="text-xs text-muted-foreground">
                    {t('general.itemDescription.formatHint')}
                </p>
            </div>
            <div className="flex items-center justify-between gap-4">
                <Label htmlFor="invoice-item-payment-mode" className="cursor-pointer">
                    {t('general.itemDescription.paymentMode')}
                </Label>
                <Switch
                    id="invoice-item-payment-mode"
                    checked={showPaymentMode}
                    onCheckedChange={(v) => onChange({ itemDescriptionShowPaymentMode: v })}
                />
            </div>
            <div className="flex items-center justify-between gap-4">
                <Label htmlFor="invoice-item-transaction-id" className="cursor-pointer">
                    {t('general.itemDescription.transactionId')}
                </Label>
                <Switch
                    id="invoice-item-transaction-id"
                    checked={showTransactionId}
                    onCheckedChange={(v) => onChange({ itemDescriptionShowTransactionId: v })}
                />
            </div>
        </div>
    );
}
