/* eslint-disable */
// @ts-nocheck
import React, { useEffect, useMemo, useSyncExternalStore } from 'react';
import debounce from 'lodash.debounce';
import { SlideEditor } from './SlideEditor';
import { QuizSlide } from './slidesTypes/QuizSlides';
import { useSlideStore } from '@/stores/Slides/useSlideStore';
import type {
    Slide as AppSlide,
    ExcalidrawSlideData,
    QuizSlideData,
    FeedbackSlideData,
    AppState as ExcalidrawAppState,
    ExcalidrawElement,
    ExcalidrawBinaryFiles,
} from './utils/types';
import { SlideTypeEnum } from './utils/types';
import { hasPreservedAnswerKey, questionTypeLabel } from './utils/questionPayload';

/**
 * Drawing edits reach the store through a 2 s debounce. Every mounted renderer registers
 * its flush here so a save can push pending edits first (flushPendingSlideEdits).
 */
const pendingEditFlushers = new Set<() => void>();

export function flushPendingSlideEdits(): void {
    pendingEditFlushers.forEach((flush) => flush());
}

/**
 * The Excalidraw editor is keyed by slide id plus this revision, NOT by the element count
 * (that remounted the editor on every shape drawn, losing undo and selection). Code that
 * replaces a slide's drawing from outside the editor (AI regenerate) bumps the revision.
 */
const slideRevisions = new Map<string, number>();
const revisionListeners = new Set<() => void>();

export function markSlideContentReplaced(slideId: string): void {
    slideRevisions.set(slideId, (slideRevisions.get(slideId) || 0) + 1);
    revisionListeners.forEach((listener) => listener());
}

function subscribeRevisions(listener: () => void): () => void {
    revisionListeners.add(listener);
    return () => {
        revisionListeners.delete(listener);
    };
}

interface SlideRendererProps {
    currentSlideId: string;
    editModeExcalidraw: boolean;
    editModeQuiz: boolean;
    onRegenerate: (slideId: string) => void;
}

const SlideRendererComponent: React.FC<SlideRendererProps> = ({ currentSlideId, editModeExcalidraw: editMode,  editModeQuiz, onRegenerate}) => {
    const getSlide = useSlideStore((state) => state.getSlide);
    const rawUpdateSlide = useSlideStore((state) => state.updateSlide);

    const debouncedUpdateSlide = useMemo(
        () =>
            debounce(
                (
                    id: string,
                    elements: readonly ExcalidrawElement[],
                    appState: ExcalidrawAppState,
                    files: ExcalidrawBinaryFiles
                ) => {
                    if (id) {
                        rawUpdateSlide(id, elements, appState, files);
                    }
                },
                2000 // Increased from 1000ms to 2000ms for smoother editing
            ),
        [rawUpdateSlide]
    );

    // Register the flush for saves, and never drop a pending edit on unmount.
    useEffect(() => {
        const flush = () => debouncedUpdateSlide.flush();
        pendingEditFlushers.add(flush);
        return () => {
            pendingEditFlushers.delete(flush);
            debouncedUpdateSlide.flush();
        };
    }, [debouncedUpdateSlide]);

    const revision = useSyncExternalStore(
        subscribeRevisions,
        () => slideRevisions.get(currentSlideId) || 0
    );
    const slide = getSlide(currentSlideId);

    if (!slide) {
        return (
            <div className="flex h-full items-center justify-center text-lg text-red-500">
                Slide data not found.
            </div>
        );
    }
    // Removed verbose slide logging for better performance

    const slideEditorKey = `${slide.id}-${revision}-${(slide as ExcalidrawSlideData).appState?.zenModeEnabled}`;
    const quizSlideKey = `${slide.id}-${(slide as QuizSlideData).elements?.questionName?.substring(0, 255)}`;

    switch (slide.type) {
        case SlideTypeEnum.Quiz:
        case SlideTypeEnum.Feedback:
            const quizOrFeedbackSlide = slide as QuizSlideData | FeedbackSlideData;
            // console.log('[SlideRenderer] Rendering Quiz/Feedback. Elements being passed as formdata:', JSON.parse(JSON.stringify(quizOrFeedbackSlide.elements)));
            return (
                <QuizSlide
                    formdata={quizOrFeedbackSlide.elements}
                    className={'flex h-full flex-col rounded-lg bg-white p-4 shadow-inner sm:p-6'}
                    questionType={slide.type as SlideTypeEnum.Quiz | SlideTypeEnum.Feedback}
                    currentSlideId={currentSlideId}
                    key={quizSlideKey}
                    isPresentationMode={!editModeQuiz} // This prop controls if QuizSlide is in view or edit mode
                    multipleCorrect={String((slide as any).questionType || '').toUpperCase() === 'MCQM'}
                    preservedTypeLabel={
                        hasPreservedAnswerKey(slide)
                            ? questionTypeLabel((slide as any).questionType)
                            : undefined
                    }
                />
            );
        default:
            const excalidrawSlide = slide as ExcalidrawSlideData;
            return (
                <SlideEditor
                    editMode={editMode} // This will be false in presentation view
                    slide={excalidrawSlide}
                    onSlideChange={(
                        elements: readonly ExcalidrawElement[],
                        appState: ExcalidrawAppState,
                        files: ExcalidrawBinaryFiles
                    ) => {
                        if (currentSlideId && editMode) { // Only update store if in editMode
                            debouncedUpdateSlide(currentSlideId, elements, appState, files);
                        }
                    }}
                    onRegenerate={onRegenerate}
                    key={slideEditorKey}
                />
            );
    }
}; 

// Memoize the component to prevent unnecessary re-renders
export const SlideRenderer = React.memo(SlideRendererComponent, (prevProps, nextProps) => {
    return (
        prevProps.currentSlideId === nextProps.currentSlideId &&
        prevProps.editModeExcalidraw === nextProps.editModeExcalidraw &&
        prevProps.editModeQuiz === nextProps.editModeQuiz &&
        prevProps.onRegenerate === nextProps.onRegenerate
    );
}); 