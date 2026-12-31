import { useTranslation } from 'react-i18next';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { codeToWords } from '@/lib/formatters';

/** Only an active workflow runs: a draft must never look like one that is live. */
const STATUS: Record<string, { tone: StatusTone; label: string }> = {
    ACTIVE: { tone: 'success', label: 'statusLabels.active' },
    DRAFT: { tone: 'warning', label: 'statusLabels.draft' },
    INACTIVE: { tone: 'neutral', label: 'statusLabels.inactive' },
};

/** Whether a workflow is live, in the list and on its own page. */
export function WorkflowStatusBadge({ status, className }: { status: string; className?: string }) {
    const { t } = useTranslation('workflowListPage');
    const known = STATUS[status?.toUpperCase()];
    return (
        <StatusPill tone={known?.tone ?? 'neutral'} className={className}>
            {known ? t(known.label) : codeToWords(status)}
        </StatusPill>
    );
}
