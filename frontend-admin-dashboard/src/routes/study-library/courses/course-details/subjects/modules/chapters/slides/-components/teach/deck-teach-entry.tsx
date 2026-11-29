import { Suspense, lazy, useMemo, useState } from 'react';
import { ChalkboardTeacher } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyRadioButton } from '@/components/design-system/radio';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useModulesWithChaptersStore } from '@/stores/study-library/use-modules-with-chapters-store';
import DeckPlayer from '../deck-player';
import { resolveTeachBatches, teachBatchLabel } from './teach-batches';
import type { TeachBatch } from './teach-batches';

// Loaded only when a teacher presses Teach.
const TeachPlayer = lazy(() => import('./teach-player'));

/**
 * The deck player plus the staff-only "Teach" entry point. The player itself
 * is untouched; Teach opens a separate full-screen presenter with a pen layer
 * and saves ink + progress for the batch being taught.
 */
interface DeckTeachEntryProps {
    baseUrl: string;
    slideId: string;
    slideTitle: string;
    chapterId: string;
    courseId: string;
    levelId: string;
    sessionId: string;
    /** False in learner preview: the plain player, no Teach. */
    canTeach: boolean;
}

export function DeckTeachEntry({
    baseUrl,
    slideId,
    slideTitle,
    chapterId,
    courseId,
    levelId,
    sessionId,
    canTeach,
}: DeckTeachEntryProps) {
    const { t } = useTranslation('classNotes');
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const modulesWithChapters = useModulesWithChaptersStore((s) => s.modulesWithChaptersData);
    const [pickerOpen, setPickerOpen] = useState(false);
    const [picked, setPicked] = useState<string>('');
    const [teaching, setTeaching] = useState<TeachBatch | null>(null);

    const choice = useMemo(() => {
        let chapterPackageSessionIds: string[] = [];
        (modulesWithChapters || []).forEach((m) =>
            m.chapters.forEach((c) => {
                if (c.chapter.id === chapterId) {
                    chapterPackageSessionIds = c.chapter_in_package_sessions || [];
                }
            })
        );
        return resolveTeachBatches({
            batches: (instituteDetails?.batches_for_sessions || []) as TeachBatch[],
            courseId,
            levelId,
            sessionId,
            chapterPackageSessionIds,
        });
    }, [instituteDetails, modulesWithChapters, chapterId, courseId, levelId, sessionId]);

    const instituteId = getCurrentInstituteId() || '';
    const showTeach = canTeach && !!baseUrl && !!slideId && !!instituteId;

    const onTeach = () => {
        if (choice.auto) {
            setTeaching(choice.auto);
            return;
        }
        setPicked(choice.options[0]?.id ?? '');
        setPickerOpen(true);
    };

    const startPicked = () => {
        const batch = choice.options.find((b) => b.id === picked);
        if (!batch) return;
        setPickerOpen(false);
        setTeaching(batch);
    };

    return (
        <div className="relative size-full">
            <DeckPlayer baseUrl={baseUrl} />

            {showTeach && (
                <MyButton
                    buttonType="primary"
                    scale="medium"
                    className="absolute end-3 top-3 shadow-lg sm:min-w-0"
                    onClick={onTeach}
                    title={
                        choice.auto
                            ? t('teach.buttonWithBatch', { batch: teachBatchLabel(choice.auto) })
                            : t('teach.button')
                    }
                >
                    <ChalkboardTeacher size={18} />
                    {t('teach.button')}
                </MyButton>
            )}

            <MyDialog
                heading={t('picker.heading')}
                open={pickerOpen}
                onOpenChange={setPickerOpen}
                dialogWidth="max-w-md"
                footer={
                    <div className="flex w-full justify-end gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setPickerOpen(false)}
                        >
                            {t('picker.cancel')}
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={!picked}
                            onClick={startPicked}
                        >
                            {t('picker.start')}
                        </MyButton>
                    </div>
                }
            >
                {choice.options.length === 0 ? (
                    <p className="text-body text-neutral-600">{t('picker.empty')}</p>
                ) : (
                    <div className="flex flex-col gap-3">
                        <p className="text-caption text-neutral-500">{t('picker.help')}</p>
                        <MyRadioButton
                            name="class-notes-batch"
                            className="flex flex-col gap-3 text-body text-neutral-700"
                            value={picked}
                            onChange={setPicked}
                            options={choice.options.map((batch) => ({
                                value: batch.id,
                                label: teachBatchLabel(batch),
                            }))}
                        />
                    </div>
                )}
            </MyDialog>

            {teaching && (
                <Suspense fallback={null}>
                    <TeachPlayer
                        baseUrl={baseUrl}
                        instituteId={instituteId}
                        packageSessionId={teaching.id}
                        batchName={teachBatchLabel(teaching)}
                        slideId={slideId}
                        slideTitle={slideTitle}
                        chapterId={chapterId || null}
                        onClose={() => setTeaching(null)}
                    />
                </Suspense>
            )}
        </div>
    );
}
