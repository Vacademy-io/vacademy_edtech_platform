import { Switch } from '@/components/ui/switch';
import { useTranslation } from 'react-i18next';
import type { DataPrivacySettings } from '@/types/display-settings';
import { resolveTransferBlocks } from '@/lib/privacy/transfer-blocks';
import { cn } from '@/lib/utils';
import { SectionCard } from '@/components/design-system/section-card';

interface DataPrivacyCardProps {
    settings: DataPrivacySettings | undefined;
    onChange: (next: DataPrivacySettings) => void;
}

const FLAGS = [
    'maskLeadNames',
    'maskPhoneNumbers',
    'showPhoneCountryCode',
    'maskEmails',
    'blockExport',
    'blockImport',
] as const satisfies ReadonlyArray<keyof DataPrivacySettings>;

export const DataPrivacyCard = ({ settings, onChange }: DataPrivacyCardProps) => {
    const { t } = useTranslation('settingsDataPrivacyCard');
    const current = { ...settings, ...resolveTransferBlocks(settings) };

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.description')}
            bodyClassName="space-y-2"
        >
            {FLAGS.map((flag) => {
                // Only means something while phone numbers are masked.
                const nested = flag === 'showPhoneCountryCode';
                const disabled = nested && current.maskPhoneNumbers !== true;
                return (
                    <div
                        key={flag}
                        className={cn(
                            'flex items-center justify-between gap-4 py-3.5',
                            nested && 'ps-6',
                            disabled && 'opacity-50'
                        )}
                    >
                        <div>
                            <div className="text-sm font-medium text-neutral-800">
                                {t(`rows.${flag}.label`)}
                            </div>
                            <div className="mt-0.5 text-caption text-neutral-500">
                                {t(`rows.${flag}.hint`)}
                            </div>
                        </div>
                        <Switch
                            aria-label={t(`rows.${flag}.label`)}
                            checked={current[flag] === true}
                            disabled={disabled}
                            onCheckedChange={(checked) => {
                                const next = { ...current, [flag]: checked };
                                onChange({
                                    ...next,
                                    blockExportImport: next.blockExport || next.blockImport,
                                });
                            }}
                        />
                    </div>
                );
            })}
        </SectionCard>
    );
};

export default DataPrivacyCard;
