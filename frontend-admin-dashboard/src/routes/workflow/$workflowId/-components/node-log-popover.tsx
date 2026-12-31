import { useTranslation } from 'react-i18next';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { X } from '@phosphor-icons/react';
import { WorkflowExecutionLogDTO } from '@/types/workflow/workflow-types';
import { actionName } from '@/lib/action-names';
import { formatDateTime } from '@/lib/formatters';

interface Props {
    log: WorkflowExecutionLogDTO | null;
    onClose: () => void;
}

const statusColor: Record<string, string> = {
    SUCCESS: 'bg-success-50 text-success-700',
    FAILED: 'bg-danger-50 text-danger-700',
    PARTIAL_SUCCESS: 'bg-warning-50 text-warning-700',
    SKIPPED: 'bg-neutral-100 text-neutral-700',
    RUNNING: 'bg-info-50 text-info-700',
};

export function NodeLogPopover({ log, onClose }: Props) {
    const { t } = useTranslation('workflowNodeLogPopover');
    if (!log) return null;

    return (
        <div className="h-full border rounded-lg bg-white flex flex-col overflow-hidden">
            {/* Header */}
            <div className="flex items-center justify-between px-3 py-2 border-b bg-muted/30">
                <div className="flex items-center gap-2 min-w-0">
                    <Badge variant="outline" className="text-caption capitalize shrink-0">{log.node_type}</Badge>
                    <Badge className={`${statusColor[log.status] ?? ''} text-2xs shrink-0`}>{log.status}</Badge>
                </div>
                <Button title={actionName('close')} variant="ghost" size="sm" onClick={onClose} className="h-6 w-6 p-0 shrink-0">
                    <X size={14} />
                </Button>
            </div>

            {/* Body — scrollable */}
            <div className="flex-1 overflow-y-auto p-3 space-y-3 text-xs">
                {log.execution_time_ms != null && (
                    <div>
                        <span className="text-muted-foreground">{t('duration')}</span>
                        <span className="font-medium">
                            {log.execution_time_ms < 1000
                                ? `${Math.round(log.execution_time_ms)}ms`
                                : `${(log.execution_time_ms / 1000).toFixed(1)}s`}
                        </span>
                    </div>
                )}

                {log.started_at && (
                    <div>
                        <span className="text-muted-foreground">{t('started')}</span>
                        {formatDateTime(log.started_at)}
                    </div>
                )}

                {log.completed_at && (
                    <div>
                        <span className="text-muted-foreground">{t('completed')}</span>
                        {formatDateTime(log.completed_at)}
                    </div>
                )}

                {log.error_message && (
                    <div className="bg-red-50 border border-red-200 rounded p-2 text-red-700">
                        <div className="font-medium mb-1">{t('error')}</div>
                        <div className="break-words">{log.error_message}</div>
                        {log.error_type && (
                            <Badge variant="outline" className="mt-1 text-2xs">{log.error_type}</Badge>
                        )}
                    </div>
                )}

                {log.details && Object.keys(log.details).length > 0 && (
                    <div>
                        <div className="text-muted-foreground font-medium mb-1">{t('details')}</div>
                        <pre className="bg-muted rounded p-2 text-2xs overflow-auto max-h-48 whitespace-pre-wrap break-words">
                            {JSON.stringify(log.details, null, 2)}
                        </pre>
                    </div>
                )}
            </div>
        </div>
    );
}
