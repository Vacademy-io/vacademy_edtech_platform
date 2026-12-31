import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import React, { useMemo } from 'react';
import {
    Dialog,
    DialogContent,
    DialogHeader,
    DialogTitle,
    DialogDescription,
    DialogFooter,
} from '@/components/ui/dialog';
import { Button } from '@/components/ui/button';
import { ScrollArea } from '@/components/ui/scroll-area';
import { CheckCircle } from '@phosphor-icons/react';
import type { QuizSlideData } from '../utils/types';
import { latestResponsePerParticipant, selectedOptionIds } from '../utils/liveSession';
import { EmptyState } from '@/components/design-system/empty-state';
import { Meter } from '@/components/design-system/meter';

interface ResponseData {
    username: string;
    submitted_at?: number;
    response_data: {
        selected_option_ids: string[];
    };
}

interface DistributionModalProps {
    isOpen: boolean;
    onClose: () => void;
    responses: ResponseData[];
    slideData: QuizSlideData;
    addedQuestion?: any; // added_question from session API — has real DB option UUIDs
}

export const ResponseDistributionModal: React.FC<DistributionModalProps> = ({
    isOpen,
    onClose,
    responses,
    slideData,
    addedQuestion,
}) => {
    const distributionData = useMemo(() => {
        const slideOptions: Array<{ id: string; name: string; isSelected?: boolean }> =
            slideData?.elements?.singleChoiceOptions || [];
        // Prefer DB options (real UUIDs) from session API; fall back to slide options
        const dbOptions: Array<{ id: string; text?: { content?: string } }> =
            addedQuestion?.options || [];
        // Use whichever source has entries; dbOptions is authoritative for UUIDs
        const optionCount = dbOptions.length || slideOptions.length;

        if (!responses || optionCount === 0) {
            return { stats: [], totalResponses: 0 };
        }

        // One answer per participant: their latest attempt.
        const latest = latestResponsePerParticipant(responses);
        const totalResponses = latest.length;
        if (totalResponses === 0) {
            return { stats: [], totalResponses: 0 };
        }

        // Count every option each participant selected (MCQM can have several), by
        // position, matching DB option UUIDs first and slide option ids second.
        const indexCounts = new Array(optionCount).fill(0);
        for (const res of latest) {
            const counted = new Set<number>();
            for (const selectedId of selectedOptionIds(res)) {
                let idx = dbOptions.findIndex((opt) => opt.id === selectedId);
                if (idx < 0) idx = slideOptions.findIndex((opt) => opt.id === selectedId);
                if (idx >= 0 && !counted.has(idx)) {
                    counted.add(idx);
                    indexCounts[idx]++;
                }
            }
        }

        const stats = Array.from({ length: optionCount }, (_, index) => {
            const count = indexCounts[index];
            const percentage = totalResponses > 0 ? (count / totalResponses) * 100 : 0;
            const displayName =
                slideOptions[index]?.name ||
                dbOptions[index]?.text?.content ||
                `Option ${String.fromCharCode(65 + index)}`;
            const isCorrect = slideOptions[index]?.isSelected ?? false;
            return { index, name: displayName, count, percentage, isCorrect };
        });

        return { stats, totalResponses };
    }, [responses, slideData, addedQuestion]);

    const stripHtml = (html: string) => {
        const doc = new DOMParser().parseFromString(html, 'text/html');
        return doc.body.textContent || '';
    };

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="w-[95vw] max-w-2xl gap-0 overflow-hidden p-0 sm:w-full">
                <DialogHeader className="border-b border-neutral-200 px-5 py-4">
                    <DialogTitle>Response Distribution</DialogTitle>
                    <DialogDescription className="text-caption">
                        Visual breakdown of participant responses.{' '}
                        <span className="tabular-nums">{distributionData.totalResponses}</span>{' '}
                        participants answered
                    </DialogDescription>
                </DialogHeader>

                <ScrollArea className="max-h-[60vh]">
                    {distributionData.stats.length > 0 ? (
                        <ul className="divide-y divide-neutral-100">
                            {distributionData.stats.map((optionStat: any) => (
                                <li key={optionStat.index} className="space-y-2 px-5 py-3">
                                    <div className="flex items-start gap-3">
                                        <span className="w-4 shrink-0 text-body font-semibold text-neutral-500">
                                            {String.fromCharCode(65 + optionStat.index)}
                                        </span>
                                        <div
                                            className="prose prose-sm min-w-0 max-w-none flex-1 text-neutral-800"
                                            dangerouslySetInnerHTML={{
                                                __html: sanitizeContentHtml(optionStat.name),
                                            }}
                                        />
                                        {optionStat.isCorrect && (
                                            <CheckCircle
                                                size={18}
                                                weight="fill"
                                                className="shrink-0 text-success-600"
                                                aria-label="Correct answer"
                                            />
                                        )}
                                        <p className="shrink-0 text-end text-body tabular-nums">
                                            <span className="me-2 text-caption text-neutral-600">
                                                {optionStat.count}{' '}
                                                {optionStat.count === 1 ? 'response' : 'responses'}
                                            </span>
                                            <span className="font-semibold text-neutral-900">
                                                {optionStat.percentage.toFixed(0)}%
                                            </span>
                                        </p>
                                    </div>
                                    <Meter
                                        value={optionStat.percentage}
                                        tone={optionStat.isCorrect ? 'success' : 'neutral'}
                                        className="ms-7 h-2 w-auto"
                                    />
                                </li>
                            ))}
                        </ul>
                    ) : (
                        <div className="p-6">
                            <EmptyState
                                title="No responses yet"
                                description="Response distribution will appear here once participants submit their answers."
                            />
                        </div>
                    )}
                </ScrollArea>

                <DialogFooter className="border-t border-neutral-200 px-5 py-3">
                    <Button variant="outline" onClick={onClose}>
                        Close
                    </Button>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
};
