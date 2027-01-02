import { useTranslation } from 'react-i18next';
import { WORKFLOW_NODE_TYPES } from '@/types/workflow/workflow-types';
import { Glyph } from '@/components/design-system/glyph';

interface Props {
    currentNodeType: string;
    onAddNode: (nodeType: string) => void;
}

const SUGGESTIONS: Record<string, string[]> = {
    TRIGGER: ['QUERY', 'HTTP_REQUEST'],
    QUERY: ['TRANSFORM', 'FILTER', 'LOOP', 'CONDITION'],
    TRANSFORM: ['SEND_EMAIL', 'SEND_WHATSAPP', 'CONDITION'],
    FILTER: ['SEND_EMAIL', 'SEND_WHATSAPP', 'AGGREGATE', 'LOOP'],
    AGGREGATE: ['CONDITION', 'SEND_EMAIL', 'UPDATE_RECORD'],
    CONDITION: ['SEND_EMAIL', 'SEND_WHATSAPP', 'UPDATE_RECORD', 'DELAY'],
    LOOP: ['SEND_EMAIL', 'SEND_WHATSAPP', 'HTTP_REQUEST'],
    DELAY: ['SEND_EMAIL', 'SEND_WHATSAPP', 'QUERY'],
    SEND_EMAIL: ['UPDATE_RECORD', 'DELAY', 'SCHEDULE_TASK'],
    SEND_WHATSAPP: ['UPDATE_RECORD', 'DELAY', 'SCHEDULE_TASK'],
    HTTP_REQUEST: ['CONDITION', 'TRANSFORM', 'UPDATE_RECORD'],
    MERGE: ['SEND_EMAIL', 'UPDATE_RECORD', 'CONDITION'],
    UPDATE_RECORD: ['SEND_EMAIL', 'SEND_WHATSAPP'],
    SCHEDULE_TASK: [],
    SEND_PUSH_NOTIFICATION: ['UPDATE_RECORD', 'DELAY'],
};

export function NodeSuggestions({ currentNodeType, onAddNode }: Props) {
    const { t } = useTranslation('workflowNodeSuggestions');
    const suggested = SUGGESTIONS[currentNodeType];
    if (!suggested || suggested.length === 0) return null;

    return (
        <div className="flex items-center gap-2 rounded-lg bg-neutral-50 px-3 py-2">
            <span className="shrink-0 text-caption text-neutral-600">{t('next')}</span>
            <div className="flex flex-wrap gap-1">
                {suggested.map((type) => {
                    const meta = WORKFLOW_NODE_TYPES.find((t) => t.type === type);
                    return (
                        <button
                            key={type}
                            onClick={() => onAddNode(type)}
                            className="inline-flex items-center gap-1.5 rounded-md border border-neutral-200 bg-white px-2 py-0.5 text-caption text-neutral-800 transition-colors hover:border-neutral-300 hover:bg-neutral-50"
                        >
                            <Glyph of={meta?.icon} className="size-3.5" />
                            <span>{meta?.label ?? type}</span>
                        </button>
                    );
                })}
            </div>
        </div>
    );
}
