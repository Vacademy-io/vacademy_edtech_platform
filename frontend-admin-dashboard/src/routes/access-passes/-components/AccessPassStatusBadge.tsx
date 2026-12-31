import { useTranslation } from 'react-i18next';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import type { AccessPassStatus } from '@/services/access-pass';

const TONE: Record<AccessPassStatus, StatusTone> = {
    DRAFT: 'neutral',
    ACTIVE: 'success',
    ARCHIVED: 'neutral',
    DELETED: 'danger',
};

export function AccessPassStatusBadge({ status }: { status: AccessPassStatus }) {
    const { t } = useTranslation('manageAccessPasses');
    const label: Record<AccessPassStatus, string> = {
        DRAFT: t('status.draft', 'Draft'),
        ACTIVE: t('status.active', 'Selling'),
        ARCHIVED: t('status.archived', 'Not selling'),
        DELETED: t('status.deleted', 'Deleted'),
    };
    return <StatusPill tone={TONE[status]}>{label[status] ?? status}</StatusPill>;
}
