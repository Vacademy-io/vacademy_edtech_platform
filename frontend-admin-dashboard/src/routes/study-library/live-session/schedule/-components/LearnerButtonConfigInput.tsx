import React, { useState, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { MyInput } from '@/components/design-system/input';
import { MyButton } from '@/components/design-system/button';
import { Label } from '@/components/ui/label';
import { LearnerButtonConfig } from '../../-constants/helper';
import { Plus } from '@phosphor-icons/react';
import type { TFunction } from 'i18next';

interface LearnerButtonConfigInputProps {
    value: LearnerButtonConfig | null | undefined;
    onChange: (value: LearnerButtonConfig | null) => void;
    disabled?: boolean;
}

function getDefaultButtonConfig(t: TFunction): LearnerButtonConfig {
    return {
        text: t('defaultButtonText'),
        url: '',
        background_color: '#1976D2',
        text_color: '#FFFFFF',
        visible: true,
    };
}

export function LearnerButtonConfigInput({
    value,
    onChange,
    disabled,
}: LearnerButtonConfigInputProps) {
    const { t } = useTranslation('studyLibraryLearnerButtonConfigInput');
    const [config, setConfig] = useState<LearnerButtonConfig | null>(value || null);

    useEffect(() => {
        setConfig(value || null);
    }, [value]);

    const handleChange = (field: keyof LearnerButtonConfig, newValue: string | boolean) => {
        if (!config) return;

        const updated = { ...config, [field]: newValue };
        setConfig(updated);
        onChange(updated);
    };

    const handleAdd = () => {
        const newConfig = getDefaultButtonConfig(t);
        setConfig(newConfig);
        onChange(newConfig);
    };

    const handleRemove = () => {
        setConfig(null);
        onChange(null);
    };

    if (!config) {
        return (
            <MyButton
                type="button"
                buttonType="secondary"
                scale="medium"
                onClick={handleAdd}
                disable={disabled}
                className="w-fit"
            >
                <Plus className="size-4" />
                {t('addCustomButton')}
            </MyButton>
        );
    }

    const colours = [
        { field: 'background_color', label: t('backgroundColor'), placeholder: '#1976D2' },
        { field: 'text_color', label: t('textColor'), placeholder: '#FFFFFF' },
    ] as const;

    return (
        <div className="rounded-lg border border-neutral-200 bg-white">
            <div className="flex items-start justify-between gap-3 border-b border-neutral-200 px-4 py-3">
                <div className="min-w-0">
                    <h4 className="text-body font-semibold text-neutral-900">
                        {t('customButtonConfiguration')}
                    </h4>
                    <p className="text-caption text-neutral-600">
                        {t('addCustomActionButtonNote')}
                    </p>
                </div>
                <button
                    type="button"
                    onClick={handleRemove}
                    disabled={disabled}
                    className="shrink-0 rounded-md px-2 py-1 text-caption font-medium text-danger-600 hover:bg-danger-50 disabled:cursor-not-allowed disabled:opacity-50"
                >
                    {t('remove')}
                </button>
            </div>

            <div className="flex flex-col gap-4 p-4">
                <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                    <div>
                        <MyInput
                            inputType="text"
                            label={t('buttonText')}
                            required
                            inputPlaceholder={t('buttonTextPlaceholder')}
                            input={config.text}
                            onChangeFunction={(e: React.ChangeEvent<HTMLInputElement>) =>
                                handleChange('text', e.target.value)
                            }
                            disabled={disabled}
                            className="w-full"
                        />
                        <p className="mt-1 text-caption tabular-nums text-neutral-600">
                            {t('charactersCount', { count: config.text.length, max: 50 })}
                        </p>
                    </div>
                    <MyInput
                        inputType="url"
                        label={t('buttonUrl')}
                        required
                        inputPlaceholder={t('buttonUrlPlaceholder')}
                        input={config.url}
                        onChangeFunction={(e: React.ChangeEvent<HTMLInputElement>) =>
                            handleChange('url', e.target.value)
                        }
                        disabled={disabled}
                        className="w-full"
                    />
                </div>

                <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                    {colours.map(({ field, label, placeholder }) => (
                        <div key={field} className="flex flex-col gap-2">
                            <Label>{label}</Label>
                            <div className="flex gap-2">
                                <input
                                    type="color"
                                    aria-label={label}
                                    value={config[field]}
                                    onChange={(e) => handleChange(field, e.target.value)}
                                    disabled={disabled}
                                    className="h-9 w-12 shrink-0 cursor-pointer rounded-md border border-neutral-300 bg-white p-1 disabled:cursor-not-allowed"
                                />
                                <MyInput
                                    inputType="text"
                                    aria-label={label}
                                    input={config[field]}
                                    onChangeFunction={(e: React.ChangeEvent<HTMLInputElement>) => {
                                        const next = e.target.value;
                                        if (/^#[0-9A-F]{0,6}$/i.test(next) || next === '') {
                                            handleChange(field, next);
                                        }
                                    }}
                                    inputPlaceholder={placeholder}
                                    disabled={disabled}
                                    className="w-full"
                                />
                            </div>
                        </div>
                    ))}
                </div>

                <div className="flex flex-col items-start gap-2">
                    <span className="text-caption text-neutral-600">{t('preview')}</span>
                    <button
                        type="button"
                        style={{
                            backgroundColor: config.background_color,
                            color: config.text_color,
                        }}
                        className="rounded-md px-4 py-2 text-body font-medium"
                        disabled
                    >
                        {config.text || t('buttonText')}
                    </button>
                </div>
            </div>
        </div>
    );
}
