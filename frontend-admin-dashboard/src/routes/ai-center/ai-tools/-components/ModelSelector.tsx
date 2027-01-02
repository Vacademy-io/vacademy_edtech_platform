import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { CaretDown, Check, Info } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { useAIModels } from '../../-hooks/useAIModels';
import { ModelInfo } from '../../-types/ai-models';
import { Skeleton } from '@/components/ui/skeleton';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';
import { ScrollArea as UIScrollArea } from '@/components/ui/scroll-area';

const POPOVER_WIDTH = 'w-[--radix-popover-trigger-width]'; // design-lint-ignore: radix css var, not a spacing token

interface ModelSelectorProps {
    value?: string;
    onChange: (model: string) => void;
    showAdvanced?: boolean;
    disabled?: boolean;
    className?: string;
    label?: string;
}

/**
 * Model Selector Component
 * A premium-looking dropdown for selecting AI models
 */
export const ModelSelector = ({
    value,
    onChange,
    showAdvanced = false,
    disabled = false,
    className,
    label,
}: ModelSelectorProps) => {
    const { t } = useTranslation('aiCenterModelSelector');
    const [open, setOpen] = useState(false);
    const { availableModels, defaultModel, defaultModelId, isLoading, isError } = useAIModels();
    const displayLabel = label ?? t('aiModelLabel');

    // Use default if no value selected
    const selectedModelId = value || defaultModelId || '';
    const selectedModel = availableModels.find((m) => m.id === selectedModelId) || defaultModel;

    const handleSelect = (model: ModelInfo) => {
        onChange(model.id);
        setOpen(false);
    };

    // "Use default" clears the pick rather than pinning today's default id: the request
    // then carries no model and the backend resolves the feature's use-case default, so a
    // later default change (e.g. by a super admin) applies. Callers drop an empty value.
    const handleUseDefault = () => {
        onChange('');
        setOpen(false);
    };

    if (isLoading) {
        return (
            <div className={cn('flex flex-col gap-2', className)}>
                <span className="text-sm font-medium text-gray-700">{displayLabel}</span>
                <Skeleton className="h-10 w-full rounded-lg" />
            </div>
        );
    }

    if (isError) {
        return (
            <div className={cn('flex flex-col gap-2', className)}>
                <span className="text-sm font-medium text-gray-700">{displayLabel}</span>
                <div className="flex h-10 items-center gap-2 rounded-lg border border-red-200 bg-red-50 px-3 text-sm text-red-600">
                    <Info size={16} />
                    <span>{t('unableToLoadModels')}</span>
                </div>
            </div>
        );
    }

    return (
        <div className={cn('flex flex-col gap-2', className)}>
            <div className="flex items-center gap-2">
                <span className="text-sm font-medium text-gray-700">{displayLabel}</span>
                <TooltipProvider>
                    <Tooltip>
                        <TooltipTrigger asChild>
                            <Info
                                size={14}
                                className="cursor-help text-gray-400 transition-colors hover:text-gray-600"
                            />
                        </TooltipTrigger>
                        <TooltipContent side="right" className="max-w-64">
                            <p className="text-xs">{t('tooltipDescription')}</p>
                        </TooltipContent>
                    </Tooltip>
                </TooltipProvider>
            </div>

            <Popover open={open} onOpenChange={setOpen}>
                <PopoverTrigger asChild>
                    <button
                        type="button"
                        disabled={disabled}
                        className={cn(
                            'group flex h-11 w-full items-center justify-between gap-3 rounded-xl border border-gray-200 bg-white px-4 transition-all duration-200',
                            'hover:border-primary-300',
                            'focus:border-primary-400 focus:outline-none focus:ring-2 focus:ring-primary-100',
                            disabled && 'cursor-not-allowed opacity-50',
                            open && 'border-primary-500 ring-1 ring-inset ring-primary-500'
                        )}
                    >
                        <div className="flex items-center gap-3">
                            <AiMark size={20} className="shrink-0 text-neutral-500" />
                            <div className="flex flex-col items-start">
                                <span className="text-sm font-medium text-gray-800">
                                    {selectedModel?.name || t('selectModel')}
                                </span>
                                {selectedModel && (
                                    <span className="text-xs text-gray-500">
                                        {selectedModel.description}
                                    </span>
                                )}
                            </div>
                        </div>
                        <CaretDown
                            size={16}
                            className={cn(
                                'text-gray-400 transition-transform duration-200',
                                open && 'rotate-180'
                            )}
                        />
                    </button>
                </PopoverTrigger>

                <PopoverContent
                    className={`${POPOVER_WIDTH} min-w-80 rounded-xl border border-gray-200 bg-white p-2 shadow-lg`}
                    align="start"
                    sideOffset={8}
                >
                    {/* Default Model Option */}
                    {defaultModel && (
                        <>
                            <button
                                type="button"
                                onClick={handleUseDefault}
                                className={cn(
                                    'group flex w-full items-center gap-3 rounded-lg p-3 text-left transition-all',
                                    'hover:bg-primary-50',
                                    selectedModelId === defaultModelId && 'bg-primary-50'
                                )}
                            >
                                <AiMark className="size-5 shrink-0 text-neutral-500" />
                                <div className="flex flex-1 flex-col">
                                    <span className="text-sm font-semibold text-gray-800">
                                        {t('defaultRecommended')}
                                    </span>
                                    <span className="text-xs text-gray-500">
                                        {t('defaultModelSummary', {
                                            name: defaultModel.name,
                                            description: defaultModel.description,
                                        })}
                                    </span>
                                </div>
                                {selectedModelId === defaultModelId && (
                                    <Check
                                        size={18}
                                        className="shrink-0 text-primary-600"
                                        aria-hidden
                                    />
                                )}
                            </button>
                            <div className="my-2 border-t border-gray-100" />
                        </>
                    )}
                    {/* Available Models */}
                    {showAdvanced && (
                        <div className="mb-2 px-3 pt-1">
                            <span className="text-caption font-medium text-neutral-500">
                                {t('availableModels')}
                            </span>
                        </div>
                    )}
                    <UIScrollArea className="flex h-72 flex-col gap-1">
                        <div className="flex flex-col gap-1 pr-3">
                            {availableModels
                                .filter((model) => showAdvanced || model.id !== defaultModelId)
                                .map((model) => (
                                    <button
                                        key={model.id}
                                        type="button"
                                        onClick={() => handleSelect(model)}
                                        className={cn(
                                            'group flex w-full items-center gap-3 rounded-lg p-3 text-left transition-all',
                                            'hover:bg-gray-50',
                                            selectedModelId === model.id &&
                                                model.id !== defaultModelId &&
                                                'bg-primary-50'
                                        )}
                                    >
                                        <AiMark
                                            size={20}
                                            className={cn(
                                                'shrink-0',
                                                selectedModelId === model.id
                                                    ? 'text-neutral-500'
                                                    : 'text-neutral-500'
                                            )}
                                        />
                                        <div className="flex flex-1 flex-col">
                                            <span className="text-sm font-medium text-gray-800">
                                                {model.name}
                                            </span>
                                            <span className="text-xs text-gray-500">
                                                {model.description}
                                            </span>
                                        </div>
                                        {selectedModelId === model.id && (
                                            <Check
                                                size={18}
                                                className="shrink-0 text-primary-600"
                                                aria-hidden
                                            />
                                        )}
                                    </button>
                                ))}
                        </div>
                    </UIScrollArea>
                    {/* Footer Info */}
                    <div className="mt-2 border-t border-gray-100 pt-2">
                        <p className="px-3 text-xs text-neutral-500">{t('footerNote')}</p>
                    </div>
                </PopoverContent>
            </Popover>
        </div>
    );
};

export default ModelSelector;
