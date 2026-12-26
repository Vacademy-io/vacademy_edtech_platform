import type { AiClassSetup } from '../../-services/ai-class';
import { picksFromSetup } from '../../-utils/ai-class';
import { useAiClassText } from './useAiClassText';

/** What a saved class does, in order, and who runs it with the AI teacher. */
export function AiClassSummary({ setup }: { setup: AiClassSetup }) {
    const { t } = useAiClassText();
    const agenda = picksFromSetup(setup).lessons;
    const assistants = setup.assistants?.length ?? 0;
    return (
        <>
            <ol className="flex list-decimal flex-col gap-1 ps-5 text-body text-neutral-700">
                {agenda.map((entry) => (
                    <li key={entry.slideId}>
                        <span className="text-neutral-500">
                            {t(`form.kind.${entry.kind ?? 'lesson'}`)}:
                        </span>{' '}
                        {entry.title || t('form.untitled')}
                    </li>
                ))}
            </ol>
            {assistants > 0 ? (
                <p className="text-body text-neutral-600">
                    {t('assistants.count', { count: assistants })}
                    {setup.lead === 'person'
                        ? ` ${t('assistants.lead.summary')}`
                        : setup.wait_for_assistant
                          ? ` ${t('assistants.waits')}`
                          : null}
                </p>
            ) : null}
        </>
    );
}
