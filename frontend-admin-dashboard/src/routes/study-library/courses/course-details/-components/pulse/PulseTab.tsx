import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import RosterView from './RosterView';
import ContentMapView from './ContentMapView';
import LiveFeedView from './LiveFeedView';
import { Segmented } from '@/components/design-system/segmented';

type PulseView = 'ROSTER' | 'CONTENT_MAP' | 'FEED';

const buildViews = (t: TFunction): { value: PulseView; label: string }[] => [
    { value: 'ROSTER', label: t('roster') },
    { value: 'CONTENT_MAP', label: t('contentMap') },
    { value: 'FEED', label: t('liveFeed') },
];

export default function PulseTab({ packageSessionId }: { packageSessionId: string }) {
    const { t } = useTranslation('studyLibraryPulseTab');
    const batchId = (packageSessionId ?? '').split(',')[0] ?? '';
    const [view, setView] = useState<PulseView>('ROSTER');
    const VIEWS = buildViews(t);

    if (!batchId) {
        return (
            <div className="rounded-md bg-white p-6 text-center text-sm text-neutral-500 shadow-sm">
                {t('selectBatch')}
            </div>
        );
    }

    return (
        <div className="flex flex-col gap-4 p-1">
            {/* View switch */}
            <Segmented
                value={view}
                onChange={setView}
                options={VIEWS.map((v) => ({ value: v.value, label: v.label }))}
            />

            {/* Each view owns its poll (query enabled only while mounted), so only the
                visible view hits the backend. */}
            {view === 'ROSTER' && <RosterView batchId={batchId} />}
            {view === 'CONTENT_MAP' && <ContentMapView batchId={batchId} active />}
            {view === 'FEED' && <LiveFeedView batchId={batchId} active />}
        </div>
    );
}
