import { useTranslation } from 'react-i18next';
import { NODE_TYPE_REGISTRY, ChatbotNodeType } from '@/types/chatbot-flow/chatbot-flow-types';
import { useChatbotFlowStore } from '../-stores/chatbot-flow-store';
import { Glyph } from '@/components/design-system/glyph';

export function NodePalette() {
    const { t } = useTranslation('automationNodePalette');
    const addNode = useChatbotFlowStore((s) => s.addNode);

    return (
        <div className="w-60 shrink-0 overflow-y-auto border-e border-neutral-200 bg-white p-3">
            <h3 className="mb-2 px-2 text-caption font-medium text-neutral-600">
                {t('heading')}
            </h3>
            <div className="space-y-0.5">
                {NODE_TYPE_REGISTRY.map((info) => (
                    <button
                        key={info.type}
                        onClick={() => addNode(info.type as ChatbotNodeType)}
                        className="flex w-full items-start gap-2.5 rounded-lg px-2 py-2 text-start transition-colors hover:bg-neutral-100"
                    >
                        <Glyph of={info.icon} className="mt-px" />
                        <div className="flex-1 min-w-0">
                            <p className="text-body font-medium text-neutral-900">{info.label}</p>
                            <p className="text-caption text-neutral-600">{info.description}</p>
                        </div>
                    </button>
                ))}
            </div>
        </div>
    );
}
