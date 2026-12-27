/**
 * Payment reports: whether the payments list (CSV) shows the time with each date. Ticked by
 * default, which is what every report sent before this option did; unticked, the list shows the
 * date only. Used by both places a report is set up (Settings → Automations and Manage Payments).
 */
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';

interface Props {
    checked: boolean;
    onChange: (checked: boolean) => void;
    disabled?: boolean;
}

export function ReportTimeOption({ checked, onChange, disabled }: Props) {
    const { t } = useTranslation('settingsRecipeConfigureForm');
    const id = useId();
    return (
        <div className="flex items-start gap-2">
            <Checkbox
                id={id}
                checked={checked}
                onCheckedChange={(v) => onChange(v === true)}
                disabled={disabled}
                className="mt-0.5"
            />
            <div className="flex flex-col gap-0.5">
                <Label htmlFor={id} className="cursor-pointer text-body">
                    {t('reportTime.label')}
                </Label>
                <p className="text-caption text-neutral-500">{t('reportTime.hint')}</p>
            </div>
        </div>
    );
}
