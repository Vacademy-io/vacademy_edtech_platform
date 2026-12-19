import { useTranslation } from 'react-i18next';
import type { Icon } from '@phosphor-icons/react';
import { CheckCircle, FilePlus, GraduationCap } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';

/** What a new engine is for. It only chooses the starting settings and the brief writer. */
export type EngineUseCase = 'GENERAL' | 'ADMISSIONS';

const OPTIONS: { value: EngineUseCase; icon: Icon; key: string }[] = [
    { value: 'ADMISSIONS', icon: GraduationCap, key: 'admissions' },
    { value: 'GENERAL', icon: FilePlus, key: 'general' },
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
        <section className="flex flex-col gap-3 rounded-xl border border-neutral-200 bg-neutral-50 p-4">
            <div>
                <p id="engine-starting-point" className="font-semibold text-neutral-800">
                    <span className="text-subtitle">{t('startingPoint.title')}</span>
                </p>
                <p className="text-neutral-500">
                    <span className="text-caption">{t('startingPoint.hint')}</span>
                </p>
            </div>
            <div
                className="grid gap-2 md:grid-cols-2"
                role="radiogroup"
                aria-labelledby="engine-starting-point"
            >
                {OPTIONS.map(({ value: option, icon: I, key }) => {
                    const on = value === option;
                    return (
                        <button
                            key={option}
                            type="button"
                            role="radio"
                            aria-checked={on}
                            onClick={() => onChange(option)}
                            className={cn(
                                'flex items-start gap-3 rounded-lg border bg-white p-3 text-start transition-colors',
                                on
                                    ? 'border-primary-400 bg-primary-50'
                                    : 'border-neutral-200 hover:bg-neutral-50'
                            )}
                        >
                            <I
                                size={20}
                                weight="duotone"
                                className="mt-0.5 shrink-0 text-primary-500"
                            />
                            <span className="flex flex-col">
                                <span className="font-medium text-neutral-800">
                                    <span className="text-body">
                                        {t(`startingPoint.${key}.title`)}
                                    </span>
                                </span>
                                <span className="text-neutral-500">
                                    <span className="text-caption">
                                        {t(`startingPoint.${key}.text`)}
                                    </span>
                                </span>
                            </span>
                        </button>
                    );
                })}
            </div>
            {value === 'ADMISSIONS' && (
                <p role="status" className="flex items-start gap-2 text-success-600">
                    <CheckCircle size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
                    <span className="text-caption">{t('startingPoint.applied')}</span>
                </p>
            )}
        </section>
    );
}
