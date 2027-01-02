/* eslint-disable */
// @ts-nocheck
import React, { useState, useEffect, useMemo } from 'react';
import { useSlideStore } from '@/stores/Slides/useSlideStore';
import type { RecommendationBatch, Slide as AppSlide, QuizSlideData, FeedbackSlideData, ExcalidrawSlideData } from '@/stores/Slides/useSlideStore';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { ScrollArea } from '@/components/ui/scroll-area';
import { SlideEditor } from '../SlideEditor';
import { QuizSlide } from '../slidesTypes/QuizSlides';
import { SlideTypeEnum } from '../utils/types';
import { X, Plus, CaretLeft, CaretRight } from '@phosphor-icons/react';
import { actionName } from '@/lib/action-names';
import { EmptyState } from '@/components/design-system/empty-state';


// --- A self-contained renderer that takes slide data directly ---
// Recommended slides are not in the deck store yet, so previews must render the slide object itself.
export const DirectSlideRenderer = ({ slide }: { slide: AppSlide }) => {
    if (!slide) return null;

    switch (slide.type) {
        case SlideTypeEnum.Quiz:
        case SlideTypeEnum.Feedback:
            const quizOrFeedbackSlide = slide as QuizSlideData | FeedbackSlideData;
            return (
                <QuizSlide
                    formdata={quizOrFeedbackSlide.elements}
                    className={'flex h-full flex-col rounded-lg bg-white p-4 shadow-inner sm:p-6'}
                    questionType={slide.type}
                    currentSlideId={slide.id}
                    key={slide.id}
                    isPresentationMode={true} // Non-interactive preview
                />
            );
        default:
            const excalidrawSlide = slide as ExcalidrawSlideData;
            return (
                <SlideEditor
                    editMode={false} // Non-interactive preview
                    slide={excalidrawSlide}
                    onSlideChange={() => {}} // No-op for preview
                />
            );
    }
};


// --- Re-usable Slide Preview (Now using DirectSlideRenderer) ---
const SlidePreview = ({ slide }: { slide: AppSlide }) => (
    <div className="pointer-events-none aspect-[16/9] w-full overflow-hidden rounded-lg border border-neutral-200 bg-white">
        <div className="transform scale-[0.3] origin-top-left w-[333.33%] h-[333.33%]">
             <DirectSlideRenderer slide={slide} />
        </div>
    </div>
);


// --- Main Overlay Component ---
interface RecommendationOverlayProps {
    isOpen: boolean;
    onClose: () => void;
    onAddSlide: (slide: AppSlide) => void;
}

export const RecommendationOverlay: React.FC<RecommendationOverlayProps> = ({ isOpen, onClose, onAddSlide }) => {
    const { recommendationBatches, removeRecommendation } = useSlideStore(state => ({
        recommendationBatches: state.recommendationBatches,
        removeRecommendation: state.removeRecommendation,
    }));

    const [currentIndex, setCurrentIndex] = useState(0);

    // Flatten the batches into a single array for easier navigation, while keeping the timestamp
    const allRecommendations = useMemo(() => {
        return recommendationBatches.flatMap(batch => 
            batch.slides.map(slide => ({ ...slide, timestamp: batch.timestamp }))
        );
    }, [recommendationBatches]);

    const currentSlide = allRecommendations[currentIndex];

    // Reset index when modal is closed or the list of recommendations changes
    useEffect(() => {
        if (!isOpen) {
            // Delay reset to allow closing animation
            setTimeout(() => setCurrentIndex(0), 300);
        }
    }, [isOpen]);

    // Effect to handle the current index if a slide is removed (e.g., added to presentation)
     useEffect(() => {
        if (allRecommendations.length > 0 && currentIndex >= allRecommendations.length) {
            setCurrentIndex(allRecommendations.length - 1);
        }
    }, [allRecommendations.length, currentIndex]);


    const handleAddClick = () => {
        if (!currentSlide) return;
        onAddSlide(currentSlide);
        // The state update from useSlideStore will trigger a re-render and the useEffect above
        // will adjust the index if necessary.
        removeRecommendation(currentSlide.timestamp, currentSlide.id);
    };

    const goToNext = () => {
        if (currentIndex < allRecommendations.length - 1) {
            setCurrentIndex(prev => prev + 1);
        }
    };

    const goToPrev = () => {
        if (currentIndex > 0) {
            setCurrentIndex(prev => prev - 1);
        }
    };

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="flex h-[90vh] w-[90vw] max-w-6xl flex-col gap-0 overflow-hidden p-0 sm:w-[80vw] lg:w-[70vw] xl:w-[60vw]">
                <DialogHeader className="shrink-0 border-b border-neutral-200 px-5 py-4">
                    <DialogTitle>AI Slide Recommendations</DialogTitle>
                </DialogHeader>

                <div className="flex grow flex-col items-center justify-center overflow-hidden">
                    {allRecommendations.length === 0 ? (
                        <EmptyState
                            title="No recommendations available"
                            description="AI recommendations will appear here when available."
                        />
                    ) : (
                        <div className="flex size-full items-center justify-center gap-3 p-4 sm:gap-4 sm:p-6">
                            <Button
                                title={actionName('previous')}
                                variant="outline"
                                size="icon"
                                className="size-10 shrink-0"
                                onClick={goToPrev}
                                disabled={currentIndex === 0}
                            >
                                <CaretLeft size={20} />
                            </Button>

                            <div className="flex size-full max-w-5xl grow flex-col items-center justify-center">
                                <div className="flex w-full grow items-center justify-center p-4">
                                    <SlidePreview slide={currentSlide} />
                                </div>
                                <div className="w-full shrink-0 text-center">
                                    {currentSlide.name && (
                                        <p
                                            className="truncate text-subtitle font-semibold text-neutral-900"
                                            title={currentSlide.name}
                                        >
                                            {currentSlide.name}
                                        </p>
                                    )}
                                    <p className="mt-1 text-caption tabular-nums text-neutral-600">
                                        {currentIndex + 1} of {allRecommendations.length} ·{' '}
                                        {currentSlide.timestamp}
                                    </p>
                                </div>
                            </div>

                            <Button
                                title={actionName('next')}
                                variant="outline"
                                size="icon"
                                className="size-10 shrink-0"
                                onClick={goToNext}
                                disabled={currentIndex >= allRecommendations.length - 1}
                            >
                                <CaretRight size={20} />
                            </Button>
                        </div>
                    )}
                </div>
                {currentSlide && (
                    <div className="flex shrink-0 justify-end border-t border-neutral-200 px-5 py-3">
                        <Button className="w-full sm:w-auto" onClick={handleAddClick}>
                            <Plus size={16} /> Add After Current Slide
                        </Button>
                    </div>
                )}
            </DialogContent>
        </Dialog>
    );
};


// --- Toast Notification Component ---
interface RecommendationToastProps {
  onShowRecommendations: () => void;
}

export const RecommendationToast: React.FC<RecommendationToastProps> = ({ onShowRecommendations }) => {
    const [isVisible, setIsVisible] = useState(false);
    const recommendationBatches = useSlideStore(state => state.recommendationBatches);

    useEffect(() => {
        if (recommendationBatches.length > 0) {
            setIsVisible(true);
        } else {
            setIsVisible(false);
        }
    }, [recommendationBatches]);

    if (!isVisible) return null;

    return (
        <div
            role="status"
            className="fixed end-5 top-24 z-[2000] flex min-w-80 items-center gap-3 rounded-xl border border-neutral-200 bg-white p-4 shadow-lg animate-in slide-in-from-right-10 duration-300 motion-reduce:animate-none"
        >
            <div className="flex-1">
                <p className="text-body font-semibold text-neutral-900">New AI Recommendations</p>
                <p className="text-caption text-neutral-600">
                    Smart suggestions are ready for your presentation.
                </p>
            </div>
            <Button size="sm" onClick={onShowRecommendations}>
                View
            </Button>
            <Button
                title={actionName('close')}
                variant="ghost"
                size="icon"
                className="size-8"
                onClick={() => setIsVisible(false)}
            >
                <X size={16} />
            </Button>
        </div>
    );
};
