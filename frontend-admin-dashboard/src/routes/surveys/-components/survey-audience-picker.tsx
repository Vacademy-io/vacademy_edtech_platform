import { Suspense, useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useForm } from 'react-hook-form';
import { Stack, User } from '@phosphor-icons/react';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Skeleton } from '@/components/ui/skeleton';
import { Step3BatchList } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-components/AddingParticipantsTab';
import { StudentListTab } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-components/StudentListTab';
import {
    getAllSessions,
    transformBatchData,
} from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-utils/helper';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import type { DraftSurvey } from '../-utils/survey-draft';

interface Props {
    draft: DraftSurvey;
    onChange: (patch: Partial<DraftSurvey>) => void;
}

const sameIds = (a: string[], b: string[]) =>
    a.length === b.length && [...a].sort().join('|') === [...b].sort().join('|');

/**
 * Which learners get the survey: whole batches, or students one by one, chosen the way an
 * assessment's participants are. Both lists count; a learner on either one can fill it.
 */
export function SurveyAudiencePicker({ draft, onChange }: Props) {
    const { t } = useTranslation('survey');
    const { instituteDetails } = useInstituteDetailsStore();
    const [tab, setTab] = useState(
        draft.targetUserIds.length > 0 && draft.targetPackageSessionIds.length === 0
            ? 'individual'
            : 'batch'
    );

    if (!instituteDetails?.batches_for_sessions) return <Skeleton className="h-40 w-full" />;

    return (
        <div className="flex flex-col gap-3">
            <p className="text-caption text-neutral-500">
                {t('settings.audience.chosen', {
                    batches: draft.targetPackageSessionIds.length,
                    students: draft.targetUserIds.length,
                })}
            </p>
            <Tabs value={tab} onValueChange={setTab}>
                <TabsList>
                    <TabsTrigger value="batch">
                        <Stack className="me-1 size-4" />
                        {t('settings.audience.selectBatch')}
                    </TabsTrigger>
                    <TabsTrigger value="individual">
                        <User className="me-1 size-4" />
                        {t('settings.audience.selectIndividually')}
                    </TabsTrigger>
                </TabsList>
                <TabsContent value="batch" className="mt-4">
                    <BatchGrid draft={draft} onChange={onChange} />
                </TabsContent>
                <TabsContent value="individual" className="mt-4">
                    <Suspense fallback={<Skeleton className="h-64 w-full" />}>
                        <StudentListTab
                            selection={{
                                ids: draft.targetUserIds,
                                onChange: (ids) => onChange({ targetUserIds: ids }),
                            }}
                        />
                    </Suspense>
                </TabsContent>
            </Tabs>
        </div>
    );
}

/** The assessment wizard's course / batch grid, writing the chosen batch ids to the draft. */
function BatchGrid({ draft, onChange }: Props) {
    const { instituteDetails } = useInstituteDetailsStore();
    const batches = useMemo(
        () => instituteDetails?.batches_for_sessions ?? [],
        [instituteDetails?.batches_for_sessions]
    );
    const sessions = useMemo(() => getAllSessions(batches), [batches]);
    const [picked, setSession] = useState<string>();
    // Falls back to the first session, also when the list arrives after this mounts.
    const session = picked ?? sessions[0]?.id;

    // The grid groups by course name. An id whose batch is no longer listed keeps its own
    // group, so saving never drops it.
    const [initialSelected] = useState(() => {
        const courseOf = new Map(batches.map((b) => [b.id, b.package_dto?.package_name ?? '']));
        const grouped: Record<string, string[]> = {};
        for (const id of draft.targetPackageSessionIds) {
            (grouped[courseOf.get(id) ?? '__unlisted'] ??= []).push(id);
        }
        return grouped;
    });

    // Step3BatchList is written against a react-hook-form of the assessment wizard's shape.
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const form = useForm<any>({
        defaultValues: { select_batch: { checked: true, batch_details: initialSelected } },
    });
    const details = form.watch('select_batch.batch_details') as Record<string, string[]>;
    const chosen = Object.values(details ?? {}).flat();
    const chosenKey = [...chosen].sort().join('|');

    useEffect(() => {
        if (!sameIds(chosen, draft.targetPackageSessionIds)) {
            onChange({ targetPackageSessionIds: chosen });
        }
        // Only a change made in the grid is written back.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [chosenKey]);

    return (
        <Step3BatchList
            batchData={{}}
            form={form}
            totalBatches={transformBatchData(batches, session ?? '')}
            selectedSection={session ?? ''}
            setSelectedSection={setSession}
            sectionsInfo={sessions}
            initialSelected={initialSelected}
        />
    );
}
