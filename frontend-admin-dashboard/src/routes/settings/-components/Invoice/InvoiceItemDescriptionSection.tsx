import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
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
}

interface Props {
    courseFormatSiteTag: string | undefined;
    onChange: (patch: InvoiceItemDescriptionPatch) => void;
}

/**
 * What an invoice item's Description shows: the course format taken from one of the
 * institute's websites (INVOICE_SETTING.courseFormatSiteTag).
 */
export function InvoiceItemDescriptionSection({ courseFormatSiteTag, onChange }: Props) {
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
        <div className="space-y-3 rounded-lg border p-3">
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
                    <SelectTrigger className="sm:max-w-md">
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
        </div>
    );
}
