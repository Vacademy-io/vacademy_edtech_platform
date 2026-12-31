import { useTranslation } from 'react-i18next';
import { BulkScheduleGrid } from './BulkScheduleGrid';
import { PageHeader } from '@/components/design-system/page-header';

/**
 * Standalone Bulk Schedule page. Lives at
 * `/study-library/live-session/schedule/bulk` so admins have a clear,
 * separately-bookmarkable URL distinct from the single-class flow at
 * `/schedule/step1`.
 */
export default function ScheduleBulkPage() {
    const { t } = useTranslation('studyLibraryScheduleBulkPage');
    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title={t('title')}
                description={
                    <>
                        {t('description')} {t('recurringNote')}
                    </>
                }
            />
            <BulkScheduleGrid />
        </div>
    );
}
