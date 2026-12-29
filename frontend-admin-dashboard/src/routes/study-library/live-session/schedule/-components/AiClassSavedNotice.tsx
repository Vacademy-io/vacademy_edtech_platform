import { Robot } from '@phosphor-icons/react';
import { Skeleton } from '@/components/ui/skeleton';
import { LoadProblem, WarningNote } from '../../-components/ai-class/AiClassBits';
import { AiClassSummary } from '../../-components/ai-class/AiClassSummary';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import { useAiClassSetup } from '../../-services/ai-class';
import {
    isBareMeetingClass,
    isBesideTeacher,
    picksFromSetup,
    refusalSentence,
} from '../../-utils/ai-class';

/** Step 2, AI class only: what was saved, what it will cost, and whether it can start. */
export function AiClassSavedNotice({ liveSessionId }: { liveSessionId: string }) {
    const { t, minutes, credits, language } = useAiClassText();
    const { data: setup, isPending, error, refetch } = useAiClassSetup(liveSessionId);

    if (isPending) return <Skeleton className="h-24 w-full" />;
    if (error) {
        return (
            <LoadProblem
                text={refusalSentence(error) ?? t('form.setupFailed')}
                onRetry={() => void refetch()}
            />
        );
    }
    if (setup && isBareMeetingClass(setup)) {
        return (
            <div className="rounded-lg border border-neutral-200 p-4">
                <p className="text-body font-semibold text-neutral-700">{t('saved.title')}</p>
                <p className="text-body text-neutral-600">{t('meeting.bare')}</p>
            </div>
        );
    }
    const estimate = setup?.estimate;
    if (!setup || !estimate) return <WarningNote>{t('saved.notReady')}</WarningNote>;

    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
            <div className="flex items-start gap-3">
                <span className="flex size-8 shrink-0 items-center justify-center rounded-md bg-primary-50 text-primary-500">
                    <Robot size={18} />
                </span>
                <div className="min-w-0">
                    <p className="text-body font-semibold text-neutral-700">{t('saved.title')}</p>
                    <p className="text-body text-neutral-600">
                        {t('saved.does', {
                            count: picksFromSetup(setup).lessons.length,
                            language: language(setup.language),
                        })}
                    </p>
                    <AiClassSummary setup={setup} />
                    <p className="text-body text-neutral-600">
                        {t('estimate.about', {
                            minutes: minutes(estimate.minutes),
                            credits: credits(estimate.credits),
                        })}
                        {'. '}
                        {estimate.balance === null
                            ? null
                            : t('saved.balance', { credits: credits(estimate.balance) })}
                    </p>
                    <p className="text-caption text-neutral-500">
                        {t(isBesideTeacher(setup) ? 'meeting.charge' : 'estimate.charge')}
                    </p>
                </div>
            </div>
            {estimate.enough ? null : <WarningNote>{t('saved.notEnough')}</WarningNote>}
        </div>
    );
}
