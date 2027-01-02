import { useTranslation } from 'react-i18next';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';

/**
 * Global Settings → Free lessons (globalSettings.freePreview.gate): when a
 * visitor is asked for their name and phone. "second" is the default, so it
 * is stored as no key at all.
 */
const GATES = ['second', 'first', 'off'] as const;
type Gate = (typeof GATES)[number];

const gateOf = (value: unknown): Gate => {
    const gate = (value as { gate?: unknown } | null | undefined)?.gate;
    return gate === 'first' || gate === 'off' ? gate : 'second';
};

interface FreePreviewSettingsCardProps {
    value: unknown;
    onChange: (next: { gate: Gate } | undefined) => void;
}

export const FreePreviewSettingsCard = ({ value, onChange }: FreePreviewSettingsCardProps) => {
    const { t } = useTranslation('studyLibraryFreePreview');
    const gate = gateOf(value);
    return (
        <div className="space-y-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4">
            <h4 className="font-medium text-neutral-700">{t('settings.heading')}</h4>
            <p className="text-caption text-neutral-500">{t('settings.hint')}</p>
            <div className="space-y-1">
                <Label htmlFor="free-preview-gate" className="text-xs font-medium">
                    {t('settings.gate')}
                </Label>
                <Select
                    value={gate}
                    onValueChange={(next) => onChange(next === 'second' ? undefined : { gate: next as Gate })}
                >
                    <SelectTrigger id="free-preview-gate" className="bg-white">
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        {GATES.map((g) => (
                            <SelectItem key={g} value={g}>
                                {t(`settings.${g}`)}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>
            </div>
        </div>
    );
};
