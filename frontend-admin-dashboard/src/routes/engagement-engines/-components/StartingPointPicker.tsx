import { useTranslation } from 'react-i18next';
import { CheckCircle } from '@phosphor-icons/react';
import { SectionCard } from '@/components/design-system/section-card';
import { ChoiceCard } from '@/components/design-system/choice-card';

/** What a new engine is for. It only chooses the starting settings and the brief writer. */
export type EngineUseCase = 'GENERAL' | 'ADMISSIONS';

const OPTIONS: { value: EngineUseCase; key: string }[] = [
    { value: 'ADMISSIONS', key: 'admissions' },
    { value: 'GENERAL', key: 'general' },
];

/**
 * The first question of a new engine: start from the admissions settings (a college or
 * university following up its enquiries) or from a blank engine. Picking one fills in the
 * later steps; everything it fills can still be changed there.
 */
export function StartingPointPicker({
    value,
    onChange,
}: {
    value: EngineUseCase;
    onChange: (next: EngineUseCase) => void;
}) {
    const { t } = useTranslation('engagementEnginesCreateIndex');
    return (
        <SectionCard
            title={<span id="engine-starting-point">{t('startingPoint.title')}</span>}
            description={t('startingPoint.hint')}
            bodyClassName="flex flex-col gap-3"
        >
            <div
                className="grid gap-3 md:grid-cols-2"
                role="radiogroup"
                aria-labelledby="engine-starting-point"
            >
                {OPTIONS.map(({ value: option, key }) => (
                    <ChoiceCard
                        key={option}
                        role="radio"
                        title={t(`startingPoint.${key}.title`)}
                        description={t(`startingPoint.${key}.text`)}
                        selected={value === option}
                        onSelect={() => onChange(option)}
                    />
                ))}
            </div>
            {value === 'ADMISSIONS' && (
                <p role="status" className="flex items-start gap-2 text-success-700">
                    <CheckCircle size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
                    <span className="text-caption">{t('startingPoint.applied')}</span>
                </p>
            )}
        </SectionCard>
    );
}
