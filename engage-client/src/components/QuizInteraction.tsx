// src/components/QuizInteraction.tsx
import React, { useState, useEffect, useRef } from 'react';
import { type AddedQuestion, type Option, type WordCloudSnapshot } from '@/types';
import { Button } from '@/components/ui/button';
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Label } from "@/components/ui/label";
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from '@/components/ui/card';
import { Checkbox } from '@/components/ui/checkbox'; // For multiple choice if needed
import { toast } from 'sonner';
import { Loader2, Send, Hourglass, Clock, AlertTriangle } from 'lucide-react';
import { GlassmorphismInput } from '@/components/ui/input'; // Added Input
import { Textarea } from '@/components/ui/textarea'; // Added Textarea
import { BASE_URL } from '@/config/baseUrl';
import { readErrorMessage } from '@/services/engageApi';
import { LiveWordCloud } from './LiveWordCloud';

const TEXT_ANSWER_MAX_LENGTH = 2000;
// Server refusals that a retry can't fix: show them without inviting another try
const TIME_UP_ERROR = /time limit/i;
const ATTEMPTS_USED_ERROR = /attempt limit|no more attempts/i;
const QUESTION_CLOSED_ERROR = /no longer open|not live|finished|not found/i;

interface QuizInteractionProps {
  questionData: AddedQuestion;
  sessionId: string;
  slideId: string;
  username: string;
  participantToken: string | null;
  studentAttemptsAllowed: number;
  defaultSecondsForQuestion: number;
  slideStartTimestamp: number | null;
  clockOffsetMs: number; // server time minus local time
  liveWordCloud?: WordCloudSnapshot | null;
}

// Countdown Timer Component
const CountdownTimer: React.FC<{ secondsRemaining: number; totalSeconds: number; isExpired: boolean }> = ({
  secondsRemaining,
  totalSeconds,
  isExpired,
}) => {
  const percentage = totalSeconds > 0 ? (secondsRemaining / totalSeconds) * 100 : 0;
  const circumference = 2 * Math.PI * 22; // radius = 22
  const strokeDashoffset = circumference - (percentage / 100) * circumference;

  const getColor = () => {
    if (isExpired) return 'text-red-500';
    if (secondsRemaining <= 5) return 'text-red-400';
    if (secondsRemaining <= 15) return 'text-amber-400';
    return 'text-emerald-400';
  };

  const getStrokeColor = () => {
    if (isExpired) return '#ef4444';
    if (secondsRemaining <= 5) return '#f87171';
    if (secondsRemaining <= 15) return '#fbbf24';
    return '#34d399';
  };

  return (
    <div className="flex items-center gap-2">
      <div className="relative w-12 h-12">
        <svg className="w-12 h-12 -rotate-90" viewBox="0 0 48 48">
          <circle cx="24" cy="24" r="22" fill="none" stroke="rgba(255,255,255,0.1)" strokeWidth="3" />
          <circle
            cx="24"
            cy="24"
            r="22"
            fill="none"
            stroke={getStrokeColor()}
            strokeWidth="3"
            strokeLinecap="round"
            strokeDasharray={circumference}
            strokeDashoffset={strokeDashoffset}
            className="transition-all duration-1000 ease-linear"
          />
        </svg>
        <div className={`absolute inset-0 flex items-center justify-center text-xs font-bold ${getColor()}`}>
          {isExpired ? (
            <AlertTriangle className="w-4 h-4" />
          ) : (
            secondsRemaining
          )}
        </div>
      </div>
      {isExpired ? (
        <span className="text-red-400 text-sm font-semibold animate-pulse">Time's up!</span>
      ) : (
        <span className={`text-sm font-medium ${getColor()}`}>
          {secondsRemaining}s
        </span>
      )}
    </div>
  );
};

export const QuizInteraction: React.FC<QuizInteractionProps> = ({
  questionData,
  sessionId,
  slideId,
  username,
  participantToken,
  studentAttemptsAllowed,
  defaultSecondsForQuestion,
  slideStartTimestamp,
  clockOffsetMs,
  liveWordCloud = null,
}) => {
  const [selectedOptionIds, setSelectedOptionIds] = useState<string[]>([]);
  const [textAnswer, setTextAnswer] = useState('');
  const [responseStartTime, setResponseStartTime] = useState<number>(Date.now());
  const [submissionCount, setSubmissionCount] = useState(0);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Set when the server says this question can't take answers any more (moved on / session over)
  const [questionClosed, setQuestionClosed] = useState(false);

  // Timer state
  const [secondsRemaining, setSecondsRemaining] = useState<number>(defaultSecondsForQuestion);
  const [isTimerExpired, setIsTimerExpired] = useState(false);
  const timerIntervalRef = useRef<ReturnType<typeof setInterval> | null>(null);
  // Fallback start when the server sent no slide start time: when this question first showed
  const localStartRef = useRef<number>(Date.now());
  // The server rejected an answer as too late for this slide start: stay expired even if the
  // clock estimate shifts (a fresh start of the same slide clears it)
  const serverTimeUpForStartRef = useRef<number | null | undefined>(undefined);

  const questionCategory = (type: string | undefined) => {
    if (!type) return 'unknown';
    const upperType = type.toUpperCase();
    if (upperType === 'MCQS' || upperType === 'MCQM') return 'multiple_choice';
    if (upperType === 'ONE_WORD' || upperType === 'LONG_ANSWER' || upperType === 'NUMERICAL' || upperType === 'NUMERIC') return 'text_input';
    return 'unknown';
  };

  const currentQuestionCategory = questionCategory(questionData.question_type);
  const upperQuestionType = questionData.question_type?.toUpperCase() ?? '';
  const isMultipleChoice = upperQuestionType === 'MCQM';
  // NUMERIC and NUMERICAL are the same question type (C9)
  const isNumeric = upperQuestionType === 'NUMERIC' || upperQuestionType === 'NUMERICAL';
  // Open-ended types get a live word cloud; NUMERICAL is left out because the cloud would reveal the answer
  const showLiveWordCloud = ['LONG_ANSWER', 'ONE_WORD'].includes(questionData.question_type?.toUpperCase() ?? '');
  const canAttempt = submissionCount < studentAttemptsAllowed && !isTimerExpired && !questionClosed;

  // Sort options deterministically by option_order so admin and participants always see the same order
  const sortedOptions = [...questionData.options].sort((a, b) => {
    if (a.option_order == null && b.option_order == null) return 0;
    if (a.option_order == null) return 1;
    if (b.option_order == null) return -1;
    return a.option_order - b.option_order;
  });

  // Timer logic: remaining time is always worked out from the server's slide start and the
  // server-corrected clock, so a refresh, a reconnect or a wrong phone clock can't skew it (L3/L10)
  useEffect(() => {
    // Clear previous timer
    if (timerIntervalRef.current) {
      clearInterval(timerIntervalRef.current);
      timerIntervalRef.current = null;
    }

    // Only run timer for question slides with a time limit
    const isQuestionSlide = currentQuestionCategory === 'multiple_choice' || currentQuestionCategory === 'text_input';
    if (!isQuestionSlide || defaultSecondsForQuestion <= 0) {
      setIsTimerExpired(false);
      setSecondsRemaining(0);
      return;
    }

    const startTs = slideStartTimestamp || localStartRef.current;
    const computeRemaining = () => {
      const nowOnServer = Date.now() + (slideStartTimestamp ? clockOffsetMs : 0);
      const elapsedSecs = Math.floor(Math.max(0, nowOnServer - startTs) / 1000);
      return Math.max(0, defaultSecondsForQuestion - elapsedSecs);
    };

    const initial = serverTimeUpForStartRef.current === slideStartTimestamp ? 0 : computeRemaining();
    setSecondsRemaining(initial);
    setIsTimerExpired(initial <= 0);
    if (initial <= 0) return;

    let previous = initial;
    timerIntervalRef.current = setInterval(() => {
      const next = computeRemaining();
      if (next === previous) return;
      setSecondsRemaining(next);
      if (next <= 0) {
        if (timerIntervalRef.current) clearInterval(timerIntervalRef.current);
        timerIntervalRef.current = null;
        setIsTimerExpired(true);
        toast.warning("Time's up!", { description: "You can no longer submit an answer for this question." });
      } else if (previous > 10 && next <= 10 && next > 5) {
        toast.info("⏰ 10 seconds remaining!");
      } else if (previous > 5 && next <= 5) {
        toast.warning("⚠️ Only 5 seconds left!");
      }
      previous = next;
    }, 250);

    return () => {
      if (timerIntervalRef.current) {
        clearInterval(timerIntervalRef.current);
        timerIntervalRef.current = null;
      }
    };
  }, [questionData.id, slideStartTimestamp, defaultSecondsForQuestion, currentQuestionCategory, clockOffsetMs]);

  useEffect(() => {
    // Reset selection and answer when question changes
    toast.dismiss(); // Clear all toasts from previous question
    setSelectedOptionIds([]);
    setTextAnswer('');
    setResponseStartTime(Date.now());
    setSubmissionCount(0);
    setError(null);
    setQuestionClosed(false);
    localStartRef.current = Date.now();
    serverTimeUpForStartRef.current = undefined;
  }, [questionData.id]);

  const handleOptionChange = (optionId: string) => {
    if (!canAttempt) return;
    setSelectedOptionIds(prev => {
      if (isMultipleChoice) {
        return prev.includes(optionId) ? prev.filter(id => id !== optionId) : [...prev, optionId];
      } else {
        return [optionId]; // Single choice
      }
    });
  };

  const handleSubmit = async () => {
    const timeToResponseMillis = Date.now() - responseStartTime;

    if (isTimerExpired) {
      setError("Time limit exceeded. Cannot submit.");
      return;
    }

    if (currentQuestionCategory === 'multiple_choice' && selectedOptionIds.length === 0) {
      setError("Please select an option.");
      return;
    } else if (currentQuestionCategory === 'text_input' && textAnswer.trim() === '') {
      setError("Please enter your answer.");
      return;
    } else if (currentQuestionCategory === 'unknown') {
      setError("Cannot submit for unknown or invalid question type.");
      return;
    }

    if (!canAttempt) {
        setError("No more attempts allowed for this question.");
        return;
    }

    setIsSubmitting(true);
    setError(null);

    // Normalize NUMERICAL → NUMERIC so backend evaluateResponse switch matches
    const responseTypeStr = isNumeric ? 'NUMERIC' : upperQuestionType;

    const payload = {
        username: username,
        participant_token: participantToken,
        // The server now measures response time itself; this is sent only for older servers
        time_to_response_millis: timeToResponseMillis,
        response_type: responseTypeStr,
        selected_option_ids: (currentQuestionCategory === 'multiple_choice') ? selectedOptionIds : null,
        text_answer: (currentQuestionCategory === 'text_input') ? textAnswer.trim().slice(0, TEXT_ANSWER_MAX_LENGTH) : null,
    };

    const apiUrl = `${BASE_URL}/community-service/engage/learner/${sessionId}/slide/${slideId}/respond`;

    try {
      const response = await fetch(apiUrl, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
        },
        body: JSON.stringify(payload),
      });

      if (response.ok) {
        setSubmissionCount(prev => prev + 1);
        toast.success("Answer Submitted Successfully!", {
          description: `Attempt ${submissionCount + 1} of ${studentAttemptsAllowed}.`,
        });
        setResponseStartTime(Date.now());
        if (submissionCount + 1 >= studentAttemptsAllowed) {
          toast.info("No more attempts", {
              description: "You have used all your attempts for this question.",
          });
        }
      } else {
        const message = await readErrorMessage(response, "Could not submit your answer. Please try again.");
        if (TIME_UP_ERROR.test(message)) {
          // Final: the server's clock says time is up, so stop the countdown here too
          serverTimeUpForStartRef.current = slideStartTimestamp;
          if (timerIntervalRef.current) clearInterval(timerIntervalRef.current);
          timerIntervalRef.current = null;
          setSecondsRemaining(0);
          setIsTimerExpired(true);
          setError(message);
          toast.error("Time's up", { description: message });
        } else if (ATTEMPTS_USED_ERROR.test(message)) {
          setSubmissionCount(studentAttemptsAllowed);
          setError(message);
          toast.error("No more attempts", { description: message });
        } else if (QUESTION_CLOSED_ERROR.test(message)) {
          setQuestionClosed(true);
          setError(message);
          toast.error("Question closed", { description: message });
        } else {
          setError(message);
          toast.error("Submission Failed", { description: message });
        }
      }
    } catch {
      setError("Could not reach the server. Please check your connection and try again.");
      toast.error("Submission Error", {
        description: "Could not reach the server. Please check your connection and try again.",
      });
    } finally {
      setIsSubmitting(false);
    }
  };
  
  // Helper to safely render HTML content
  const createMarkup = (htmlContent: string) => {
    return { __html: htmlContent };
  };

  // Timer expired (or the server closed the question) before any answer was sent
  if ((isTimerExpired || questionClosed) && submissionCount === 0) {
    return (
      <Card className="w-full max-w-2xl mx-auto glassmorphism-container my-4 relative overflow-hidden">
        <div className="absolute inset-0 bg-gradient-to-r from-red-900/30 to-orange-900/20 rounded-2xl pointer-events-none" />
        <CardHeader className="p-4 relative z-10">
          <CardTitle className="text-lg font-semibold text-white max-h-[25vh] overflow-y-auto [&_*]:![color:inherit] [&_*]:!bg-transparent">
             <span dangerouslySetInnerHTML={createMarkup(questionData.text?.content || "Question")} />
          </CardTitle>
        </CardHeader>
        <CardContent className="text-center py-6 relative z-10">
          <div className="flex items-center justify-center w-16 h-16 bg-red-400/20 border border-red-300/30 rounded-full backdrop-blur-sm mx-auto mb-4">
            <Clock className="size-8 text-red-400" />
          </div>
          <p className="text-lg font-medium text-red-300">
            {isTimerExpired ? "Time's up!" : "This question is closed"}
          </p>
          <p className="text-sm text-white/60 mt-1">
            {isTimerExpired ? "You did not submit an answer in time." : (error || "Answers are no longer accepted for this question.")}
          </p>
        </CardContent>
      {showLiveWordCloud && (
        <LiveWordCloud sessionId={sessionId} slideId={slideId} pushedSnapshot={liveWordCloud} />
      )}
      </Card>
    );
  }

  if (!canAttempt && !isTimerExpired && !questionClosed) {
    return (
      <Card className={`w-full max-w-2xl mx-auto glassmorphism-container my-4 relative overflow-hidden ${showLiveWordCloud ? '' : 'animate-pulse'}`}>
        {/* Yellow accent gradient overlay for completed state */}
        <div className="absolute inset-0 bg-gradient-to-r from-yellow-900/20 to-amber-900/15 rounded-2xl pointer-events-none" />
        
        <CardHeader className="p-4 relative z-10">
          <CardTitle className="text-lg font-semibold text-white max-h-[25vh] overflow-y-auto [&_*]:![color:inherit] [&_*]:!bg-transparent">
             <span dangerouslySetInnerHTML={createMarkup(questionData.text?.content || "Question Submitted")} />
          </CardTitle>
          <CardDescription className="text-white/70">You have used all your attempts.</CardDescription>
        </CardHeader>
        <CardContent className="text-center py-6 relative z-10">
          <div className="flex items-center justify-center w-16 h-16 bg-yellow-400/20 border border-yellow-300/30 rounded-full backdrop-blur-sm mx-auto mb-4">
            <Hourglass className="size-8 text-yellow-400" />
          </div>
          <p className="text-lg font-medium text-white/80">
            Waiting for the presenter to move to the next slide...
          </p>
        </CardContent>
        <CardFooter className="p-4 relative z-10">
          <p className="text-xs text-white/60 text-right w-full">
            Attempts: {submissionCount} / {studentAttemptsAllowed}
          </p>
        </CardFooter>
      {showLiveWordCloud && (
        <LiveWordCloud sessionId={sessionId} slideId={slideId} pushedSnapshot={liveWordCloud} />
      )}
      </Card>
    );
  }

  return (
    <Card className="w-full max-w-2xl mx-auto glassmorphism-container my-4 relative overflow-hidden">
      {/* Blue accent gradient overlay for active state */}
      <div className="absolute inset-0 bg-gradient-to-r from-blue-900/20 to-cyan-900/15 rounded-2xl pointer-events-none" />
      
      <CardHeader className="p-4 relative z-10">
        <div className="flex items-start justify-between gap-4">
          <CardTitle className="text-lg font-semibold text-white max-h-[25vh] overflow-y-auto flex-1 min-w-0 [&_*]:![color:inherit] [&_*]:!bg-transparent">
            <span dangerouslySetInnerHTML={createMarkup(questionData.text?.content || "Question")} />
          </CardTitle>
          {/* Countdown Timer */}
          {defaultSecondsForQuestion > 0 && !isTimerExpired && (
            <CountdownTimer
              secondsRemaining={secondsRemaining}
              totalSeconds={defaultSecondsForQuestion}
              isExpired={isTimerExpired}
            />
          )}
        </div>
      </CardHeader>
      {/* On phones the page scrolls (no nested scroll box); on larger screens the options scroll inside */}
      <CardContent className="space-y-3 p-4 pt-0 sm:max-h-[45vh] sm:overflow-y-auto relative z-10">
        {currentQuestionCategory === 'multiple_choice' ? (
          sortedOptions.length > 0 ? (
            isMultipleChoice ? (
              // MCQM: plain div wrapper — Checkbox handles its own state; RadioGroup is semantically wrong here
              <div className="space-y-3">
                {sortedOptions.map((option: Option) => (
                  <div
                    key={option.id}
                    className={`flex items-center space-x-3 p-3 rounded-xl border transition-all duration-300 ease-out backdrop-blur-sm
                                ${selectedOptionIds.includes(option.id) ? 'border-orange-400/50 bg-orange-900/40 ring-2 ring-orange-400/30' : 'border-white/30 bg-black/40 hover:border-white/40 hover:bg-black/50'}
                                ${(!canAttempt || isSubmitting) ? 'opacity-70 cursor-not-allowed' : 'cursor-pointer hover:scale-105'}`}
                  >
                    <Checkbox
                      id={`option-${option.id}`}
                      checked={selectedOptionIds.includes(option.id)}
                      onCheckedChange={() => canAttempt && !isSubmitting && handleOptionChange(option.id)}
                      disabled={!canAttempt || isSubmitting}
                      className="size-4"
                    />
                    <Label htmlFor={`option-${option.id}`} className={`flex-1 text-sm font-medium ${(!canAttempt || isSubmitting) ? 'text-white/50' : 'text-white'} cursor-pointer [&_*]:![color:inherit] [&_*]:!bg-transparent`}
                      dangerouslySetInnerHTML={createMarkup(option.text.content || `Option ${option.option_order || ''}`)}
                    />
                  </div>
                ))}
              </div>
            ) : (
              // MCQS: RadioGroup ensures only one option is selected at a time
              <RadioGroup
                onValueChange={(value: string) => handleOptionChange(value)}
                value={selectedOptionIds[0] || ''}
                disabled={!canAttempt || isSubmitting}
                className="space-y-3"
              >
                {sortedOptions.map((option: Option) => (
                  <label
                    key={option.id}
                    htmlFor={`option-${option.id}`}
                    className={`flex items-center space-x-3 p-3 rounded-xl border transition-all duration-300 ease-out backdrop-blur-sm
                                ${selectedOptionIds.includes(option.id) ? 'border-orange-400/50 bg-orange-900/40 ring-2 ring-orange-400/30' : 'border-white/30 bg-black/40 hover:border-white/40 hover:bg-black/50'}
                                ${(!canAttempt || isSubmitting) ? 'opacity-70 cursor-not-allowed' : 'cursor-pointer hover:scale-105'}`}
                  >
                    <RadioGroupItem
                      value={option.id}
                      id={`option-${option.id}`}
                      className="size-4 border-slate-400 data-[state=checked]:border-primary data-[state=checked]:text-primary focus:ring-primary"
                    />
                    <span className={`flex-1 text-sm font-medium ${(!canAttempt || isSubmitting) ? 'text-white/50' : 'text-white'} cursor-pointer [&_*]:![color:inherit] [&_*]:!bg-transparent`}
                      dangerouslySetInnerHTML={createMarkup(option.text.content || `Option ${option.option_order || ''}`)}
                    />
                  </label>
                ))}
              </RadioGroup>
            )
          ) : (
            <p className="text-white/60 text-center py-4">No options available for this question.</p>
          )
        ) : currentQuestionCategory === 'text_input' ? (
          upperQuestionType === 'ONE_WORD' || isNumeric ? (
            <GlassmorphismInput 
              type={isNumeric ? 'number' : 'text'}
              inputMode={isNumeric ? 'decimal' : undefined}
              placeholder={`Your ${isNumeric ? 'numerical' : 'one word'} answer`}
              maxLength={TEXT_ANSWER_MAX_LENGTH}
              value={textAnswer}
              onChange={(e: React.ChangeEvent<HTMLInputElement>) => setTextAnswer(e.target.value)}
              disabled={!canAttempt || isSubmitting}
              className="mt-2 bg-black/40 border-white/30 text-white placeholder:text-white/70"
            />
          ) : upperQuestionType === 'LONG_ANSWER' ? (
            <Textarea 
              placeholder="Your detailed answer..."
              maxLength={TEXT_ANSWER_MAX_LENGTH}
              value={textAnswer}
              onChange={(e: React.ChangeEvent<HTMLTextAreaElement>) => setTextAnswer(e.target.value)}
              disabled={!canAttempt || isSubmitting}
              className="mt-2 min-h-[100px] bg-black/40 border border-white/30 text-white placeholder:text-white/70 focus:border-orange-400/50 focus:ring-orange-400/25 backdrop-blur-sm transition-all duration-300 ease-out hover:bg-black/50"
              rows={4}
            />
          ) : null
        ) : (
          <p className="text-white/60 text-center py-4">This question type can't be answered here yet.</p>
        )}

        {error && (
          <div className="bg-red-500/20 border border-red-400/30 rounded-lg px-3 py-2 backdrop-blur-sm">
            <p className="text-sm font-medium text-red-300">{error}</p>
          </div>
        )}
        <p className="text-xs text-white/60 text-right">
          Attempts: {submissionCount} / {studentAttemptsAllowed}
        </p>
      </CardContent>
      <CardFooter className="p-4 relative z-10">
        <Button
          onClick={handleSubmit}
          disabled={!canAttempt || isSubmitting || isTimerExpired ||
            (currentQuestionCategory === 'multiple_choice' ? selectedOptionIds.length === 0 : false) ||
            (currentQuestionCategory === 'text_input' ? !textAnswer.trim() : false) ||
            (currentQuestionCategory === 'unknown')
          }
          className="w-full sm:w-auto sm:ml-auto h-10 rounded-xl bg-gradient-to-r from-green-600 to-emerald-700 hover:from-green-700 hover:to-emerald-800 text-white font-semibold backdrop-blur-sm transition-all duration-300 ease-out hover:scale-105 shadow-lg shadow-green-500/25 border-0"
        >
          {isSubmitting ? (
            <Loader2 className="mr-2 size-4 animate-spin" />
          ) : (
            <Send className="mr-2 size-4" />
          )}
          Submit Answer
        </Button>
      </CardFooter>
      {showLiveWordCloud && (
        <LiveWordCloud sessionId={sessionId} slideId={slideId} pushedSnapshot={liveWordCloud} />
      )}
    </Card>
  );
};