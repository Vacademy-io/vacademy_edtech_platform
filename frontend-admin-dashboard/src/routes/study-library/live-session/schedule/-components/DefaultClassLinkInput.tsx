import React from 'react';
import { useTranslation } from 'react-i18next';
import { MyInput } from '@/components/design-system/input';
import { Link, BookOpen, Trash, Plus, Copy } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';

interface DefaultClassLinkInputProps {
    value: string | null | undefined;
    onChange: (value: string | null) => void;
    disabled?: boolean;
    classNameValue?: string | null | undefined;
    onClassNameChange?: (value: string | null) => void;
    onCopy?: () => void;
}

export function DefaultClassLinkInput({
    value,
    onChange,
    disabled,
    classNameValue,
    onClassNameChange,
    onCopy,
}: DefaultClassLinkInputProps) {
    const { t } = useTranslation('studyLibraryDefaultClassLinkInput');
    if (value === null || value === undefined) {
        return (
            <button
                type="button"
                onClick={() => onChange('')}
                disabled={disabled}
                className="group flex items-center gap-3 rounded-lg border border-dashed border-neutral-300 bg-gray-50/60 px-4 py-3 text-start text-sm transition-colors hover:border-primary/50 hover:bg-primary/5 disabled:cursor-not-allowed disabled:opacity-50"
            >
                <Plus className="size-5 shrink-0 text-neutral-500" />
                <div>
                    <span className="font-semibold text-gray-700 group-hover:text-primary">
                        {t('addDefaultLinkForThisDay')}
                    </span>
                    <p className="mt-0.5 text-xs text-neutral-500">
                        {t('shownToLearnersWhenNotLive')}
                    </p>
                </div>
            </button>
        );
    }

    return (
        <div className="overflow-hidden rounded-lg border border-neutral-200 bg-card transition-all duration-200">
            {/* Header */}
            <div className="flex items-center justify-between border-b border-neutral-200 bg-neutral-50 px-4 py-2.5">
                <div className="flex items-center gap-2.5">
                    <div>
                        <h4 className="text-body font-semibold text-neutral-900">
                            {t('defaultLink')}
                        </h4>
                        <p className="text-2xs leading-tight text-gray-500">
                            {t('shownWhenNotLive')}
                        </p>
                    </div>
                </div>
                <div className="flex items-center gap-1">
                    {onCopy && (
                        <button
                            type="button"
                            onClick={onCopy}
                            disabled={disabled}
                            className="group/btn flex items-center gap-1.5 rounded-md px-2.5 py-1.5 text-xs font-medium text-primary-600 transition-all duration-150 hover:bg-primary-50 disabled:cursor-not-allowed disabled:opacity-50"
                        >
                            <Copy size={13} weight="bold" />
                            <span>{t('copy')}</span>
                        </button>
                    )}
                    <button
                        type="button"
                        onClick={() => {
                            onChange(null);
                            onClassNameChange?.(null);
                        }}
                        disabled={disabled}
                        className="group/btn flex items-center gap-1.5 rounded-md px-2.5 py-1.5 text-xs font-medium text-red-500 transition-all duration-150 hover:bg-red-50 disabled:cursor-not-allowed disabled:opacity-50"
                    >
                        <Trash size={13} weight="bold" />
                        <span>{t('remove')}</span>
                    </button>
                </div>
            </div>

            {/* Form Fields */}
            <div className="grid grid-cols-1 gap-3 p-3 sm:grid-cols-2">
                {/* Class Name Field */}
                <div>
                    <label className="mb-1.5 flex items-center gap-1.5 text-caption font-medium text-neutral-600">
                        <BookOpen size={13} className="text-neutral-500" />
                        {t('className')}
                    </label>
                    <MyInput
                        inputType="text"
                        inputPlaceholder={t('classNamePlaceholder')}
                        input={classNameValue || ''}
                        onChangeFunction={(e: React.ChangeEvent<HTMLInputElement>) => {
                            const newValue = e.target.value;
                            onClassNameChange?.(newValue || null);
                        }}
                        disabled={disabled}
                        className="w-full rounded-md border-gray-200 bg-white text-sm transition-all focus-within:ring-2"
                    />
                </div>

                {/* Link URL Field */}
                <div>
                    <label className="mb-1.5 flex items-center gap-1.5 text-caption font-medium text-neutral-600">
                        <Link size={13} className="text-neutral-500" />
                        {t('linkUrl')}
                        <span className="ms-0.5 text-danger-600">*</span>
                    </label>
                    <MyInput
                        inputType="url"
                        inputPlaceholder={t('linkUrlPlaceholder')}
                        input={value || ''}
                        onChangeFunction={(e: React.ChangeEvent<HTMLInputElement>) => {
                            const newValue = e.target.value.trim();
                            onChange(newValue);
                        }}
                        disabled={disabled}
                        className="w-full rounded-md border-gray-200 bg-white text-sm transition-all focus-within:ring-2"
                    />
                </div>
            </div>
        </div>
    );
}
