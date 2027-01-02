import { useTranslation } from 'react-i18next';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { OfferPricingSettings, OfferPriceRoundingMode } from '@/types/course-settings';
import { Info } from '@phosphor-icons/react';
import { Alert, AlertDescription } from '@/components/ui/alert';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import {
    ContentTerms,
    SystemTerms,
} from '@/routes/settings/-components/NamingSettings';
import { SectionCard } from '@/components/design-system/section-card';

interface OfferPricingCardProps {
    settings: OfferPricingSettings;
    onUpdate: (settings: OfferPricingSettings) => void;
}

export const OfferPricingCard: React.FC<OfferPricingCardProps> = ({ settings, onUpdate }) => {
    const { t } = useTranslation('settingsOfferPricingCard');

    const handleToggle = (enabled: boolean) => {
        onUpdate({ ...settings, enabled });
    };

    const handleRoundingChange = (value: string) => {
        onUpdate({ ...settings, rounding: value as OfferPriceRoundingMode });
    };

    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const coursesTerm = getTerminologyPlural(ContentTerms.Course, SystemTerms.Course).toLowerCase();
    const rounding: OfferPriceRoundingMode = settings.rounding ?? 'NONE';

    return (
        <SectionCard
            title={t('title')}
            actions={
                <Switch
                    id="offer-pricing-toggle"
                    aria-label={t('title')}
                    checked={settings.enabled}
                    onCheckedChange={handleToggle}
                />
            }
            bodyClassName="space-y-4"
        >
                <Alert>
                    <Info className="size-4" />
                    <AlertDescription>
                        {t('alert.description', { courseTerm, coursesTerm })}
                    </AlertDescription>
                </Alert>

                {settings.enabled && (
                    <div className="space-y-2">
                        <Label className="text-sm font-medium">{t('rounding.label')}</Label>
                        <p className="text-xs text-neutral-500">{t('rounding.description')}</p>
                        <RadioGroup
                            value={rounding}
                            onValueChange={handleRoundingChange}
                            className="flex flex-col gap-2 pt-1"
                        >
                            <div className="flex items-center gap-2">
                                <RadioGroupItem value="NONE" id="offer-rounding-none" />
                                <Label
                                    htmlFor="offer-rounding-none"
                                    className="cursor-pointer font-normal"
                                >
                                    {t('rounding.options.none')}
                                </Label>
                            </div>
                            <div className="flex items-center gap-2">
                                <RadioGroupItem value="CEIL" id="offer-rounding-ceil" />
                                <Label
                                    htmlFor="offer-rounding-ceil"
                                    className="cursor-pointer font-normal"
                                >
                                    {t('rounding.options.ceil')}
                                </Label>
                            </div>
                            <div className="flex items-center gap-2">
                                <RadioGroupItem value="FLOOR" id="offer-rounding-floor" />
                                <Label
                                    htmlFor="offer-rounding-floor"
                                    className="cursor-pointer font-normal"
                                >
                                    {t('rounding.options.floor')}
                                </Label>
                            </div>
                        </RadioGroup>
                    </div>
                )}
            </SectionCard>
    );
};
