// src/components/game/GameQuestion.tsx
// One visit of a question slide in Game Show: get ready (3-2-1 synced to answer_open_at) → answer →
// locked in (server-acknowledged) → time's up (QUESTION_CLOSED / timer) → result (QUESTION_RESULT).
// Keyed by visit in the parent, so moving back to a question starts fresh while a reconnect does not.
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { haptic } from '@/game-theme';
import type { AddedQuestion, Slide, UserSession } from '@/types';
import { LiveWordCloud } from '@/components/LiveWordCloud';
import { submitGameResponse } from '@/services/gameShowApi';
import {
    EMPTY_GAME_STATE,
    htmlToText,
    loadLockedAnswer,
    questionKindOf,
    questionNumbers,
    saveLockedAnswer,
    sortOptions,
    type LockedAnswer,
} from '@/lib/gameShow';
import { useGameShow } from './GameShowContext';
import { AnswerTile, MiniTile, isGridLayout } from './GameTiles';
import { GameResultView } from './GameResultView';

const TEXT_ANSWER_MAX_LENGTH = 2000;
const ONE_WORD_MAX_LENGTH = 60;
const GET_READY_RETRY_MS = 700;
const GET_READY_ERROR = /get ready/i;
const TIME_UP_ERROR = /time's up|time limit/i;
const ATTEMPTS_USED_ERROR = /attempt limit|no more attempts/i;
const CLOSED_ERROR = /no longer open|not live|finished|not found|not a question|not started/i;

type Stage = 'intro' | 'open' | 'expired';
interface ClockSnap {
    stage: Stage;
    count: number; // get-ready seconds left (intro)
    left: number; // answer seconds left (open, with a time limit)
}

/**
 * Server-clock phase of this question. React state changes at most once a second (stage / whole
 * seconds); the timer bar is driven through --gt-progress on the element at 4 Hz, outside React.
 */
function useQuestionClock(openAt: number | null, limitSec: number, offsetMs: number, stepped: boolean) {
    const localStartRef = useRef(Date.now());
    const barRef = useRef<HTMLElement | null>(null);

    const compute = useCallback((): ClockSnap & { progress: number } => {
        const serverClock = openAt !== null;
        const now = Date.now() + (serverClock ? offsetMs : 0);
        const start = serverClock ? openAt : localStartRef.current;
        if (now < start) return { stage: 'intro', count: Math.max(1, Math.ceil((start - now) / 1000)), left: limitSec, progress: 1 };
        if (limitSec <= 0) return { stage: 'open', count: 0, left: 0, progress: 1 };
        const leftMs = limitSec * 1000 - (now - start);
        if (leftMs <= 0) return { stage: 'expired', count: 0, left: 0, progress: 0 };
        const left = Math.ceil(leftMs / 1000);
        return { stage: 'open', count: 0, left, progress: stepped ? left / limitSec : leftMs / (limitSec * 1000) };
    }, [openAt, limitSec, offsetMs, stepped]);

    const [snap, setSnap] = useState<ClockSnap>(() => {
        const c = compute();
        return { stage: c.stage, count: c.count, left: c.left };
    });

    useEffect(() => {
        let id: number | undefined;
        const tick = () => {
            const c = compute();
            barRef.current?.style.setProperty('--gt-progress', c.progress.toFixed(4));
            setSnap((prev) => (prev.stage === c.stage && prev.count === c.count && prev.left === c.left ? prev : { stage: c.stage, count: c.count, left: c.left }));
            if (c.stage === 'expired' && id !== undefined) {
                window.clearInterval(id);
                id = undefined;
            }
        };
        tick();
        if (compute().stage !== 'expired') id = window.setInterval(tick, 250);
        return () => {
            if (id !== undefined) window.clearInterval(id);
        };
    }, [compute]);

    const attachBar = useCallback(
        (el: HTMLElement | null) => {
            barRef.current = el;
            el?.style.setProperty('--gt-progress', compute().progress.toFixed(4));
        },
        [compute]
    );

    return { snap, attachBar };
}

interface GameQuestionProps {
    sessionState: UserSession;
    slide: Slide;
    question: AddedQuestion;
    visitKey: string;
}

type View = 'getready' | 'answer' | 'locked' | 'timeup' | 'result';

export const GameQuestion: React.FC<GameQuestionProps> = ({ sessionState, slide, question, visitKey }) => {
    const { theme, play, setAnswering, announce } = useGameShow();
    const copy = theme.copy;
    const data = sessionState.sessionData!;
    const game = sessionState.game ?? EMPTY_GAME_STATE;
    const sessionId = sessionState.sessionId;

    const kind = questionKindOf(question);
    const isMcq = kind === 'MCQS' || kind === 'MCQM';
    const isOpenEnded = kind === 'ONE_WORD' || kind === 'LONG_ANSWER';
    const options = useMemo(() => sortOptions(question.options), [question.options]);
    const optionTexts = useMemo(
        () => options.map((o, i) => htmlToText(o.text?.content) || `Option ${String.fromCharCode(65 + (i % 26))}`),
        [options]
    );
    // Clarity keeps big stacked tiles (its larger type + pattern stripe don't fit a 2×2 on phones)
    const grid = isMcq && theme.id !== 'clarity' && isGridLayout(options, optionTexts);
    // "Phones show answer buttons only" (projector classroom): choice questions show just the shape
    // buttons in a 2-column pad; the question and option text stay on the big screen.
    const buttonsOnly = data.phone_buttons_only === true && isMcq && options.length > 0;

    // CURRENT_SLIDE game fields count only for this slide and this opening of it
    const slideStart = data.slide_start_timestamp ?? null;
    const gameSlide =
        game.slide && game.slide.slideIndex === data.current_slide_index && (game.slide.answerOpenAt === null || game.slide.answerOpenAt === slideStart)
            ? game.slide
            : null;
    // On Game Show question slides slide_start_timestamp == answer_open_at (contract §5)
    const openAt = gameSlide?.answerOpenAt ?? slideStart;
    const limitSec = Math.max(0, data.default_seconds_for_question || 0);
    const attemptsAllowed = Math.max(1, data.student_attempts || 1);
    const deckNumbers = useMemo(() => questionNumbers(data, slide.id), [data, slide.id]);
    const questionNumber = gameSlide?.questionNumber ?? deckNumbers.number;
    const totalQuestions = gameSlide?.totalQuestions ?? deckNumbers.total;
    const questionLabel = questionNumber && totalQuestions ? `Question ${questionNumber} of ${totalQuestions}` : 'Question';
    const phaseClosed = gameSlide?.phase === 'CLOSED' || gameSlide?.phase === 'REVEALED' || gameSlide?.phase === 'PODIUM';
    const closedEvent = game.closed?.visitKey === visitKey;
    const result = game.result && game.result.visitKey === visitKey ? game.result : null;

    const { snap, attachBar } = useQuestionClock(openAt, limitSec, sessionState.clockOffsetMs, theme.id === 'clarity');

    const [locked, setLocked] = useState<LockedAnswer | null>(() => loadLockedAnswer(sessionId, visitKey));
    const [changing, setChanging] = useState(false);
    const [selected, setSelected] = useState<string[]>([]);
    const [text, setText] = useState('');
    const [sending, setSending] = useState(false);
    const sendingRef = useRef(false);
    const mountedRef = useRef(true);
    const [note, setNote] = useState<{ kind: 'info' | 'error'; text: string } | null>(null);
    const [serverClosed, setServerClosed] = useState<'timeup' | 'closed' | null>(null);

    useEffect(() => {
        mountedRef.current = true;
        return () => {
            mountedRef.current = false;
        };
    }, []);

    const isClosed = closedEvent || phaseClosed || serverClosed !== null;
    const expired = snap.stage === 'expired';
    let view: View;
    if (result) view = 'result';
    else if (locked && (!changing || isClosed || expired)) view = 'locked';
    // A last-second answer still in flight stays on the answer screen until the server replies
    // (otherwise "Time's up / No answer" flashes before "Answer locked in")
    else if ((isClosed || expired) && !sending) view = 'timeup';
    else if (snap.stage === 'intro') view = 'getready';
    else view = 'answer';

    // Avatar changes are off while answering
    useEffect(() => {
        setAnswering(view === 'getready' || view === 'answer');
    }, [view, setAnswering]);
    useEffect(() => () => setAnswering(false), [setAnswering]);

    // Countdown / go / last-5 / time's-up cues. Haptics always; play() is silent unless phone_sounds.
    const prevRef = useRef<{ view: View; count: number; left: number } | null>(null);
    useEffect(() => {
        const prev = prevRef.current;
        prevRef.current = { view, count: snap.count, left: snap.left };
        if (view === 'getready') {
            if (!prev || prev.view !== 'getready' || prev.count !== snap.count) {
                haptic('tick');
                const total = Math.max(snap.count, data.get_ready_seconds ?? 3, 1);
                play('countdown_tick', { intensity: total <= 1 ? 1 : Math.min(1, Math.max(0, (total - snap.count) / (total - 1))) });
                if (!prev || prev.view !== 'getready') announce(`${questionLabel}. ${copy.getReady}`);
            }
        } else if (view === 'answer') {
            if (prev?.view === 'getready' || !prev) {
                if (prev) {
                    play('go');
                    haptic('tap');
                }
                announce(`${copy.go} ${limitSec > 0 ? `${snap.left} seconds.` : ''}`);
            } else if (prev.view === 'answer' && prev.left !== snap.left && limitSec > 0 && snap.left > 0 && snap.left <= 5) {
                play('last5_tick');
                haptic('tick');
                if (snap.left === 5) announce('5 seconds left');
            }
        } else if (view === 'timeup') {
            if (prev && (prev.view === 'answer' || prev.view === 'getready')) {
                play('time_up');
                haptic('wrong');
                announce(copy.timeUp);
            }
        } else if (view === 'locked') {
            if (prev && prev.view !== 'locked') announce('Answer locked in');
        }
        // cues follow view / whole-second changes only
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [view, snap.count, snap.left]);

    const elapsedNow = () => (openAt !== null ? Math.max(0, Date.now() + sessionState.clockOffsetMs - openAt) : null);

    const submit = async (optionIds: string[], answerText: string, retry = 0): Promise<void> => {
        if (sendingRef.current && retry === 0) return;
        if (isMcq && optionIds.length === 0) {
            setNote({ kind: 'info', text: 'Pick an answer first.' });
            return;
        }
        const trimmed = answerText.trim();
        if (!isMcq) {
            if (!trimmed) {
                setNote({ kind: 'info', text: 'Type your answer first.' });
                return;
            }
            if (kind === 'NUMERIC' && !Number.isFinite(Number(trimmed))) {
                setNote({ kind: 'info', text: 'Please enter a number, like 42 or -3.5.' });
                return;
            }
        }
        sendingRef.current = true;
        setSending(true);
        setNote(null);
        const elapsedMs = elapsedNow();
        const res = await submitGameResponse(sessionId, slide.id, {
            username: sessionState.username,
            participant_token: sessionState.participantToken,
            // The server measures the time itself; sent only for older servers (as in the classic quiz)
            time_to_response_millis: elapsedMs ?? 0,
            response_type: kind === 'NUMERIC' ? 'NUMERIC' : (question.question_type ?? '').toUpperCase(),
            selected_option_ids: isMcq ? optionIds : null,
            text_answer: isMcq ? null : trimmed.slice(0, TEXT_ANSWER_MAX_LENGTH),
        });
        if (!mountedRef.current) return;
        if (res.ok) {
            const next: LockedAnswer = {
                optionIds: isMcq ? optionIds : [],
                text: isMcq ? '' : trimmed,
                elapsedMs,
                attempts: (locked?.attempts ?? 0) + 1,
                quip: locked?.quip ?? Math.floor(Math.random() * 1000),
            };
            setLocked(next);
            saveLockedAnswer(sessionId, visitKey, next);
            setChanging(false);
            haptic('lock');
            play('lock_in');
        } else if (GET_READY_ERROR.test(res.message) && retry < 2) {
            // The phone clock ran a little ahead: answers open in a moment, so send again shortly
            setNote({ kind: 'info', text: res.message });
            await new Promise((r) => window.setTimeout(r, GET_READY_RETRY_MS));
            if (mountedRef.current) await submit(optionIds, answerText, retry + 1);
            return;
        } else if (GET_READY_ERROR.test(res.message)) {
            setNote({ kind: 'info', text: res.message }); // still early after retries: a gentle note, tap again
        } else if (TIME_UP_ERROR.test(res.message)) {
            setServerClosed('timeup');
        } else if (ATTEMPTS_USED_ERROR.test(res.message)) {
            const already: LockedAnswer = locked ?? { optionIds: [], text: '', elapsedMs: null, attempts: attemptsAllowed, quip: 0 };
            setLocked({ ...already, attempts: attemptsAllowed });
            setChanging(false);
        } else if (CLOSED_ERROR.test(res.message)) {
            setServerClosed('closed');
        } else {
            setNote({ kind: 'error', text: res.message });
        }
        sendingRef.current = false;
        setSending(false);
    };

    const onTile = (optionId: string) => {
        if (sendingRef.current) return;
        haptic('tap');
        if (kind === 'MCQM') {
            setNote(null);
            setSelected((prev) => (prev.includes(optionId) ? prev.filter((id) => id !== optionId) : [...prev, optionId]));
            return;
        }
        // Single choice: a tap is the answer
        setSelected([optionId]);
        void submit([optionId], '');
    };

    const startChange = () => {
        setSelected(locked?.optionIds ?? []);
        setText(locked?.text ?? '');
        setNote(null);
        setChanging(true);
    };

    const chips = (
        <div className="gs-row">
            <span className="gt-chip">{questionLabel}</span>
        </div>
    );

    const cloud = isOpenEnded && view !== 'getready' ? (
        <div className="gs-cloud" key="cloud">
            <LiveWordCloud
                sessionId={sessionId}
                slideId={slide.id}
                pushedSnapshot={sessionState.wordCloud?.slide_id === slide.id ? sessionState.wordCloud : null}
            />
        </div>
    ) : null;

    let content: React.ReactNode = null;

    if (view === 'getready') {
        content = (
            <>
                <div className="gs-row is-center">
                    <span className="gt-chip">{questionLabel}</span>
                </div>
                <p className="gt-heading gs-subtitle">{copy.getReady}</p>
                <div className="gs-count-wrap">
                    <span className="gt-count-big gs-count" key={snap.count} aria-hidden="true">
                        {snap.count}
                    </span>
                </div>
                <p className="gs-small gt-muted">Answers open in a moment. Eyes on the big screen!</p>
            </>
        );
    } else if (view === 'answer') {
        const urgent = limitSec > 0 && snap.left <= 5;
        const busy = sending;
        let inputs: React.ReactNode;
        if (isMcq) {
            inputs =
                options.length === 0 ? (
                    <p className="gs-note">This question has no options. Look at the big screen.</p>
                ) : (
                    <>
                        {kind === 'MCQM' ? <p className="gs-small gt-muted">Tick every right answer, then press Submit.</p> : null}
                        <div
                            className={`gs-tiles${grid || buttonsOnly ? ' is-grid' : ''}${options.length <= 4 || buttonsOnly ? ' is-fill' : ''}${buttonsOnly ? ' is-buttons' : ''}`}
                            role="group"
                            aria-label="Answer options"
                        >
                            {options.map((o, i) => {
                                const picked = selected.includes(o.id);
                                const stateClass =
                                    kind === 'MCQM' ? (picked ? 'is-selected' : '') : busy ? (picked ? 'is-selected' : 'is-dimmed') : '';
                                return (
                                    <AnswerTile
                                        key={o.id}
                                        index={i}
                                        option={o}
                                        text={optionTexts[i] ?? ''}
                                        stateClass={stateClass}
                                        multi={kind === 'MCQM'}
                                        checked={picked}
                                        busy={busy}
                                        onPress={() => onTile(o.id)}
                                        glyphOnly={buttonsOnly}
                                    />
                                );
                            })}
                        </div>
                        {kind === 'MCQM' ? (
                            <button
                                type="button"
                                className="gt-btn-primary gs-wide"
                                disabled={busy || selected.length === 0}
                                onClick={() => void submit(selected, '')}
                            >
                                {busy ? 'Sending…' : selected.length > 0 ? `Submit (${selected.length} picked)` : 'Submit'}
                            </button>
                        ) : busy ? (
                            <p className="gs-small gt-muted" aria-live="polite">
                                Sending…
                            </p>
                        ) : null}
                    </>
                );
        } else if (kind === 'NUMERIC') {
            inputs = (
                <form
                    className="gs-stack gs-stretch"
                    onSubmit={(e) => {
                        e.preventDefault();
                        void submit([], text);
                    }}
                >
                    <label className="sr-only" htmlFor={`gs-num-${slide.id}`}>
                        Your number
                    </label>
                    <div className="gs-input-row">
                        <button
                            type="button"
                            className="gt-btn gs-sign-btn"
                            aria-label="Switch between plus and minus"
                            onClick={() => setText((t) => (t.startsWith('-') ? t.slice(1) : `-${t}`))}
                            disabled={busy}
                        >
                            ±
                        </button>
                        <input
                            id={`gs-num-${slide.id}`}
                            className="gs-answer-input gt-num"
                            type="text"
                            inputMode="decimal"
                            autoComplete="off"
                            enterKeyHint="send"
                            placeholder="Type a number"
                            maxLength={40}
                            value={text}
                            disabled={busy}
                            onChange={(e) => setText(e.target.value.replace(',', '.').replace(/[^0-9.\-eE+]/g, ''))}
                        />
                    </div>
                    <button type="submit" className="gt-btn-primary gs-wide" disabled={busy || !text.trim()}>
                        {busy ? 'Sending…' : 'Submit'}
                    </button>
                </form>
            );
        } else if (kind === 'ONE_WORD' || kind === 'LONG_ANSWER') {
            const long = kind === 'LONG_ANSWER';
            inputs = (
                <form
                    className="gs-stack gs-stretch"
                    onSubmit={(e) => {
                        e.preventDefault();
                        void submit([], text);
                    }}
                >
                    <label className="sr-only" htmlFor={`gs-text-${slide.id}`}>
                        {long ? 'Your answer' : 'Your one-word answer'}
                    </label>
                    {long ? (
                        <textarea
                            id={`gs-text-${slide.id}`}
                            className="gs-answer-input"
                            placeholder="Type your answer…"
                            maxLength={TEXT_ANSWER_MAX_LENGTH}
                            value={text}
                            disabled={busy}
                            rows={5}
                            onChange={(e) => setText(e.target.value)}
                        />
                    ) : (
                        <input
                            id={`gs-text-${slide.id}`}
                            className="gs-answer-input"
                            type="text"
                            autoComplete="off"
                            autoCapitalize="off"
                            enterKeyHint="send"
                            placeholder="One word"
                            maxLength={ONE_WORD_MAX_LENGTH}
                            value={text}
                            disabled={busy}
                            onChange={(e) => setText(e.target.value)}
                        />
                    )}
                    {long ? (
                        <p className="gs-counter" aria-hidden="true">
                            {text.length} / {TEXT_ANSWER_MAX_LENGTH}
                        </p>
                    ) : null}
                    <button type="submit" className="gt-btn-primary gs-wide" disabled={busy || !text.trim()}>
                        {busy ? 'Sending…' : 'Submit'}
                    </button>
                </form>
            );
        } else {
            inputs = <p className="gs-note">This question type is answered on the big screen. Watch the presenter!</p>;
        }

        content = (
            <>
                {/* One line for the question number and the timer, so the question keeps its space */}
                <div className="gs-qhead">
                    <span className="gt-chip">{questionLabel}</span>
                    {limitSec > 0 ? (
                        <>
                            <span ref={attachBar} className={`gt-timer-bar${urgent ? ' is-urgent' : ''}`} aria-hidden="true" />
                            <span className={`gs-timer-num${urgent ? ' is-urgent' : ''}`} role="timer" aria-label={`${snap.left} seconds left`}>
                                {snap.left} s
                            </span>
                        </>
                    ) : null}
                </div>
                {buttonsOnly ? (
                    <p className="gs-buttons-hint">The question is on the big screen. Tap the matching shape.</p>
                ) : (
                    <h2 className="gs-question gs-rich" dangerouslySetInnerHTML={{ __html: question.text?.content || 'Question' }} />
                )}
                {inputs}
                {note ? (
                    <p className={`gs-note${note.kind === 'error' ? ' is-error' : ''}`} role={note.kind === 'error' ? 'alert' : 'status'}>
                        {note.text}
                    </p>
                ) : null}
            </>
        );
    } else if (view === 'locked' && locked) {
        const quips = copy.lockedIn.length > 0 ? copy.lockedIn : ['Answer is in.'];
        const waiting = copy.waiting.length > 0 ? copy.waiting : ['Waiting for the others…'];
        const canChange = attemptsAllowed > locked.attempts && !isClosed && !expired;
        const mine = options.map((o, i) => ({ o, i })).filter(({ o }) => locked.optionIds.includes(o.id));
        content = (
            <>
                {chips}
                <div className="gs-stack">
                    <span className="gs-badge is-success gt-animate-pop-in" aria-hidden="true">
                        ✓
                    </span>
                    <h2 className="gt-heading gs-title">Answer locked in</h2>
                    {locked.elapsedMs !== null ? (
                        <p className="gs-text gt-muted">
                            in <span className="gt-num">{(locked.elapsedMs / 1000).toFixed(1)}</span> s
                        </p>
                    ) : null}
                    <p className="gs-subtitle gt-accent">{quips[locked.quip % quips.length]}</p>
                </div>
                {mine.length > 0 ? (
                    <div className="gs-tiles is-compact" role="list" aria-label="Your answer">
                        {mine.map(({ o, i }) => (
                            <MiniTile key={o.id} index={i} option={o} text={optionTexts[i] ?? ''} stateClass="is-selected" srPrefix="Your answer" />
                        ))}
                    </div>
                ) : locked.text ? (
                    <p className="gs-note">
                        Your answer: <strong>{locked.text.length > 140 ? `${locked.text.slice(0, 140)}…` : locked.text}</strong>
                    </p>
                ) : null}
                <p className="gs-small gt-muted gs-center-text">
                    {isClosed || expired ? 'Answers are closed. Results coming up…' : waiting[locked.quip % waiting.length]}
                </p>
                {canChange ? (
                    <button type="button" className="gt-btn gs-wide" onClick={startChange}>
                        Change answer ({attemptsAllowed - locked.attempts} {attemptsAllowed - locked.attempts === 1 ? 'try' : 'tries'} left)
                    </button>
                ) : null}
            </>
        );
    } else if (view === 'timeup') {
        content = (
            <div className="gs-stack">
                <span className="gs-badge" aria-hidden="true">
                    ⏱
                </span>
                <h2 className="gt-heading gs-title">{serverClosed === 'closed' ? 'This question is closed' : copy.timeUp}</h2>
                <p className="gs-text gt-muted">No answer this time. Get ready for the next one!</p>
                <p className="gs-small gt-muted">{copy.waiting[0] ?? 'Waiting for the others…'}</p>
            </div>
        );
    } else if (view === 'result' && result) {
        content = (
            <GameResultView
                result={result}
                celebrationKey={`${sessionId}:${visitKey}`}
                kind={kind}
                options={options}
                optionTexts={optionTexts}
                mine={locked}
            />
        );
    }

    const centered = view === 'getready' || view === 'timeup' || view === 'result';
    return (
        <div
            className={`gs-screen${centered ? ' is-center' : ''}`}
            data-view={view}
            data-result={view === 'result' && result ? result.result : undefined}
        >
            <React.Fragment key={view}>{content}</React.Fragment>
            {cloud}
        </div>
    );
};
