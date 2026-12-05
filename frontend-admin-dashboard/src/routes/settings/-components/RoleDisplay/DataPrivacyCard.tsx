import { Card, CardHeader, CardTitle, CardDescription, CardContent } from '@/components/ui/card';
import { Switch } from '@/components/ui/switch';
import { useTranslation } from 'react-i18next';
import type { DataPrivacySettings } from '@/types/display-settings';
import { resolveTransferBlocks } from '@/lib/privacy/transfer-blocks';

interface DataPrivacyCardProps {
    settings: DataPrivacySettings | undefined;
    onChange: (next: DataPrivacySettings) => void;
}

const FLAGS = [
    'maskLeadNames',
    'maskPhoneNumbers',
    'maskEmails',
    'blockExport',
    'blockImport',
] as const satisfies ReadonlyArray<keyof DataPrivacySettings>;

export const DataPrivacyCard = ({ settings, onChange }: DataPrivacyCardProps) => {
    const { t } = useTranslation('settingsDataPrivacyCard');
    const current = { ...settings, ...resolveTransferBlocks(settings) };

    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('header.title')}</CardTitle>
                <CardDescription>{t('header.description')}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-2">
                {FLAGS.map((flag) => (
                    <div key={flag} className="flex items-center justify-between gap-4 py-3.5">
                        <div>
                            <div className="text-sm font-medium text-neutral-800">
                                {t(`rows.${flag}.label`)}
                            </div>
                            <div className="mt-0.5 text-caption text-neutral-500">
                                {t(`rows.${flag}.hint`)}
                            </div>
                        </div>
                        <Switch
                            checked={current[flag] === true}
                            onCheckedChange={(checked) => {
                                const next = { ...current, [flag]: checked };
                                onChange({
                                    ...next,
                                    blockExportImport: next.blockExport || next.blockImport,
                                });
                            }}
                        />
                    </div>
                ))}
            </CardContent>
        </Card>
    );
};

export default DataPrivacyCard;
