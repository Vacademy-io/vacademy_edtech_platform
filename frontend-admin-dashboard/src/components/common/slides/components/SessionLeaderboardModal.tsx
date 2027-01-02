// components/SessionLeaderboardModal.tsx
/* eslint-disable */
// @ts-nocheck
'use client';

import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import React, { useEffect, useState, useMemo } from 'react';
import { Button } from '@/components/ui/button';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { TabCount, Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import {
    CircleNotch,
    X,
    Download,
    Medal,
    CaretLeft,
    CaretRight,
} from '@phosphor-icons/react';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { toast } from 'sonner';
import { BASE_URL, GET_PRESENTATION } from '@/constants/urls';
import { slideFromQuestion } from '../utils/questionPayload';
import { SlideTypeEnum } from '../utils/types';
import { actionName } from '@/lib/action-names';

interface LeaderboardEntry {
    rank: number;
    username: string;
    total_score: number;
    total_time_millis: number;
    correct_count: number;
    wrong_count: number;
    unanswered_count: number;
    total_mcq_questions: number;
}

interface SlideResponse {
    username: string;
    time_to_response_millis: number;
    response_data: {
        type: string;
        selected_option_ids: string[];
        text_answer: string | null;
    };
    is_correct: boolean | null;
}

interface SessionLeaderboardModalProps {
    isOpen: boolean;
    onClose: () => void;
    sessionId: string;
    slides?: any[]; // slides from the store (have .type and .id)
    /** Without slides (Session History): the deck to read the typed-answer slides from. */
    presentationId?: string;
}

const BACKEND_URL = BASE_URL;

const formatTime = (millis: number): string => {
    if (millis < 1000) return `${millis}ms`;
    const secs = millis / 1000;
    if (secs < 60) return `${secs.toFixed(1)}s`;
    const mins = Math.floor(secs / 60);
    const remainingSecs = (secs % 60).toFixed(0);
    return `${mins}m ${remainingSecs}s`;
};

const getRankBadge = (rank: number) => {
    if (rank === 1) return <Medal className="size-5 text-warning-500" />;
    if (rank === 2) return <Medal className="size-5 text-neutral-400" />;
    if (rank === 3) return <Medal className="size-5 text-warning-700" />;
    return <span className="ps-1.5 tabular-nums text-neutral-600">{rank}</span>;
};

/** Typed-answer (Feedback) slides of a deck from get-presentation, in slide order. */
const typedAnswerSlidesOf = (addedSlides: any[] | null | undefined): any[] =>
    (Array.isArray(addedSlides) ? [...addedSlides] : [])
        .sort((a, b) => (a?.slide_order ?? 0) - (b?.slide_order ?? 0))
        .filter((s) => s?.source === 'question' && s.added_question)
        .map((s) => ({ id: s.id, ...slideFromQuestion(s.added_question) }))
        .filter((s) => s.type === SlideTypeEnum.Feedback);

const escapeCsvCell = (value: string | number): string => {
    const str = String(value ?? '');
    if (str.includes(',') || str.includes('"') || str.includes('\n')) {
        return `"${str.replace(/"/g, '""')}"`;
    }
    return str;
};

export const SessionLeaderboardModal: React.FC<SessionLeaderboardModalProps> = ({
    isOpen,
    onClose,
    sessionId,
    slides = [],
    presentationId,
}) => {
    const PAGE_SIZE = 20;

    const [leaderboard, setLeaderboard] = useState<LeaderboardEntry[]>([]);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [activeTab, setActiveTab] = useState<'scores' | 'feedback'>('scores');
    const [currentPage, setCurrentPage] = useState(1);

    // { [slideId]: SlideResponse[] }
    const [feedbackResponses, setFeedbackResponses] = useState<Record<string, SlideResponse[]>>({});
    const [loadingFeedback, setLoadingFeedback] = useState(false);
    // Session History passes no slides: the deck's typed-answer slides, read on open.
    const [deckSlides, setDeckSlides] = useState<any[] | null>(null);
    const [loadingDeck, setLoadingDeck] = useState(false);

    const feedbackSlides = useMemo(
        () => (slides.length > 0 ? slides : deckSlides || []).filter((s) => s.type === 'feedback'),
        [slides, deckSlides]
    );
    const feedbackSlideKey = feedbackSlides.map((s) => s.id).join(',');

    const totalPages = Math.max(1, Math.ceil(leaderboard.length / PAGE_SIZE));
    const paginatedLeaderboard = leaderboard.slice(
        (currentPage - 1) * PAGE_SIZE,
        currentPage * PAGE_SIZE,
    );

    useEffect(() => {
        if (isOpen && sessionId) {
            setCurrentPage(1);
            fetchLeaderboard();
        }
    }, [isOpen, sessionId]);

    useEffect(() => {
        if (!isOpen || slides.length > 0 || !presentationId) return undefined;
        let cancelled = false;
        setLoadingDeck(true);
        authenticatedAxiosInstance
            .get(GET_PRESENTATION, { params: { presentationId } })
            .then((res) => {
                if (!cancelled) setDeckSlides(typedAnswerSlidesOf(res.data?.added_slides));
            })
            .catch(() => {
                if (!cancelled) setDeckSlides([]);
            })
            .finally(() => {
                if (!cancelled) setLoadingDeck(false);
            });
        return () => {
            cancelled = true;
        };
    }, [isOpen, presentationId, slides.length]);

    useEffect(() => {
        if (isOpen && sessionId && feedbackSlides.length > 0) {
            fetchFeedbackResponses();
        }
    }, [isOpen, sessionId, feedbackSlideKey]);

    const fetchLeaderboard = async () => {
        setLoading(true);
        setError(null);
        try {
            const response = await authenticatedAxiosInstance.get(
                `${BACKEND_URL}/community-service/engage/admin/${sessionId}/leaderboard`
            );
            setLeaderboard(response.data || []);
        } catch (err: any) {
            setError(err.response?.data?.ex || err.response?.data?.message || 'Failed to load leaderboard');
            toast.error('Failed to load leaderboard');
        } finally {
            setLoading(false);
        }
    };

    const fetchFeedbackResponses = async () => {
        setLoadingFeedback(true);
        const results: Record<string, SlideResponse[]> = {};
        for (const slide of feedbackSlides) {
            try {
                const res = await authenticatedAxiosInstance.get(
                    `${BACKEND_URL}/community-service/engage/admin/${sessionId}/slide/${slide.id}/responses`
                );
                results[slide.id] = res.data || [];
            } catch {
                results[slide.id] = [];
            }
        }
        setFeedbackResponses(results);
        setLoadingFeedback(false);
    };

    const downloadCsv = () => {
        // Build header row
        const feedbackHeaders = feedbackSlides.map((_, i) => `Feedback Q${i + 1}`);
        const headers = [
            'Rank', 'Username', 'Score', 'Correct', 'Wrong', 'Unanswered', 'Time(ms)',
            ...feedbackHeaders,
        ];

        // Build username → { slideId → textAnswer } map from feedback responses
        const userFeedback: Record<string, Record<string, string>> = {};
        for (const slide of feedbackSlides) {
            for (const r of (feedbackResponses[slide.id] || [])) {
                if (!userFeedback[r.username]) userFeedback[r.username] = {};
                userFeedback[r.username][slide.id] = r.response_data?.text_answer || '';
            }
        }

        const rows = leaderboard.map((entry) => {
            const feedbackCols = feedbackSlides.map((s) =>
                escapeCsvCell(userFeedback[entry.username]?.[s.id] || '')
            );
            return [
                escapeCsvCell(entry.rank),
                escapeCsvCell(entry.username),
                escapeCsvCell(entry.total_score),
                escapeCsvCell(entry.correct_count),
                escapeCsvCell(entry.wrong_count),
                escapeCsvCell(entry.unanswered_count),
                escapeCsvCell(entry.total_time_millis),
                ...feedbackCols,
            ].join(',');
        });

        const csv = [headers.join(','), ...rows].join('\n');
        const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `session_results_${sessionId}.csv`;
        document.body.appendChild(link);
        link.click();
        document.body.removeChild(link);
        URL.revokeObjectURL(url);
        toast.success('CSV downloaded');
    };

    if (!isOpen) return null;

    return (
        <div className="fixed inset-0 z-[200] flex items-center justify-center bg-neutral-900/50 p-4">
            <div className="flex w-full max-w-2xl max-h-[85vh] flex-col rounded-xl bg-white shadow-lg">
                {/* Header */}
                <div className="flex items-center justify-between border-b border-neutral-200 px-6 py-4">
                    <h2 className="text-h3 text-neutral-900">
                        Session Results
                    </h2>
                    <div className="flex items-center gap-2">
                        <Button
                            variant="outline"
                            size="sm"
                            onClick={downloadCsv}
                            disabled={loading || loadingDeck || loadingFeedback || leaderboard.length === 0}
                        >
                            <Download className="size-4" />
                            CSV
                        </Button>
                        <Button title={actionName('close')}
                            variant="ghost"
                            size="icon"
                            onClick={onClose}
                            className="size-8 text-neutral-500"
                        >
                            <X className="size-5" />
                        </Button>
                    </div>
                </div>

                <Tabs
                    value={activeTab}
                    onValueChange={(tab) => setActiveTab(tab as typeof activeTab)}
                    className="px-6"
                >
                    <TabsList variant="line">
                        <TabsTrigger value="scores">Scores</TabsTrigger>
                        {feedbackSlides.length > 0 && (
                            <TabsTrigger value="feedback">
                                Typed answers
                                {feedbackSlides.length > 1 && <TabCount>{feedbackSlides.length}</TabCount>}
                            </TabsTrigger>
                        )}
                    </TabsList>
                </Tabs>

                {/* Content */}
                <div className="flex-1 overflow-y-auto px-6 py-4">
                    {activeTab === 'scores' && (
                        <>
                            {loading ? (
                                <div className="flex flex-col items-center justify-center py-12">
                                    <CircleNotch className="size-8 animate-spin text-neutral-400" />
                                    <p className="mt-3 text-sm text-neutral-500">Loading leaderboard...</p>
                                </div>
                            ) : error ? (
                                <div className="flex flex-col items-center justify-center py-12">
                                    <p className="text-sm text-danger-600">{error}</p>
                                    <Button onClick={fetchLeaderboard} variant="outline" size="sm" className="mt-3">
                                        Retry
                                    </Button>
                                </div>
                            ) : leaderboard.length === 0 ? (
                                <div className="flex flex-col items-center justify-center py-12">
                                    <p className="text-sm text-neutral-500">No responses recorded yet.</p>
                                </div>
                            ) : (
                                <div className="space-y-1">
                                    <Table>
                                        <TableHeader>
                                            <TableRow>
                                                <TableHead className="w-14">Rank</TableHead>
                                                <TableHead>Participant</TableHead>
                                                <TableHead className="text-end">Score</TableHead>
                                                <TableHead className="text-end">Right</TableHead>
                                                <TableHead className="text-end">Wrong</TableHead>
                                                <TableHead className="text-end">Skipped</TableHead>
                                                <TableHead className="text-end">Time</TableHead>
                                            </TableRow>
                                        </TableHeader>
                                        <TableBody>
                                            {paginatedLeaderboard.map((entry) => (
                                                <TableRow key={entry.username}>
                                                    <TableCell>{getRankBadge(entry.rank)}</TableCell>
                                                    <TableCell className="break-words font-medium text-neutral-900">
                                                        {entry.username}
                                                    </TableCell>
                                                    <TableCell className="text-end font-semibold tabular-nums text-neutral-900">
                                                        {entry.total_score}
                                                    </TableCell>
                                                    <TableCell className="text-end tabular-nums text-success-700">
                                                        {entry.correct_count}
                                                    </TableCell>
                                                    <TableCell className="text-end tabular-nums text-danger-600">
                                                        {entry.wrong_count}
                                                    </TableCell>
                                                    <TableCell className="text-end tabular-nums text-neutral-600">
                                                        {entry.unanswered_count}
                                                    </TableCell>
                                                    <TableCell className="whitespace-nowrap text-end tabular-nums text-neutral-600">
                                                        {formatTime(entry.total_time_millis)}
                                                    </TableCell>
                                                </TableRow>
                                            ))}
                                        </TableBody>
                                    </Table>
                                    {/* Pagination controls */}
                                    {totalPages > 1 && (
                                        <div className="flex items-center justify-between border-t border-neutral-100 pt-3 mt-2">
                                            <Button
                                                variant="ghost"
                                                size="sm"
                                                onClick={() => setCurrentPage((p) => Math.max(1, p - 1))}
                                                disabled={currentPage === 1}
                                                className="flex items-center gap-1 text-neutral-500"
                                            >
                                                <CaretLeft className="size-4" />
                                                Prev
                                            </Button>
                                            <span className="text-xs text-neutral-500">
                                                Page {currentPage} of {totalPages}
                                                <span className="ms-1 text-neutral-500">
                                                    ({leaderboard.length} total)
                                                </span>
                                            </span>
                                            <Button
                                                variant="ghost"
                                                size="sm"
                                                onClick={() => setCurrentPage((p) => Math.min(totalPages, p + 1))}
                                                disabled={currentPage === totalPages}
                                                className="flex items-center gap-1 text-neutral-500"
                                            >
                                                Next
                                                <CaretRight className="size-4" />
                                            </Button>
                                        </div>
                                    )}
                                </div>
                            )}
                        </>
                    )}

                    {activeTab === 'feedback' && (
                        <>
                            {loadingFeedback ? (
                                <div className="flex flex-col items-center justify-center py-12">
                                    <CircleNotch className="size-8 animate-spin text-neutral-400" />
                                    <p className="mt-3 text-sm text-neutral-500">Loading typed answers...</p>
                                </div>
                            ) : feedbackSlides.length === 0 ? (
                                <div className="flex flex-col items-center justify-center py-12">
                                    <p className="text-sm text-neutral-500">No typed-answer questions in this session.</p>
                                </div>
                            ) : (
                                <div className="space-y-6">
                                    {feedbackSlides.map((slide, qIdx) => {
                                        const responses = feedbackResponses[slide.id] || [];
                                        const answered = responses.filter(
                                            (r) => r.response_data?.text_answer?.trim()
                                        );
                                        return (
                                            <div key={slide.id} className="rounded-lg border border-neutral-200 bg-neutral-50 p-4">
                                                <div className="mb-3 flex items-center justify-between">
                                                    <h3 className="text-sm font-semibold text-neutral-700">
                                                        Question {qIdx + 1}
                                                        {(slide.elements?.questionName || slide.elements?.questionData?.question) && (
                                                            <span className="ms-2 font-normal text-neutral-500">
                                                                — <span
                                                                    dangerouslySetInnerHTML={{
                                                                        __html: sanitizeContentHtml(
                                                                            slide.elements.questionName || slide.elements.questionData.question
                                                                        ),
                                                                    }}
                                                                />
                                                            </span>
                                                        )}
                                                    </h3>
                                                    <span className="text-xs text-neutral-500">
                                                        {answered.length} / {responses.length} responded
                                                    </span>
                                                </div>
                                                {answered.length === 0 ? (
                                                    <p className="text-xs text-neutral-500">No responses submitted.</p>
                                                ) : (
                                                    <div className="space-y-2">
                                                        {answered.map((r, rIdx) => (
                                                            <div
                                                                key={`${r.username}-${rIdx}`}
                                                                className="flex items-start gap-3 rounded-md bg-white px-3 py-2"
                                                            >
                                                                <span className="mt-0.5 shrink-0 text-xs font-semibold text-neutral-600">
                                                                    {r.username}
                                                                </span>
                                                                <p className="whitespace-pre-wrap break-words text-sm text-neutral-700">
                                                                    {r.response_data.text_answer}
                                                                </p>
                                                            </div>
                                                        ))}
                                                    </div>
                                                )}
                                            </div>
                                        );
                                    })}
                                </div>
                            )}
                        </>
                    )}
                </div>

                {/* Footer */}
                <div className="flex items-center justify-between border-t border-neutral-200 px-6 py-3">
                    <p className="text-xs text-neutral-500">
                        {leaderboard.length > 0 &&
                            `${leaderboard.length} participants · ${leaderboard[0]?.total_mcq_questions || 0} MCQ questions`}
                        {feedbackSlides.length > 0 &&
                            ` · ${feedbackSlides.length} typed-answer question${feedbackSlides.length > 1 ? 's' : ''}`}
                    </p>
                    <Button onClick={onClose} variant="outline" size="sm">
                        Close
                    </Button>
                </div>
            </div>
        </div>
    );
};
