/* eslint-disable */
// @ts-nocheck
'use client';

import React, { useState, useMemo } from 'react';
import { Button } from '@/components/ui/button';
import { X, Plus, CaretLeft, CaretRight } from '@phosphor-icons/react';
import { useSlideStore } from '@/stores/Slides/useSlideStore';
import type { Slide, RecommendationBatch } from '@/stores/Slides/useSlideStore';
import { DirectSlideRenderer } from './RecommendationUI';
import { SlideTypeEnum } from '../utils/types';
import { actionName } from '@/lib/action-names';
import { cn } from '@/lib/utils';
import { STAGE_BUTTON, STAGE_ICON_BUTTON } from './stage';

interface RecommendationsSidePanelProps {
    isOpen: boolean;
    onClose: () => void;
    onAddSlide?: (slide: Slide, insertionBehavior: 'next' | 'end') => void;
    topOffset?: string; // To account for the action bar height
}

export const RecommendationsSidePanel: React.FC<RecommendationsSidePanelProps> = ({
    isOpen,
    onClose,
    onAddSlide,
    topOffset = '4rem',
}) => {
    const { recommendationBatches, removeRecommendation, clearRecommendations } = useSlideStore(state => ({
        recommendationBatches: state.recommendationBatches,
        removeRecommendation: state.removeRecommendation,
        clearRecommendations: state.clearRecommendations,
    }));

    const [currentBatchIndex, setCurrentBatchIndex] = useState(0);
    const [currentSlideIndex, setCurrentSlideIndex] = useState(0);

    // Get current batch and slide
    const currentBatch = recommendationBatches[currentBatchIndex];
    const currentSlide = currentBatch?.slides[currentSlideIndex];

    // Count total recommendations
    const totalRecommendations = useMemo(() => {
        return recommendationBatches.reduce((sum, batch) => sum + batch.slides.length, 0);
    }, [recommendationBatches]);

    // Navigation functions
    const goToNextSlide = () => {
        if (!currentBatch) return;
        
        if (currentSlideIndex < currentBatch.slides.length - 1) {
            setCurrentSlideIndex(prev => prev + 1);
        } else if (currentBatchIndex < recommendationBatches.length - 1) {
            setCurrentBatchIndex(prev => prev + 1);
            setCurrentSlideIndex(0);
        }
    };

    const goToPreviousSlide = () => {
        if (currentSlideIndex > 0) {
            setCurrentSlideIndex(prev => prev - 1);
        } else if (currentBatchIndex > 0) {
            setCurrentBatchIndex(prev => prev - 1);
            const prevBatch = recommendationBatches[currentBatchIndex - 1];
            setCurrentSlideIndex(prevBatch.slides.length - 1);
        }
    };

    const getCurrentPosition = () => {
        let position = 0;
        for (let i = 0; i < currentBatchIndex; i++) {
            position += recommendationBatches[i].slides.length;
        }
        position += currentSlideIndex + 1;
        return position;
    };

    const handleAddSlide = (behavior: 'next' | 'end' = 'next') => {
        if (!currentSlide || !onAddSlide) return;
        
        onAddSlide(currentSlide, behavior);
        removeRecommendation(currentBatch.timestamp, currentSlide.id);
        
        // Navigate to next slide if current one was removed
        if (currentBatch.slides.length > 1) {
            if (currentSlideIndex >= currentBatch.slides.length - 1) {
                setCurrentSlideIndex(Math.max(0, currentSlideIndex - 1));
            }
        } else {
            // If this was the last slide in the batch, move to next batch
            if (currentBatchIndex < recommendationBatches.length - 1) {
                setCurrentBatchIndex(prev => prev + 1);
                setCurrentSlideIndex(0);
            } else if (currentBatchIndex > 0) {
                setCurrentBatchIndex(prev => prev - 1);
                setCurrentSlideIndex(0);
            }
        }
    };

    const canGoNext = useMemo(() => {
        if (!currentBatch) return false;
        return currentSlideIndex < currentBatch.slides.length - 1 || 
               currentBatchIndex < recommendationBatches.length - 1;
    }, [currentBatch, currentSlideIndex, currentBatchIndex, recommendationBatches.length]);

    const canGoPrevious = useMemo(() => {
        return currentSlideIndex > 0 || currentBatchIndex > 0;
    }, [currentSlideIndex, currentBatchIndex]);

    if (!isOpen) return null;

    return (
        <div
            className="fixed end-0 top-0 z-[1006] h-full w-[480px] lg:w-[520px]"
            style={{ paddingTop: topOffset }}
        >
            <div className="flex h-full flex-col border-s border-white/10 bg-neutral-900 text-white shadow-lg">
                <div className="flex items-center justify-between gap-3 border-b border-white/10 px-4 py-3">
                    <div>
                        <h3 className="text-subtitle font-semibold">AI Recommendations</h3>
                        <p className="mt-0.5 text-caption tabular-nums text-white/80">
                            {totalRecommendations} smart suggestions available
                        </p>
                    </div>
                    <Button
                        title={actionName('close')}
                        variant="ghost"
                        size="icon"
                        onClick={onClose}
                        className={cn(STAGE_ICON_BUTTON, 'size-9')}
                    >
                        <X size={18} />
                    </Button>
                </div>

                {totalRecommendations === 0 ? (
                    <div className="flex flex-1 items-center justify-center p-8 text-center">
                        <div>
                            <h4 className="text-body font-medium">No Recommendations Yet</h4>
                            <p className="mt-1 max-w-sm text-caption text-white/70">
                                AI is listening to your presentation and will generate smart slide
                                suggestions every 2 minutes.
                            </p>
                            <p className="mt-3 text-caption text-white/70">Next batch coming soon...</p>
                        </div>
                    </div>
                ) : (
                    <div className="flex flex-1 flex-col">
                        {currentBatch && (
                            <p className="flex items-center justify-between gap-3 border-b border-white/10 px-4 py-2 text-caption text-white/80">
                                <span>Generated from {currentBatch.timestamp}</span>
                                <span className="tabular-nums">{currentBatch.slides.length} slides</span>
                            </p>
                        )}

                        {currentSlide && (
                            <div className="flex flex-1 flex-col">
                                <div className="flex items-center justify-between gap-3 border-b border-white/10 px-2 py-1">
                                    <div className="flex items-center">
                                        <Button
                                            title={actionName('previous')}
                                            variant="ghost"
                                            size="icon"
                                            onClick={goToPreviousSlide}
                                            disabled={!canGoPrevious}
                                            className={cn(STAGE_ICON_BUTTON, 'size-9')}
                                        >
                                            <CaretLeft size={18} />
                                        </Button>
                                        <span className="min-w-14 text-center text-body tabular-nums">
                                            {getCurrentPosition()} / {totalRecommendations}
                                        </span>
                                        <Button
                                            title={actionName('next')}
                                            variant="ghost"
                                            size="icon"
                                            onClick={goToNextSlide}
                                            disabled={!canGoNext}
                                            className={cn(STAGE_ICON_BUTTON, 'size-9')}
                                        >
                                            <CaretRight size={18} />
                                        </Button>
                                    </div>
                                    <span className="pe-2 text-caption text-white/80">
                                        {currentSlide.type === SlideTypeEnum.Quiz
                                            ? 'Quiz'
                                            : currentSlide.type === SlideTypeEnum.Feedback
                                              ? 'Feedback'
                                              : 'Drawing'}
                                    </span>
                                </div>

                                <div className="flex-1 p-4">
                                    <div className="h-full overflow-hidden rounded-lg bg-white p-2 text-neutral-900">
                                        {/* SlideRenderer looks the id up in the deck store, where a
                                            recommendation does not exist yet ("Slide data not found") */}
                                        <DirectSlideRenderer slide={currentSlide} />
                                    </div>
                                </div>

                                <div className="flex gap-2 border-t border-white/10 px-4 py-3">
                                    <Button onClick={() => handleAddSlide('next')} className="flex-1">
                                        <Plus size={16} />
                                        Add Next
                                    </Button>
                                    <Button
                                        onClick={() => handleAddSlide('end')}
                                        variant="ghost"
                                        className={cn(STAGE_BUTTON, 'flex-1 border border-white/20')}
                                    >
                                        Add to End
                                    </Button>
                                </div>
                            </div>
                        )}
                    </div>
                )}

                {totalRecommendations > 0 && (
                    <div className="border-t border-white/10 px-4 py-2">
                        <Button
                            onClick={clearRecommendations}
                            variant="ghost"
                            className={cn(STAGE_BUTTON, 'w-full')}
                        >
                            Clear All Recommendations
                        </Button>
                    </div>
                )}
            </div>
        </div>
    );
};
