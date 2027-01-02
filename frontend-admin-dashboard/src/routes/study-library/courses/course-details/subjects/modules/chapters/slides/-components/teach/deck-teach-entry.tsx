import { Suspense, lazy, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useRouterState } from '@tanstack/react-router';
import { ChalkboardTeacher } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyRadioButton } from '@/components/design-system/radio';
import { cn } from '@/lib/utils';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useModulesWithChaptersStore } from '@/stores/study-library/use-modules-with-chapters-store';
import DeckPlayer from '../deck-player';
import { resolveTeachBatches, teachBatchLabel } from './teach-batches';
import type { TeachBatch } from './teach-batches';
import type { TeachKind } from './teach-stage';
import { CLASS_BOARD_ROUTE, parseTeachReturn, teachReturnTarget } from './teach-return';
import type { TeachReturn } from './teach-return';

// Loaded only when a teacher presses Teach.
const TeachPlayer = lazy(() => import('./teach-player'));

/**
 * The staff-only "Teach" entry point for a lecture slide: the button, the batch
 * choice and the full-screen Teach player. It positions its button over the
 * top corner of the nearest positioned ancestor, so the slide's own viewer is
 * left untouched.
 */
interface TeachLauncherProps {
    /** Animated deck or PDF. */
    kind: TeachKind;
    /** Deck base URL, or the PDF's URL. */
    source: string;
    slideId: string;
    slideTitle: string;
    chapterId: string;
    courseId: string;
    levelId: string;
    sessionId: string;
    /** False in learner preview: no Teach. */
    canTeach: boolean;
    /** Where the button sits (defaults to the top corner). */
    buttonClassName?: string;
    /**
     * What a class board stores for this lecture when it differs from `source`:
     * a PDF's file id (its `source` is a signed URL that expires).
     */
    boardSource?: string;
}

export function TeachLauncher({
    kind,
    source,
    slideId,
    slideTitle,
    chapterId,
    courseId,
    levelId,
    sessionId,
    canTeach,
    buttonClassName,
    boardSource,
}: TeachLauncherProps) {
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
    const showTeach = canTeach && !!source && !!slideId && !!instituteId;

    // Direct launch (dashboard "Continue teaching" card): the slides page was
    // opened with ?teach=<batch id>. Start Teach for that batch as soon as this
    // slide's launcher is ready, then drop the param so a refresh or Back does
    // not start another sitting.
    const navigate = useNavigate();
    const search = useRouterState({
        select: (state) =>
            state.location.search as { slideId?: string; teach?: string; teachFrom?: string },
    });
    const autoStarted = useRef(false);
    // Where to go back to when the class ends: a dashboard (its "Continue
    // teaching" card) or the class board Teach was opened from. See teach-return.ts.
    const backToDashboard = useRef<TeachReturn>(null);
    const teachParam = search.teach;
    const teachFrom = search.teachFrom;
    const forThisSlide = search.slideId === slideId;
    useEffect(() => {
        if (!teachParam || autoStarted.current || !showTeach || !forThisSlide) return;
        if (!instituteDetails) return; // the batch list is still loading
        autoStarted.current = true;
        backToDashboard.current = parseTeachReturn(teachFrom);
        void navigate({
            to: '.',
            search: ((prev: Record<string, unknown>) => ({
                ...prev,
                teach: undefined,
                teachFrom: undefined,
            })) as never,
            replace: true,
        });
        const batch = ((instituteDetails.batches_for_sessions || []) as TeachBatch[]).find(
            (b) => b.id === teachParam && b.status !== 'DELETED'
        );
        if (batch) {
            setTeaching(batch);
        } else if (choice.auto) {
            setTeaching(choice.auto);
        } else {
            setPicked(choice.options[0]?.id ?? '');
            setPickerOpen(true);
        }
    }, [teachParam, teachFrom, forThisSlide, showTeach, instituteDetails, choice, navigate]);

    const closeTeach = () => {
        const target = teachReturnTarget(backToDashboard.current, teaching?.id ?? '');
        backToDashboard.current = null;
        setTeaching(null);
        if (target) void navigate(target);
    };

    // "Open on board" in Teach: the class has been ended there; go to the board.
    const openBoard = (boardId: string) => {
        const batchId = teaching?.id ?? '';
        backToDashboard.current = null;
        setTeaching(null);
        if (batchId) {
            void navigate({
                to: CLASS_BOARD_ROUTE,
                search: { packageSessionId: batchId, boardId },
            });
        }
    };
    // A deck's source is what a board stores; a PDF needs its file id.
    const boardLectureSource = kind === 'deck' ? source : boardSource || '';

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
        <>
            {showTeach && (
                <MyButton
                    buttonType="primary"
                    scale="medium"
                    className={cn(
                        'absolute shadow-lg sm:min-w-0',
                        buttonClassName || 'end-3 top-3'
                    )}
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
                        kind={kind}
                        source={source}
                        instituteId={instituteId}
                        packageSessionId={teaching.id}
                        batchName={teachBatchLabel(teaching)}
                        slideId={slideId}
                        slideTitle={slideTitle}
                        chapterId={chapterId || null}
                        onClose={closeTeach}
                        board={
                            boardLectureSource
                                ? { source: boardLectureSource, onOpened: openBoard }
                                : undefined
                        }
                    />
                </Suspense>
            )}
        </>
    );
}

/** The deck player plus Teach. The player itself is untouched. */
export function DeckTeachEntry({
    baseUrl,
    ...launcher
}: Omit<TeachLauncherProps, 'kind' | 'source' | 'buttonClassName' | 'boardSource'> & {
    baseUrl: string;
}) {
    return (
        <div className="relative size-full">
            <DeckPlayer baseUrl={baseUrl} />
            <TeachLauncher kind="deck" source={baseUrl} {...launcher} />
        </div>
    );
}
