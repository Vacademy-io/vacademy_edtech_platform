import { Prohibit } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import type { ModeType } from '@/services/announcement';
import { Skeleton } from '@/components/ui/skeleton';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';
import { buildModeMeta } from '../../-utils/constants';
import { ModeSettingsForm } from '../ModeSettingsForm';
import { FieldError, SectionCard } from '../primitives';
import type { FieldErrors, ModeSettings } from '../../-types';
import { ChoiceCard } from '@/components/design-system/choice-card';

interface DisplayLocationsStepProps {
    modes: ModeType[];
    modeSettings: Partial<Record<ModeType, ModeSettings>>;
    allowedModes: Partial<Record<ModeType, boolean>>;
    loading: boolean;
    onToggle: (mode: ModeType) => void;
    onSettingsChange: (mode: ModeType, settings: ModeSettings) => void;
    errors: FieldErrors;
    showErrors: boolean;
}

export function DisplayLocationsStep({
    modes,
    modeSettings,
    allowedModes,
    loading,
    onToggle,
    onSettingsChange,
    errors,
    showErrors,
}: DisplayLocationsStepProps) {
    const { t } = useTranslation('announcementCreateDisplayLocationsStep');
    const modeMeta = buildModeMeta(t);

    return (
        <div className="space-y-6">
            <SectionCard
                title={t('title')}
                description={t('description')}
                invalid={showErrors && Boolean(errors.modes)}
            >
                {loading ? (
                    <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                        {[0, 1, 2, 3, 4, 5].map((key) => (
                            <Skeleton key={key} className="h-24 rounded-lg" />
                        ))}
                    </div>
                ) : (
                    <TooltipProvider delayDuration={200}>
                        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                            {modeMeta.map((meta) => {
                                const selected = modes.includes(meta.type);
                                const blocked = allowedModes[meta.type] === false;
                                const card = (
                                    <ChoiceCard
                                        title={meta.label}
                                        description={meta.description}
                                        icon={blocked ? Prohibit : meta.Icon}
                                        selected={selected}
                                        multiple
                                        disabled={blocked}
                                        onSelect={() => onToggle(meta.type)}
                                    />
                                );

                                return (
                                    <div key={meta.type}>
                                        {blocked ? (
                                            <Tooltip>
                                                <TooltipTrigger asChild>
                                                    <span className="block">{card}</span>
                                                </TooltipTrigger>
                                                <TooltipContent>
                                                    {t('blockedTooltip', { label: meta.label })}
                                                </TooltipContent>
                                            </Tooltip>
                                        ) : (
                                            card
                                        )}
                                    </div>
                                );
                            })}
                        </div>
                    </TooltipProvider>
                )}
                <FieldError message={showErrors ? errors.modes : undefined} />
            </SectionCard>

            {modes.map((mode) => {
                const meta = modeMeta.find((m) => m.type === mode);
                if (!meta) return null;
                const hasError =
                    showErrors &&
                    Object.keys(errors).some((key) => key.startsWith(`modes.${mode}.`));
                return (
                    <SectionCard
                        key={mode}
                        title={t('settingsTitle', { label: meta.label })}
                        description={meta.description}
                        invalid={hasError}
                    >
                        <ModeSettingsForm
                            mode={mode}
                            settings={modeSettings[mode] ?? {}}
                            onChange={(settings) => onSettingsChange(mode, settings)}
                            errors={errors}
                            showErrors={showErrors}
                        />
                    </SectionCard>
                );
            })}
        </div>
    );
}
