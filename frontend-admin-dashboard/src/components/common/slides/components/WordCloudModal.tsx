import React, { useMemo, useState, useRef, useEffect } from 'react';
import {
    Dialog,
    DialogContent,
    DialogHeader,
    DialogTitle,
    DialogDescription,
    DialogFooter,
} from '@/components/ui/dialog';
import { Button } from '@/components/ui/button';
import { WordCloud, WordCloudProps } from '@isoterik/react-word-cloud';
import { buildWordCloud, wordCloudAnswers } from '../utils/liveSession';
import { CHART, chartColor } from '@/components/design-system/charts/chart-kit';
import { EmptyState } from '@/components/design-system/empty-state';

/** The most used word in ink, the next in the institute's colour, the others quieter. */
const WORD_COLORS = [CHART.ink, 'hsl(var(--primary-600))', 'hsl(var(--c-ink-600))', chartColor(1)];

interface ResponseData {
    username: string;
    submitted_at?: number;
    response_data: {
        text_answer: string | null;
    };
}

interface WordCloudModalProps {
    isOpen: boolean;
    onClose: () => void;
    responses: ResponseData[];
}

export const WordCloudModal: React.FC<WordCloudModalProps> = ({ isOpen, onClose, responses }) => {
    const containerRef = useRef<HTMLDivElement>(null);
    const [size, setSize] = useState<{ width: number; height: number } | null>(null);
    const resizeObserverRef = useRef<ResizeObserver | null>(null);

    useEffect(() => {
        if (!isOpen) {
            setSize(null);
            return;
        }

        // Set a fallback size initially
        const fallbackSize = { width: 600, height: 500 };
        setSize(fallbackSize);

        // Set up ResizeObserver for more accurate sizing
        if (!resizeObserverRef.current) {
            resizeObserverRef.current = new ResizeObserver((entries) => {
                const entry = entries[0];
                if (entry) {
                    const { width, height } = entry.contentRect;
                    if (width > 0 && height > 0) {
                        setSize({ width, height });
                    }
                }
            });
        }

        const observer = resizeObserverRef.current;

        // Use a timeout to ensure the DOM is ready
        const timeoutId = setTimeout(() => {
            const currentRef = containerRef.current;
            if (currentRef) {
                observer.observe(currentRef);

                // Also manually get initial size as a backup
                const rect = currentRef.getBoundingClientRect();
                if (rect.width > 0 && rect.height > 0) {
                    setSize({ width: rect.width, height: rect.height });
                }
            }
        }, 100);

        return () => {
            clearTimeout(timeoutId);
            if (containerRef.current) {
                observer.unobserve(containerRef.current);
            }
        };
    }, [isOpen]);

    // Same word rules as the participant cloud and the classroom panel: any script, 2-30
    // characters, English stop words, top 40, one answer per participant (latest attempt).
    const words = useMemo(
        () =>
            buildWordCloud(wordCloudAnswers(responses || [])).map((word) => ({
                text: word.text.charAt(0).toUpperCase() + word.text.slice(1), // Capitalize for display
                value: word.value,
            })),
        [responses]
    );

    const fontSize: WordCloudProps['fontSize'] = (word) => {
        const minSize = 32;
        const maxSize = 80;

        if (words.length === 0) return minSize;

        const values = words.map((w) => w.value);
        const minValue = Math.min(...values);
        const maxValue = Math.max(...values);

        if (minValue === maxValue) {
            return minSize;
        }

        const scale = (value: number) =>
            minSize + ((value - minValue) / (maxValue - minValue)) * (maxSize - minSize);

        return scale(word.value);
    };

    // The words are measured before they are drawn, so the cloud needs the name of the font in use.
    const font = useMemo(() => getComputedStyle(document.body).fontFamily || 'sans-serif', []);

    const shouldRenderCloud = size && size.width > 0 && size.height > 0 && words.length > 0;

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="w-[95vw] max-w-3xl gap-0 overflow-hidden p-0 sm:w-full">
                <DialogHeader className="border-b border-neutral-200 px-5 py-4">
                    <DialogTitle>Response Word Cloud</DialogTitle>
                    <DialogDescription className="text-caption">
                        Visual representation of the most frequently used words in participant
                        responses.
                        {words.length > 0 && (
                            <>
                                {' '}
                                <span className="tabular-nums">{words.length}</span> unique words
                            </>
                        )}
                    </DialogDescription>
                </DialogHeader>

                <div className="p-5">
                    <div ref={containerRef} className="h-[500px] w-full overflow-hidden">
                        {shouldRenderCloud ? (
                            <div className="relative size-full">
                                <WordCloud
                                    words={words}
                                    width={size.width}
                                    height={size.height}
                                    fontSize={fontSize}
                                    font={font}
                                    fill={(_, index) => WORD_COLORS[index % WORD_COLORS.length]!}
                                />
                            </div>
                        ) : (
                            <div className="flex h-full items-center justify-center">
                                {words.length === 0 ? (
                                    <EmptyState
                                        title="No text responses submitted yet"
                                        description="The word cloud will appear here once participants respond with text answers. Words will be sized based on their frequency."
                                    />
                                ) : (
                                    <EmptyState
                                        title="Calculating layout..."
                                        description="Please wait while we generate your word cloud."
                                    />
                                )}
                            </div>
                        )}
                    </div>
                </div>

                <DialogFooter className="border-t border-neutral-200 px-5 py-3">
                    <Button variant="outline" onClick={onClose}>
                        Close
                    </Button>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
};
