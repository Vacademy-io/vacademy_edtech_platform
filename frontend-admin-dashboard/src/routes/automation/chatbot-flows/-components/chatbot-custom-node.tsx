import { memo } from 'react';
import { Handle, Position, NodeProps } from 'reactflow';
import { useTranslation } from 'react-i18next';
import { useChatbotFlowStore } from '../-stores/chatbot-flow-store';
import { CRM_LEAD_CHECK_BRANCHES } from '@/types/chatbot-flow/chatbot-flow-types';
import { statusPathLabel, useLeadStatuses } from '@/hooks/use-lead-statuses';
import { Glyph } from '@/components/design-system/glyph';
import { cn } from '@/lib/utils';
import { X } from '@phosphor-icons/react';

interface ChatbotNodeData {
    nodeType: string;
    name: string;
    config: Record<string, unknown>;
    color: string;
    icon: string;
}

interface Branch {
    id: string;
    label: string;
    isDefault?: boolean;
}

function ChatbotCustomNode({ id, data, selected }: NodeProps<ChatbotNodeData>) {
    const { t } = useTranslation('automationChatbotCustomNode');
    const selectNode = useChatbotFlowStore((s) => s.selectNode);
    const removeNode = useChatbotFlowStore((s) => s.removeNode);

    const isCondition = data.nodeType === 'CONDITION';
    const isCrmLeadCheck = data.nodeType === 'CRM_LEAD_CHECK';
    // Branching nodes get one labelled output handle per branch; the handle id is the branchId.
    const hasBranchOutputs = isCondition || isCrmLeadCheck;
    const crmBranchLabels: Record<string, string> = {
        NEW: t('branch.newLead'),
        EXISTING: t('branch.existingLead'),
    };
    const branches: Branch[] = isCondition
        ? (data.config.branches as Branch[]) || []
        : isCrmLeadCheck
          ? CRM_LEAD_CHECK_BRANCHES.map((b) => ({
                id: b.id,
                label: crmBranchLabels[b.id] ?? b.label,
            }))
          : [];

    // Shared, cached query — only SAVE_TO_CRM cards need the status catalog for their summary.
    const { statuses } = useLeadStatuses({ skip: data.nodeType !== 'SAVE_TO_CRM' });
    const saveStatusKey =
        data.nodeType === 'SAVE_TO_CRM' ? (data.config.statusKey as string | null) : null;
    // "Lost › Fees too high" for a sub-status, so the card says which stage it lands in.
    const saveStatus = saveStatusKey
        ? statuses.find((s) => s.status_key === saveStatusKey)
        : undefined;
    const saveStatusLabel = saveStatusKey
        ? saveStatus
            ? statusPathLabel(saveStatus, statuses)
            : saveStatusKey
        : null;

    return (
        <div
            onClick={() => selectNode(id)}
            className={cn(
                'min-w-52 cursor-pointer rounded-lg border bg-white transition-colors',
                selected
                    ? 'border-primary-500 ring-1 ring-inset ring-primary-500'
                    : data.nodeType === 'TRIGGER'
                      ? 'border-primary-300'
                      : 'border-neutral-300'
            )}
        >
            {/* Header */}
            <div
                className="flex items-center justify-between gap-3 px-3 pt-2.5"
            >
                <div className="flex items-center gap-2">
                    <Glyph of={data.icon} className="size-4" />
                    <span className="text-caption capitalize text-neutral-600">
                        {data.nodeType.replaceAll('_', ' ').toLowerCase()}
                    </span>
                </div>
                <button
                    onClick={(e) => {
                        e.stopPropagation();
                        removeNode(id);
                    }}
                    aria-label={t('remove')}
                    title={t('remove')}
                    className="rounded text-neutral-400 transition-colors hover:text-danger-600"
                >
                    <X size={14} />
                </button>
            </div>

            {/* Body */}
            <div className="px-3 pb-2.5 pt-1">
                <p className="truncate text-body font-semibold text-neutral-900">{data.name}</p>
                {data.nodeType === 'SEND_MESSAGE' && (
                    <p className="mt-0.5 truncate text-caption text-neutral-600">
                        {(data.config.messageType as string) === 'text'
                            ? ((data.config.text as string) || t('fallback.textMessage')).substring(0, 40)
                            : (data.config.messageType as string)}
                    </p>
                )}
                {data.nodeType === 'SEND_TEMPLATE' && !!data.config.templateName && (
                    <p className="mt-0.5 truncate text-caption text-neutral-600">
                        {data.config.templateName as string}
                    </p>
                )}
                {data.nodeType === 'DELAY' && (
                    <p className="mt-0.5 text-caption text-neutral-600">
                        {data.config.delayValue as number} {(data.config.delayUnit as string)?.toLowerCase()}
                    </p>
                )}
                {data.nodeType === 'TRIGGER' && (
                    <p className="mt-0.5 text-caption text-neutral-600">
                        {((data.config.keywords as string[]) || []).join(', ') || t('fallback.anyMessage')}
                    </p>
                )}
                {data.nodeType === 'AI_RESPONSE' && (
                    <p className="mt-0.5 text-caption text-neutral-600">
                        {(data.config.modelId as string)?.split('/').pop() || t('fallback.ai')}
                    </p>
                )}
                {data.nodeType === 'ASK_FIELD' && (
                    <p className="mt-0.5 truncate text-caption text-neutral-600">
                        {(data.config.fieldName as string) || t('fallback.noField')}
                    </p>
                )}
                {data.nodeType === 'SAVE_TO_CRM' && (
                    <p className="mt-0.5 truncate text-caption text-neutral-600">
                        {saveStatusLabel
                            ? t('saveToCrm.setsStatus', { status: saveStatusLabel })
                            : t('saveToCrm.keepsStatus')}
                    </p>
                )}
            </div>

            {/* CONDITION / CRM_LEAD_CHECK: Branch output handles with labels */}
            {hasBranchOutputs && branches.length > 0 && (
                <div className="flex justify-around px-2 pb-2 pt-1 border-t border-gray-100">
                    {branches.map((branch, i) => (
                        <div key={branch.id} className="flex flex-col items-center relative" style={{ minWidth: 50 }}>
                            <span className="text-2xs text-gray-500 mb-1 truncate max-w-16">
                                {branch.label || (branch.isDefault ? t('branch.default') : t('branch.numbered', { number: i + 1 }))}
                            </span>
                            <Handle
                                type="source"
                                position={Position.Bottom}
                                id={branch.id}
                                className={cn(
                                    '!relative !inset-auto !size-2.5 !transform-none',
                                    branch.isDefault ? '!bg-neutral-300' : '!bg-neutral-500'
                                )}
                                style={{ position: 'relative' }}
                            />
                        </div>
                    ))}
                </div>
            )}

            {/* Handles — input (top) */}
            {data.nodeType !== 'TRIGGER' && (
                <Handle type="target" position={Position.Top} className="!size-3 !bg-neutral-400" />
            )}

            {/* Single output handle for non-branching nodes */}
            {!hasBranchOutputs && (
                <Handle type="source" position={Position.Bottom} className="!size-3 !bg-neutral-400" />
            )}
        </div>
    );
}

export default memo(ChatbotCustomNode);
