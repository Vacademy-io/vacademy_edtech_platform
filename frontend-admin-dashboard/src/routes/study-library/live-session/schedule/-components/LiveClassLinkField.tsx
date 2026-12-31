import { useState } from 'react';
import { MyInput } from '@/components/design-system/input';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { useTranslation } from 'react-i18next';
import { ChoiceCard } from '@/components/design-system/choice-card';

type RecurrenceScope = 'ONLY_THIS' | 'ALL_FUTURE' | 'CURRENT_DAY_ALL_SESSIONS' | 'ALL_FUTURE_ALL_SESSIONS';

interface LiveClassLinkFieldProps {
    value: string;
    onChange: (value: string) => void;
    onApplyWithScope: (scope: RecurrenceScope) => void;
    isEdit: boolean;
    dayName?: string;
}

export const LiveClassLinkField = ({ value, onChange, onApplyWithScope, isEdit, dayName }: LiveClassLinkFieldProps) => {
    const { t } = useTranslation('studyLibraryLiveClassLinkField');
    const [isDialogOpen, setIsDialogOpen] = useState(false);
    const [selectedScope, setSelectedScope] = useState<RecurrenceScope | null>(null);
    const resolvedDayName = dayName ?? t('defaultDayName');

    const handleApplyClick = () => {
        setIsDialogOpen(true);
    };

    const handleConfirm = () => {
        if (selectedScope) {
            onApplyWithScope(selectedScope);
            setIsDialogOpen(false);
        }
    };

    return (
        <div className="flex items-start gap-2">
            <div className="flex-1 space-y-1">
                <MyInput
                    inputType="text"
                    inputPlaceholder={t('urlInputPlaceholder')}
                    input={value}
                    onChangeFunction={(e) => onChange(e.target.value)}
                    className="w-full"
                />
            </div>
            {isEdit && (
                <MyButton
                    type="button"
                    buttonType="primary"
                    onClick={handleApplyClick}
                >
                    {t('actions.apply')}
                </MyButton>
            )}

            <MyDialog
                open={isDialogOpen}
                onOpenChange={setIsDialogOpen}
                heading={t('dialog.heading')}
                className="w-[600px]"
            >
                <div className="space-y-6">
                    <div
                        role="radiogroup"
                        aria-label={t('dialog.heading')}
                        className="grid grid-cols-1 gap-3 sm:grid-cols-2"
                    >
                        <ChoiceCard
                            role="radio"
                            title={t('options.onlyThis.title')}
                            description={t('options.onlyThis.description')}
                            selected={selectedScope === 'ONLY_THIS'}
                            onSelect={() => setSelectedScope('ONLY_THIS')}
                        >
                            <span className="mt-1.5 block text-caption text-neutral-500">
                                {t('options.onlyThis.example', { dayName: resolvedDayName })}
                            </span>
                        </ChoiceCard>
                        <ChoiceCard
                            role="radio"
                            title={t('options.currentDayAllSessions.title', { dayName: resolvedDayName })}
                            description={t('options.currentDayAllSessions.description', { dayName: resolvedDayName })}
                            selected={selectedScope === 'CURRENT_DAY_ALL_SESSIONS'}
                            onSelect={() => setSelectedScope('CURRENT_DAY_ALL_SESSIONS')}
                        >
                            <span className="mt-1.5 block text-caption text-neutral-500">
                                {t('options.currentDayAllSessions.example', { dayName: resolvedDayName })}
                            </span>
                        </ChoiceCard>
                        <ChoiceCard
                            role="radio"
                            title={t('options.allFuture.title')}
                            description={t('options.allFuture.description')}
                            selected={selectedScope === 'ALL_FUTURE'}
                            onSelect={() => setSelectedScope('ALL_FUTURE')}
                        >
                            <span className="mt-1.5 block text-caption text-neutral-500">
                                {t('options.allFuture.example', { dayName: resolvedDayName })}
                            </span>
                        </ChoiceCard>
                        <ChoiceCard
                            role="radio"
                            title={t('options.allFutureAllSessions.title', { dayName: resolvedDayName })}
                            description={t('options.allFutureAllSessions.description', { dayName: resolvedDayName })}
                            selected={selectedScope === 'ALL_FUTURE_ALL_SESSIONS'}
                            onSelect={() => setSelectedScope('ALL_FUTURE_ALL_SESSIONS')}
                        >
                            <span className="mt-1.5 block text-caption text-neutral-500">
                                {t('options.allFutureAllSessions.example', { dayName: resolvedDayName })}
                            </span>
                        </ChoiceCard>
                    </div>

                    <div className="flex justify-end gap-3 border-t border-neutral-100 pt-4">
                        <MyButton
                            buttonType="secondary"
                            onClick={() => setIsDialogOpen(false)}
                        >
                            {t('actions.cancel')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            onClick={handleConfirm}
                            disable={!selectedScope}
                        >
                            {t('actions.confirmAndApply')}
                        </MyButton>
                    </div>
                </div>
            </MyDialog>
        </div>
    );
};
