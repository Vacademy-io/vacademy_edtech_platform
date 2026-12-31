import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Badge } from '@/components/ui/badge';
import { WorkflowExecutionLogDTO } from '@/types/workflow/workflow-types';
import { CaretDown, CaretRight, Warning, CheckCircle, XCircle, SkipForward, Spinner } from '@phosphor-icons/react';
import { formatDateTime } from '@/lib/formatters';

interface Props {
    log: WorkflowExecutionLogDTO;
}

const buildStatusConfig = (
    t: TFunction
): Record<string, { color: string; icon: React.ReactNode; label: string }> => ({
    SUCCESS: { color: 'bg-success-50 text-success-700', icon: <CheckCircle size={14} className="text-green-600" />, label: t('status.SUCCESS') },
    FAILED: { color: 'bg-danger-50 text-danger-700', icon: <XCircle size={14} className="text-red-600" />, label: t('status.FAILED') },
    PARTIAL_SUCCESS: { color: 'bg-warning-50 text-warning-700', icon: <Warning size={14} className="text-yellow-600" />, label: t('status.PARTIAL_SUCCESS') },
    SKIPPED: { color: 'bg-neutral-100 text-neutral-700', icon: <SkipForward size={14} className="text-gray-500" />, label: t('status.SKIPPED') },
    RUNNING: { color: 'bg-info-50 text-info-700', icon: <Spinner size={14} className="text-primary-500 animate-spin" />, label: t('status.RUNNING') },
});

export function ExecutionNodeLogCard({ log }: Props) {
    const { t } = useTranslation('workflowExecutionNodeLogCard');
    const [expanded, setExpanded] = useState(false);
    const statusConfig = buildStatusConfig(t);
    const config = (statusConfig[log.status] ?? statusConfig['RUNNING'])!;

    const formatDuration = (ms: number | null) => {
        if (!ms) return '-';
        if (ms < 1000) return `${Math.round(ms)}ms`;
        if (ms < 60000) return `${(ms / 1000).toFixed(1)}s`;
        return `${(ms / 60000).toFixed(1)}m`;
    };

    return (
        <div className="border rounded-lg overflow-hidden">
            <button
                onClick={() => setExpanded(!expanded)}
                className="w-full flex items-center gap-3 px-4 py-3 hover:bg-muted/50 transition-colors text-start"
            >
                {expanded ? <CaretDown size={14} /> : <CaretRight size={14} />}
                {config.icon}
                <Badge variant="outline" className="text-caption capitalize">
                    {log.node_type}
                </Badge>
                <Badge className={`${config.color} text-2xs`}>{config.label}</Badge>
                <span className="flex-1 text-sm truncate text-muted-foreground">
                    {log.node_template_id?.slice(0, 8)}...
                </span>
                <span className="text-xs text-muted-foreground">
                    {formatDuration(log.execution_time_ms)}
                </span>
            </button>

            {expanded && (
                <div className="px-4 pb-4 pt-1 border-t bg-muted/20 space-y-2">
                    {log.error_message && (
                        <div className="bg-red-50 border border-red-200 rounded p-2 text-xs text-red-700">
                            <span className="font-medium">{t('error')}</span>
                            {log.error_message}
                            {log.error_type && (
                                <Badge variant="outline" className="ms-2 text-2xs">
                                    {log.error_type}
                                </Badge>
                            )}
                        </div>
                    )}
                    {log.details && (
                        <div className="bg-muted rounded p-2">
                            <div className="text-2xs font-medium text-muted-foreground mb-1">{t('details')}</div>
                            <pre className="text-xs overflow-auto max-h-48 whitespace-pre-wrap">
                                {JSON.stringify(log.details, null, 2)}
                            </pre>
                        </div>
                    )}
                    <div className="flex gap-4 text-2xs text-muted-foreground">
                        {log.started_at && <span>{t('started')}{formatDateTime(log.started_at)}</span>}
                        {log.completed_at && <span>{t('completed')}{formatDateTime(log.completed_at)}</span>}
                    </div>
                </div>
            )}
        </div>
    );
}
