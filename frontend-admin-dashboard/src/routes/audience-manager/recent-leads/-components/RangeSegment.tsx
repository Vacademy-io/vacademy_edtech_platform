import { useTranslation } from 'react-i18next';
import { Segmented } from '@/components/design-system/segmented';

/**
 * Submitted-date window as a segmented control: 24h · 7d · 15d ·
 * 30d · All · Custom. Same values and handler as the dropdown it replaces.
 */
export function RangeSegment({
    value,
    options,
    onChange,
    disabled,
}: {
    value: string;
    options: string[];
    onChange: (value: string) => void;
    disabled?: boolean;
}) {
    const { t } = useTranslation('crmPages');
    return (
        <Segmented
            options={options.map((o) => ({
                value: o,
                label: t(`range.${o}`, { defaultValue: o }),
                disabled,
            }))}
            value={value}
            onChange={onChange}
        />
    );
}
