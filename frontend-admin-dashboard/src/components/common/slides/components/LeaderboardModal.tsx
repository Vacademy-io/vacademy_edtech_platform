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
import { CheckCircle, Crown, Medal, MinusCircle, XCircle } from '@phosphor-icons/react';
import type { QuizSlideData } from '../utils/types';
import { latestResponsePerParticipant, selectedOptionIds } from '../utils/liveSession';
import { EmptyState } from '@/components/design-system/empty-state';

interface ResponseData {
    username: string;
    time_to_response_millis: number;
    submitted_at: number;
    response_data: {
        type: string;
        selected_option_ids: string[];
        text_answer: string | null;
    };
    is_correct: boolean | null;
}

interface LeaderboardModalProps {
    isOpen: boolean;
    onClose: () => void;
    responses: ResponseData[];
    slideData: QuizSlideData;
    isMcq: boolean;
    addedQuestion?: any; // added_question from session API — has real DB option UUIDs
}

export const LeaderboardModal: React.FC<LeaderboardModalProps> = ({
    isOpen,
    onClose,
    responses,
    slideData,
    isMcq,
    addedQuestion,
}) => {
    const sortedResponses = useMemo(() => {
        if (!responses) return [];

        const getCorrectnessScore = (isCorrect: boolean | null) => {
            if (isCorrect === true) return 2;
            if (isCorrect === null) return 1;
            return 0; // false
        };

        // One row per participant: their latest attempt.
        return latestResponsePerParticipant(responses).sort((a, b) => {
            const scoreA = getCorrectnessScore(a.is_correct);
            const scoreB = getCorrectnessScore(b.is_correct);

            if (scoreA !== scoreB) {
                return scoreB - scoreA; // Sort descending by score (true > null > false)
            }

            // If scores are the same, sort by time (faster on top)
            return a.time_to_response_millis - b.time_to_response_millis;
        });
    }, [responses]);

    const formatTime = (millis: number) => {
        return `${(millis / 1000).toFixed(2)}s`;
    };

    // Typed answers are not a race: a plain number, no crown or medals.
    const getRankIcon = (rank: number) => {
        if (isMcq && rank === 0) return <Crown className="text-warning-500" size={20} weight="fill" />;
        if (isMcq && rank === 1) return <Medal className="text-neutral-400" size={20} weight="fill" />;
        if (isMcq && rank === 2) return <Medal className="text-warning-700" size={20} weight="fill" />;
        return (
            <span className="text-caption font-semibold tabular-nums text-neutral-500">
                {rank + 1}
            </span>
        );
    };

    const getResponseText = (response: ResponseData) => {
        if (!isMcq) {
            return (
                <span className="whitespace-pre-wrap break-words font-normal text-neutral-800">
                    {response.response_data?.text_answer || (
                        <span className="italic text-neutral-500">No answer submitted</span>
                    )}
                </span>
            );
        }

        const selectedIds = selectedOptionIds(response);

        if (selectedIds.length === 0) {
            return <span className="italic text-neutral-500">No answer submitted</span>;
        }

        // Prefer addedQuestion.options (real DB UUIDs from session API) for matching.
        // Fall back to slideData.elements.singleChoiceOptions (may have local temp IDs).
        const dbOptions: Array<{ id: string; text?: { content?: string } }> =
            addedQuestion?.options || [];
        const slideOptions: Array<{ id: string; name: string }> =
            slideData?.elements?.singleChoiceOptions || [];

        const resolved = selectedIds.map((selectedId) => {
            const dbOptionIndex = dbOptions.findIndex((opt) => opt.id === selectedId);
            if (dbOptionIndex >= 0) {
                // Use the corresponding slide option for display text (preserves HTML), else DB text
                return {
                    index: dbOptionIndex,
                    html: slideOptions[dbOptionIndex]?.name || dbOptions[dbOptionIndex]?.text?.content || '',
                };
            }
            const slideOptionIndex = slideOptions.findIndex((opt) => opt.id === selectedId);
            if (slideOptionIndex >= 0) {
                return { index: slideOptionIndex, html: slideOptions[slideOptionIndex]?.name || '' };
            }
            return null;
        });

        return (
            <div className="flex flex-col gap-1">
                {resolved.map((option, i) =>
                    option ? (
                        <div key={i} className="flex items-start gap-2">
                            <div className="mt-0.5 flex size-5 shrink-0 items-center justify-center rounded-full bg-neutral-100 text-caption font-semibold text-neutral-700">
                                {String.fromCharCode(65 + option.index)}
                            </div>
                            <div
                                className="prose prose-sm max-w-none flex-1"
                                dangerouslySetInnerHTML={{ __html: sanitizeContentHtml(option.html) }}
                            />
                        </div>
                    ) : (
                        <div key={i} className="text-sm italic text-neutral-500">
                            An option that is no longer in this question
                        </div>
                    )
                )}
            </div>
        );
    };

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="w-[95vw] max-w-2xl gap-0 overflow-hidden p-0 sm:w-full">
                
                
                
                

                <DialogHeader className="border-b border-neutral-200 px-5 py-4">
                    <DialogTitle>{isMcq ? 'Live Leaderboard' : 'Typed answers'}</DialogTitle>
                    <DialogDescription className="text-caption">
                        {isMcq
                            ? 'Responses sorted by correctness and speed.'
                            : 'What each participant typed.'}{' '}
                        <span className="tabular-nums">{sortedResponses.length}</span> participants
                    </DialogDescription>
                </DialogHeader>

                <ScrollArea className="max-h-[60vh]">
                    {sortedResponses.length > 0 ? (
                        <ol className="divide-y divide-neutral-100">
                            {sortedResponses.map((res, index) => (
                                <li
                                    key={res.username + res.submitted_at}
                                    className="flex items-start gap-3 px-5 py-3"
                                >
                                    <span className="flex h-5 w-6 shrink-0 items-center justify-center">
                                        {getRankIcon(index)}
                                    </span>
                                    <div className="min-w-0 flex-1">
                                        <p className="truncate text-body font-medium text-neutral-900">
                                            {res.username}
                                        </p>
                                        <div className="mt-0.5 text-body text-neutral-700">
                                            {getResponseText(res)}
                                        </div>
                                    </div>
                                    <span className="flex h-5 shrink-0 items-center gap-3">
                                        <span
                                            className="text-caption tabular-nums text-neutral-600"
                                            title="Response Time"
                                        >
                                            {formatTime(res.time_to_response_millis)}
                                        </span>
                                        {/* Free text has no right answer: no grey "ungraded" mark. */}
                                        {res.is_correct === true ? (
                                            <CheckCircle
                                                size={18}
                                                weight="fill"
                                                className="text-success-600"
                                                aria-label="Correct"
                                            />
                                        ) : res.is_correct === false ? (
                                            <XCircle
                                                size={18}
                                                weight="fill"
                                                className="text-danger-500"
                                                aria-label="Wrong"
                                            />
                                        ) : (
                                            isMcq && (
                                                <MinusCircle
                                                    size={18}
                                                    className="text-neutral-500"
                                                    aria-label="Not marked"
                                                />
                                            )
                                        )}
                                    </span>
                                </li>
                            ))}
                        </ol>
                    ) : (
                        <div className="p-6">
                            <EmptyState
                                title={isMcq ? 'No responses yet' : 'No answers yet'}
                                description={
                                    isMcq
                                        ? 'The leaderboard will update as participants submit their answers.'
                                        : 'Answers show here, with names, as participants submit them.'
                                }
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
