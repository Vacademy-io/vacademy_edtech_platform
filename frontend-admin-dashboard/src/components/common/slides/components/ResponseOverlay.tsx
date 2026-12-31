import React, { useState, useEffect, useRef, useMemo, useCallback } from 'react';
import { Button } from '@/components/ui/button';
import {
    ChatText,
    Trophy,
    CircleNotch,
    ChartPie,
    Cloud,
} from '@phosphor-icons/react';
import { toast } from 'sonner';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { LeaderboardModal } from './LeaderboardModal';
import { ResponseDistributionModal } from './ResponseDistributionModal';
import type { QuizSlideData } from '../utils/types';
import { WordCloudModal } from './WordCloudModal';
import { STAGE_BAR, STAGE_BUTTON } from './stage';
import { cn } from '@/lib/utils';
import { BASE_URL } from '@/constants/urls';
import { latestResponsePerParticipant } from '../utils/liveSession';
import {
    ClassicRankingBoard,
    ClassicRankingControls,
    useClassicAutoRanking,
    type ClassicRankingEntry,
} from './ClassicRanking';

const RESPONSES_API_URL_BASE = `${BASE_URL}/community-service/engage/admin/`;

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

interface ResponseOverlayProps {
    sessionId: string;
    slideData: QuizSlideData;
    slideStartTimestamp: number | null;
    defaultSecondsForQuestion: number;
    addedQuestion?: any; // added_question from session API — has real DB option UUIDs
    /** classicRankingSeconds(session): the overall ranking opens this long after time's up; null = off. */
    classicRankingSeconds?: number | null;
}

/** Seconds left on the question timer (0 when there is none). */
function remainingSeconds(startTs: number | null, totalSeconds: number): number {
    if (totalSeconds <= 0) return 0;
    const elapsedSecs = Math.floor((Date.now() - (startTs || Date.now())) / 1000);
    return Math.max(0, totalSeconds - elapsedSecs);
}

// Countdown Timer Component for Admin
const CountdownTimer: React.FC<{ secondsRemaining: number; totalSeconds: number; isExpired: boolean }> = ({
    secondsRemaining,
    totalSeconds,
    isExpired,
  }) => {
    const percentage = totalSeconds > 0 ? (secondsRemaining / totalSeconds) * 100 : 0;
    const circumference = 2 * Math.PI * 18; // radius = 18
    const strokeDashoffset = circumference - (percentage / 100) * circumference;

    const getColor = () => {
      if (isExpired || secondsRemaining <= 5) return 'text-danger-300';
      if (secondsRemaining <= 15) return 'text-warning-300';
      return 'text-white';
    };

    const getStrokeColor = () => {
      if (isExpired) return '#ef4444';
      if (secondsRemaining <= 5) return '#f87171';
      if (secondsRemaining <= 15) return '#fbbf24';
      return '#34d399';
    };

    return (
      <div className="flex items-center gap-2">
        <div className="relative w-10 h-10">
          <svg className="w-10 h-10 -rotate-90" viewBox="0 0 40 40">
            <circle cx="20" cy="20" r="18" fill="none" stroke="rgba(255,255,255,0.1)" strokeWidth="2.5" />
            <circle
              cx="20"
              cy="20"
              r="18"
              fill="none"
              stroke={getStrokeColor()}
              strokeWidth="2.5"
              strokeLinecap="round"
              strokeDasharray={circumference}
              strokeDashoffset={strokeDashoffset}
              className="transition-all duration-1000 ease-linear"
            />
          </svg>
          <div className={`absolute inset-0 flex items-center justify-center text-caption font-semibold tabular-nums ${getColor()}`}>
            {isExpired ? '0' : secondsRemaining}
          </div>
        </div>
        {isExpired ? (
          <span className="text-caption font-semibold text-danger-300">Time's up!</span>
        ) : (
          <span className={`text-caption font-medium ${getColor()}`}>
            Seconds
          </span>
        )}
      </div>
    );
  };

export const ResponseOverlay: React.FC<ResponseOverlayProps> = ({ sessionId, slideData, slideStartTimestamp, defaultSecondsForQuestion, addedQuestion, classicRankingSeconds = null }) => {
    const [responses, setResponses] = useState<ResponseData[]>([]);
    const [isLeaderboardOpen, setIsLeaderboardOpen] = useState(false);
    const [isDistributionOpen, setIsDistributionOpen] = useState(false);
    const [isWordCloudOpen, setIsWordCloudOpen] = useState(false);
    const [isLoading, setIsLoading] = useState(true);

    // Timer state (worked out at once, so a refresh after time's up starts as "time's up")
    const [secondsRemaining, setSecondsRemaining] = useState(() =>
        remainingSeconds(slideStartTimestamp, defaultSecondsForQuestion)
    );
    const [isTimerExpired, setIsTimerExpired] = useState(
        () => defaultSecondsForQuestion > 0 && remainingSeconds(slideStartTimestamp, defaultSecondsForQuestion) <= 0
    );

    // "Leaderboard after every question" (Classic): overall ranking after time's up.
    const ranking = useClassicAutoRanking({
        seconds: classicRankingSeconds,
        timeUp: isTimerExpired,
        slideId: slideData.id,
    });
    const fetchRanking = useCallback(async (): Promise<ClassicRankingEntry[]> => {
        const response = await authenticatedAxiosInstance.get(
            `${RESPONSES_API_URL_BASE}${encodeURIComponent(sessionId)}/leaderboard`
        );
        return Array.isArray(response.data) ? response.data : [];
    }, [sessionId]);

    useEffect(() => {
        if (defaultSecondsForQuestion > 0) {
            const startTs = slideStartTimestamp || Date.now();
            const timer = setInterval(() => {
                const elapsedMs = Date.now() - startTs;
                const elapsedSecs = Math.floor(elapsedMs / 1000);
                const remaining = Math.max(0, defaultSecondsForQuestion - elapsedSecs);

                setSecondsRemaining(remaining);
                if (remaining <= 0) {
                    setIsTimerExpired(true);
                    clearInterval(timer);
                } else {
                    setIsTimerExpired(false);
                }
            }, 1000);
            return () => clearInterval(timer);
        } else {
            setIsTimerExpired(false);
            setSecondsRemaining(0);
            return undefined;
        }
    }, [slideStartTimestamp, defaultSecondsForQuestion]);

    const isMcqQuestion = useMemo(() => {
        return (
            slideData?.elements?.singleChoiceOptions &&
            slideData.elements.singleChoiceOptions.length > 0
        );
    }, [slideData]);

    useEffect(() => {
        // Reset state for the new slide so stale data from the previous slide is cleared.
        // `cancelled` drops an in-flight poll of the previous slide (it must not land here).
        let cancelled = false;
        setIsLoading(true);
        setResponses([]);

        const fetchResponses = async () => {
            if (!sessionId || !slideData.id) return;
            try {
                const response = await authenticatedAxiosInstance.get(
                    `${RESPONSES_API_URL_BASE}${encodeURIComponent(sessionId)}/slide/${encodeURIComponent(slideData.id)}/responses`
                );
                if (!cancelled && Array.isArray(response.data)) {
                    setResponses(response.data);
                }
            } catch (error) {
                // Polling: stay quiet, the next tick retries.
                if (!cancelled) console.error('Failed to fetch slide responses:', error);
            } finally {
                if (!cancelled) setIsLoading(false);
            }
        };

        fetchResponses();
        const timer = setInterval(fetchResponses, 5000); // Poll every 5 seconds

        return () => {
            cancelled = true;
            clearInterval(timer);
        };
    }, [sessionId, slideData.id]);

    // One answer per participant (their latest attempt).
    const respondentCount = useMemo(() => latestResponsePerParticipant(responses).length, [responses]);

    return (
        <>
            {/* Before the bar, so the bar (and its Hide ranking) stays on top. Room for the action bar and nav. */}
            <ClassicRankingBoard
                open={ranking.open}
                sessionId={sessionId}
                slideId={slideData.id}
                fetchRanking={fetchRanking}
                onClose={ranking.close}
                className="pb-44 pt-20"
            />
            <div
                className={cn(
                    STAGE_BAR,
                    'pointer-events-auto absolute bottom-20 left-1/2 z-[1005] flex w-max -translate-x-1/2 items-center gap-3 px-4 py-2'
                )}
            >
                {defaultSecondsForQuestion > 0 && (
                    <div className="border-e border-white/15 pe-4">
                        <CountdownTimer
                            secondsRemaining={secondsRemaining}
                            totalSeconds={defaultSecondsForQuestion}
                            isExpired={isTimerExpired}
                        />
                    </div>
                )}

                <div className="border-e border-white/15 pe-4">
                    <p className="text-caption text-white/70">Live Responses</p>
                    <p className="text-subtitle font-semibold tabular-nums">
                        {isLoading ? (
                            <CircleNotch size={18} className="animate-spin text-white/70" />
                        ) : (
                            respondentCount
                        )}
                    </p>
                </div>

                <div className="flex items-center gap-1">
                    <Button
                        variant="ghost"
                        className={STAGE_BUTTON}
                        onClick={() => setIsLeaderboardOpen(true)}
                    >
                        {/* Typed-answer slides: who wrote what (same list, no ranking). */}
                        {isMcqQuestion ? <Trophy size={18} /> : <ChatText size={18} />}
                        <span className="hidden sm:inline">
                            {isMcqQuestion ? 'Leaderboard' : 'Typed answers'}
                        </span>
                    </Button>

                    {isMcqQuestion ? (
                        <Button
                            variant="ghost"
                            className={STAGE_BUTTON}
                            onClick={() => setIsDistributionOpen(true)}
                        >
                            <ChartPie size={18} />
                            <span className="hidden sm:inline">Distribution</span>
                        </Button>
                    ) : (
                        <Button
                            variant="ghost"
                            className={STAGE_BUTTON}
                            onClick={() => setIsWordCloudOpen(true)}
                        >
                            <Cloud size={18} />
                            <span className="hidden sm:inline">Word Cloud</span>
                        </Button>
                    )}
                    <ClassicRankingControls ranking={ranking} onDark />
                </div>
            </div>
            <LeaderboardModal
                isOpen={isLeaderboardOpen}
                onClose={() => setIsLeaderboardOpen(false)}
                responses={responses}
                slideData={slideData}
                isMcq={isMcqQuestion}
                addedQuestion={addedQuestion}
            />
            {isMcqQuestion ? (
                <ResponseDistributionModal
                    isOpen={isDistributionOpen}
                    onClose={() => setIsDistributionOpen(false)}
                    responses={responses}
                    slideData={slideData}
                    addedQuestion={addedQuestion}
                />
            ) : (
                <WordCloudModal
                    isOpen={isWordCloudOpen}
                    onClose={() => setIsWordCloudOpen(false)}
                    responses={responses}
                />
            )}
        </>
    );
};
