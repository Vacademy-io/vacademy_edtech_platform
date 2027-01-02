import { memo } from 'react';
import { Handle, Position, NodeProps } from 'reactflow';
import { WORKFLOW_NODE_TYPES } from '@/types/workflow/workflow-types';
import { Warning } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Glyph } from '@/components/design-system/glyph';
import { cn } from '@/lib/utils';

interface WorkflowNodeData {
    name: string;
    nodeType: string;
    config: Record<string, unknown>;
    isStartNode?: boolean;
    isEndNode?: boolean;
}

/**
 * Check if a node has its minimum required config filled. `t` is optional so callers that
 * cannot yet thread a translator (e.g. a component outside this i18n batch) keep compiling
 * against a plain-English fallback — every caller within this batch always passes `t`.
 */
export function getNodeIssues(
    nodeType: string,
    config: Record<string, unknown>,
    t?: TFunction
): string[] {
    const issues: string[] = [];
    const has = (key: string) => {
        const v = config[key];
        return v !== undefined && v !== null && v !== '';
    };
    const tr = (key: string, fallback: string) => (t ? t(key) : fallback);

    switch (nodeType) {
        case 'TRIGGER':
            if (!has('triggerEvent')) issues.push(tr('issues.selectTriggerEvent', 'Select a trigger event'));
            break;
        case 'QUERY':
            if (!has('prebuiltKey')) issues.push(tr('issues.selectQuery', 'Select a query'));
            break;
        case 'SEND_EMAIL':
            if (!has('on')) issues.push(tr('issues.selectRecipientsSource', 'Select a data source for recipients'));
            break;
        case 'SEND_WHATSAPP':
            if (!has('templateName')) issues.push(tr('issues.selectWhatsappTemplate', 'Select a WhatsApp template'));
            if (!has('on')) issues.push(tr('issues.setRecipientsExpression', 'Set recipients expression'));
            break;
        case 'HTTP_REQUEST':
            if (!has('url')) issues.push(tr('issues.enterUrl', 'Enter a URL'));
            break;
        case 'FILTER':
            if (!has('source')) issues.push(tr('issues.setSourceExpression', 'Set source expression'));
            if (!has('condition')) issues.push(tr('issues.setFilterCondition', 'Set filter condition'));
            break;
        case 'AGGREGATE':
            if (!has('source')) issues.push(tr('issues.setSourceExpression', 'Set source expression'));
            break;
        case 'CONDITION':
            if (!has('condition')) issues.push(tr('issues.setConditionExpression', 'Set condition expression'));
            break;
        case 'LOOP':
            if (!has('source')) issues.push(tr('issues.setSourceExpression', 'Set source expression'));
            break;
        case 'DELAY':
            if (!has('delayValue') && !has('delay')) issues.push(tr('issues.setDelayValue', 'Set delay value'));
            break;
        case 'UPDATE_RECORD':
            if (!has('table')) issues.push(tr('issues.selectTable', 'Select a table'));
            break;
        case 'SEND_PUSH_NOTIFICATION':
            if (!has('title')) issues.push(tr('issues.enterNotificationTitle', 'Enter notification title'));
            if (!has('body')) issues.push(tr('issues.enterNotificationBody', 'Enter notification body'));
            break;
        case 'SCHEDULE_TASK':
            if (!has('delayDuration')) issues.push(tr('issues.setDelayDuration', 'Set delay duration'));
            break;
        case 'SET_LEAD_STATUS':
            if (!has('statusKey')) issues.push(tr('issues.selectLeadStatus', 'Select a lead status'));
            break;
        case 'SET_LEAD_TIER':
            if (!has('tierKey')) issues.push(tr('issues.selectLeadTier', 'Select a lead tier'));
            break;
        // MERGE, ACTION, TRANSFORM, ROUTER — no strict required fields
        default:
            break;
    }
    return issues;
}

function WorkflowCustomNodeInner({ data, selected }: NodeProps<WorkflowNodeData>) {
    const { t } = useTranslation('workflowCustomNode');
    const nodeMeta = WORKFLOW_NODE_TYPES.find((n) => n.type === data.nodeType);
    const issues = getNodeIssues(data.nodeType, data.config ?? {}, t);
    const isIncomplete = issues.length > 0;

    return (
        <div
            className={cn(
                'min-w-52 rounded-lg border bg-white px-4 py-3 shadow-sm transition-colors',
                selected
                    ? 'border-primary-500 ring-1 ring-inset ring-primary-500'
                    : isIncomplete
                      ? 'border-warning-400'
                      : data.isStartNode
                        ? 'border-primary-300'
                        : 'border-neutral-300'
            )}
        >
            <Handle type="target" position={Position.Top} className="!size-3 !bg-neutral-400" />

            <div className="flex items-start gap-2.5">
                <Glyph of={nodeMeta?.icon} className="mt-px" />
                <div className="min-w-0">
                    <p className="max-w-44 truncate text-body font-semibold text-neutral-900">
                        {data.name}
                    </p>
                    <p className="text-caption text-neutral-600">
                        {nodeMeta?.label ?? data.nodeType}
                        {data.isStartNode && ` · ${t('start')}`}
                    </p>
                </div>
            </div>

            {isIncomplete && (
                <p className="mt-2 flex items-center gap-1 text-caption text-warning-700">
                    <Warning size={14} className="shrink-0" />
                    {t('issueCount', { count: issues.length })}
                </p>
            )}

            <Handle type="source" position={Position.Bottom} className="!size-3 !bg-neutral-400" />
        </div>
    );
}

export const WorkflowCustomNode = memo(WorkflowCustomNodeInner);
