import { useState } from 'react';
import BatchFilter, { ALL_BATCHES } from './BatchFilter';
import OverviewView from './OverviewView';
import ContentMapView from './ContentMapView';
import LiveClassesView from './LiveClassesView';
import AssessmentsView from './AssessmentsView';
import FeedView from './FeedView';
import { PageHeader } from '@/components/design-system/page-header';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { EmptyState } from '@/components/design-system/empty-state';

type PulseView = 'OVERVIEW' | 'CONTENT' | 'CLASSES' | 'ASSESSMENTS' | 'FEED';

const VIEWS: { value: PulseView; label: string }[] = [
    { value: 'OVERVIEW', label: 'Overview' },
    { value: 'CONTENT', label: 'Content' },
    { value: 'CLASSES', label: 'Live Classes' },
    { value: 'ASSESSMENTS', label: 'Assessments' },
    { value: 'FEED', label: 'Live Feed' },
];

export default function InstitutePulseTab({ instituteId }: { instituteId: string }) {
    const [view, setView] = useState<PulseView>('OVERVIEW');

    // Batch scope is page-level and applied SERVER-side. Filtering the response on the client
    // would be wrong now that every rail is paginated: page 0 holds 10 institute-wide rows, so a
    // client filter could show nothing while matching rows sit on page 3 — and the totals are
    // server-computed institute-wide aggregates the UI cannot recompute from a page.
    const [batch, setBatch] = useState<string>(ALL_BATCHES);
    const scope = batch === ALL_BATCHES ? '' : batch;

    if (!instituteId) {
        return <EmptyState title="No institute selected" />;
    }

    return (
        <div className="flex flex-col gap-4">
            <PageHeader
                title="Institute Pulse"
                description="What is happening across the institute right now: learners in content, classes on air and assessments in progress."
                actions={<BatchFilter value={batch} onChange={setBatch} />}
            />
            <Tabs value={view} onValueChange={(next) => setView(next as PulseView)}>
                <TabsList variant="line">
                    {VIEWS.map((v) => (
                        <TabsTrigger key={v.value} value={v.value}>
                            {v.label}
                        </TabsTrigger>
                    ))}
                </TabsList>
            </Tabs>

            {/* Each view owns its own poll and is enabled only while mounted, so only the visible
                rail hits the backend. Overview is the exception: it deliberately subscribes to
                three rails at once for the KPI strip, and degrades per-rail if one fails. */}
            {view === 'OVERVIEW' && <OverviewView instituteId={instituteId} scope={scope} />}
            {view === 'CONTENT' && <ContentMapView instituteId={instituteId} scope={scope} />}
            {view === 'CLASSES' && <LiveClassesView instituteId={instituteId} scope={scope} />}
            {view === 'ASSESSMENTS' && <AssessmentsView instituteId={instituteId} scope={scope} />}
            {view === 'FEED' && <FeedView instituteId={instituteId} scope={scope} />}
        </div>
    );
}
