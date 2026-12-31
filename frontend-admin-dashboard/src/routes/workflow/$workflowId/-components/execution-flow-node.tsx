import { memo } from 'react';
import { Handle, Position, NodeProps } from 'reactflow';
import { Badge } from '@/components/ui/badge';
import { CheckCircle, XCircle, Warning, SkipForward, Spinner } from '@phosphor-icons/react';

interface ExecutionFlowNodeData {
    name: string;
    nodeType: string;
    executionStatus?: 'RUNNING' | 'SUCCESS' | 'PARTIAL_SUCCESS' | 'FAILED' | 'SKIPPED' | null;
    executionTimeMs?: number | null;
    hasError?: boolean;
}

const statusStyles: Record<string, { ring: string; bg: string; icon: React.ReactNode }> = {
    SUCCESS: {
        ring: 'ring-2 ring-green-500',
        bg: 'bg-green-50',
        icon: <CheckCircle size={18} weight="fill" className="text-green-600" />,
    },
    FAILED: {
        ring: 'ring-2 ring-red-500',
        bg: 'bg-red-50',
        icon: <XCircle size={18} weight="fill" className="text-red-600" />,
    },
    PARTIAL_SUCCESS: {
        ring: 'ring-2 ring-yellow-500',
        bg: 'bg-yellow-50',
        icon: <Warning size={18} weight="fill" className="text-yellow-600" />,
    },
    SKIPPED: {
        ring: 'ring-2 ring-gray-400',
        bg: 'bg-gray-50',
        icon: <SkipForward size={18} weight="fill" className="text-gray-500" />,
    },
    RUNNING: {
        ring: 'ring-2 ring-primary-300 animate-pulse',
        bg: 'bg-info-50',
        icon: <Spinner size={18} className="text-primary-500 animate-spin" />,
    },
};

const nodeTypeColors: Record<string, string> = {
    TRIGGER: 'border-neutral-300',
    QUERY: 'border-neutral-300',
    TRANSFORM: 'border-neutral-300',
    ACTION: 'border-neutral-300',
    SEND_EMAIL: 'border-neutral-300',
    SEND_WHATSAPP: 'border-neutral-300',
    HTTP_REQUEST: 'border-neutral-300',
    DELAY: 'border-neutral-300',
    FILTER: 'border-neutral-300',
    AGGREGATE: 'border-neutral-300',
    CONDITION: 'border-neutral-300',
    LOOP: 'border-neutral-300',
};

function ExecutionFlowNodeInner({ data }: NodeProps<ExecutionFlowNodeData>) {
    const status = data.executionStatus;
    const statusStyle = status ? statusStyles[status] : null;
    const borderColor = nodeTypeColors[data.nodeType] ?? 'border-gray-400';

    const formatDuration = (ms: number | null | undefined) => {
        if (!ms) return null;
        if (ms < 1000) return `${Math.round(ms)}ms`;
        if (ms < 60000) return `${(ms / 1000).toFixed(1)}s`;
        return `${(ms / 60000).toFixed(1)}m`;
    };

    return (
        <div
            className={`rounded-lg border-2 ${borderColor} ${statusStyle?.bg ?? 'bg-white'} ${statusStyle?.ring ?? ''} min-w-[180px] px-3 py-2.5 shadow-sm transition-all cursor-pointer`}
        >
            <Handle type="target" position={Position.Top} className="!bg-gray-400 !w-3 !h-3" />

            <div className="flex items-center gap-2 mb-1">
                {statusStyle?.icon}
                <span className="font-semibold text-xs truncate max-w-[140px]">{data.name}</span>
            </div>

            <div className="flex items-center gap-1.5">
                <Badge variant="outline" className="text-caption px-1.5 py-0 capitalize">
                    {data.nodeType}
                </Badge>
                {data.executionTimeMs != null && (
                    <span className="text-2xs text-muted-foreground">
                        {formatDuration(data.executionTimeMs)}
                    </span>
                )}
            </div>

            <Handle type="source" position={Position.Bottom} className="!bg-gray-400 !w-3 !h-3" />
        </div>
    );
}

export const ExecutionFlowNode = memo(ExecutionFlowNodeInner);
