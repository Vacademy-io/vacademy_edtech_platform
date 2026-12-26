// src/components/game/GameShowController.tsx
// Learner phone for game_mode GAME_SHOW: themed shell (GameThemeRoot + phone background), header
// with avatar + connection + sound, and the screen for the current phase. CLASSIC never renders this.
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { GameAvatarView, GameBackground, GameConfetti, GameSoundControls, GameSoundEngine, GameThemeRoot, resolveGameTheme } from '@/game-theme';
import type { GameMoment } from '@/game-theme';
import { type UserSession, isSessionEnded } from '@/types';
import { SlideRenderer } from '@/components/SlideRenderer';
import { avatarImageUrl, updateAvatar, uploadAvatarImage } from '@/services/gameShowApi';
import {
    EMPTY_GAME_STATE,
    currentVisitKey,
    displayName,
    formatPoints,
    getLastBuiltInAvatar,
    getSessionAvatar,
    loadFinal,
    loadTotal,
    saveFinal,
    saveTotal,
    storeSessionAvatar,
} from '@/lib/gameShow';
import { GameShowContext, type GameShowContextValue } from './GameShowContext';
import { GameLobby } from './GameLobby';
import { GameQuestion } from './GameQuestion';
import { GameEndScreen, GameFinalCard } from './GameFinal';
import { AvatarPickerSheet } from './AvatarPickerSheet';
import './gameShow.css';

const NOTICE_MS = 6000;
const GESTURES = ['touchend', 'click', 'keydown'] as const;

export const GameShowController: React.FC<{ sessionState: UserSession }> = ({ sessionState }) => {
    const data = sessionState.sessionData!;
    const { sessionId, inviteCode, username, participantToken } = sessionState;
    const game = sessionState.game ?? EMPTY_GAME_STATE;
    const theme = resolveGameTheme(data.theme_id);
    const phoneSounds = data.phone_sounds === true;
    const status = data.session_status;
    const ended = isSessionEnded(status);
    const visitKey = currentVisitKey(sessionState);
    const name = displayName(username);
    const imageUrl = useMemo(() => avatarImageUrl(sessionId), [sessionId]);

    // ----- sound: phones are silent unless the teacher turned phone sounds on -----
    useEffect(() => {
        GameSoundEngine.get().configure({ device: 'phone' });
    }, []);
    useEffect(() => {
        GameSoundEngine.get().setTheme(theme.id);
    }, [theme.id]);
    useEffect(() => {
        // Unlock only when phone sounds are on: on iOS an unlock can pause the learner's other audio
        if (!phoneSounds) return;
        const engine = GameSoundEngine.get();
        if (engine.isUnlocked()) return;
        function stop() {
            GESTURES.forEach((t) => document.removeEventListener(t, onGesture, { capture: true }));
        }
        function onGesture() {
            void engine.unlock();
            stop();
        }
        GESTURES.forEach((t) => document.addEventListener(t, onGesture, { capture: true, passive: true }));
        return stop;
    }, [phoneSounds]);
    const play = useCallback(
        (moment: GameMoment, opts?: { intensity?: number }) => {
            if (phoneSounds) GameSoundEngine.get().play(moment, opts);
        },
        [phoneSounds]
    );
    const themeRef = useRef(theme.id);
    useEffect(() => {
        if (themeRef.current === theme.id) return;
        themeRef.current = theme.id;
        play('theme_switch');
    }, [theme.id, play]);

    // ----- confetti, answering flag, screen-reader announcements -----
    const [confetti, setConfetti] = useState(0);
    const celebrate = useCallback(() => setConfetti((n) => n + 1), []);
    const [answering, setAnsweringState] = useState(false);
    const setAnswering = useCallback((v: boolean) => setAnsweringState(v), []);
    const [announcement, setAnnouncement] = useState('');
    // Clear first so the same text (e.g. "Answer locked in" after changing an answer) is read again.
    const announce = useCallback((text: string) => {
        setAnnouncement('');
        window.requestAnimationFrame(() => setAnnouncement(text));
    }, []);

    // ----- avatar -----
    const [avatar, setAvatar] = useState<string | null>(() => getSessionAvatar(inviteCode, username) ?? getLastBuiltInAvatar());
    const [pickerOpen, setPickerOpen] = useState(false);
    const [notice, setNotice] = useState<{ text: string; at: number } | null>(null);
    const applyAvatar = useCallback(
        (id: string) => {
            setAvatar(id);
            storeSessionAvatar(inviteCode, username, id);
        },
        [inviteCode, username]
    );
    const resetAt = game.avatarReset?.at;
    useEffect(() => {
        const reset = game.avatarReset;
        if (!reset) return;
        setAvatar(reset.avatar); // already stored by the session hook
        setNotice({ text: 'Your host gave you a new avatar.', at: reset.at });
        // reacts to each new reset only
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [resetAt]);
    useEffect(() => {
        if (!notice) return;
        const id = window.setTimeout(() => setNotice(null), NOTICE_MS);
        return () => window.clearTimeout(id);
    }, [notice]);

    const canChangeAvatar = !answering && !ended;
    useEffect(() => {
        if (!canChangeAvatar) setPickerOpen(false); // a question is starting: never cover the countdown
    }, [canChangeAvatar]);
    const openPicker = useCallback(() => {
        if (canChangeAvatar) setPickerOpen(true);
    }, [canChangeAvatar]);
    const saveBuiltIn = useCallback(
        async (id: string) => {
            const saved = await updateAvatar(sessionId, username, participantToken, id);
            applyAvatar(saved);
        },
        [sessionId, username, participantToken, applyAvatar]
    );
    const uploadPhoto = useCallback(
        async (dataUrl: string, onProgress: (p: number) => void) => {
            const saved = await uploadAvatarImage(sessionId, username, participantToken, dataUrl, onProgress);
            applyAvatar(saved);
        },
        [sessionId, username, participantToken, applyAvatar]
    );

    // ----- final card survives the session end (and a refresh after it) -----
    useEffect(() => {
        if (game.final) saveFinal(sessionId, game.final);
    }, [game.final, sessionId]);
    const finalNow = game.final && !ended && game.final.visitKey === visitKey ? game.final : null;

    // ----- Block Party: running total in a bottom score bar (kept between questions and refreshes) -----
    // Not when the host hid right / wrong on phones: a moving total would give the answer away
    const scoreBar = theme.id === 'block_party' && data.phone_show_result !== false;
    const [total, setTotal] = useState<number>(() => loadTotal(sessionId, username));
    // Each new result / podium updates it, newest event wins (scoring can go on after a mid-deck podium)
    const keepTotal = useCallback(
        (value: number | null | undefined) => {
            if (typeof value !== 'number' || !Number.isFinite(value)) return;
            setTotal(value);
            saveTotal(sessionId, username, value);
        },
        [sessionId, username]
    );
    useEffect(() => {
        keepTotal(game.result?.total_score);
    }, [game.result, keepTotal]);
    useEffect(() => {
        keepTotal(game.final?.score);
    }, [game.final, keepTotal]);

    const ctx = useMemo<GameShowContextValue>(
        () => ({ theme, phoneSounds, play, celebrate, setAnswering, imageUrl, announce }),
        [theme, phoneSounds, play, celebrate, setAnswering, imageUrl, announce]
    );

    // ----- screen for the current phase -----
    let content: React.ReactNode;
    if (ended) {
        content = (
            <GameEndScreen
                sessionId={sessionId}
                username={username}
                final={game.final ?? loadFinal(sessionId)}
                resultsShared={data.show_results_at_last_slide !== false && status !== 'CANCELLED'}
                imageUrl={imageUrl}
            />
        );
    } else if (status === 'INIT') {
        content = <GameLobby name={name} avatar={avatar} sessionTitle={data.slides?.title} onChangeAvatar={openPicker} />;
    } else if (status === 'LIVE' || status === 'STARTED' || status === 'PAUSED') {
        const slide = sessionState.currentSlide;
        if (finalNow) {
            content = (
                <div className="gs-screen is-center">
                    <GameFinalCard stats={finalNow} celebrationKey={sessionId} ended={false} />
                </div>
            );
        } else if (slide && slide.added_question && visitKey) {
            content = <GameQuestion key={visitKey} sessionState={sessionState} slide={slide} question={slide.added_question} visitKey={visitKey} />;
        } else if (slide) {
            // Non-question slides look exactly as in a classic session, inside the themed frame
            content = <SlideRenderer currentSlide={slide} sessionState={sessionState} />;
        } else {
            content = (
                <div className="gs-screen is-center">
                    <p className="gs-text gt-muted" role="status">
                        Loading the current slide…
                    </p>
                </div>
            );
        }
    } else {
        content = (
            <div className="gs-screen is-center">
                <p className="gs-text">Waiting for the host…</p>
            </div>
        );
    }

    const connectionDown = !ended && (sessionState.sseStatus === 'reconnecting' || sessionState.sseStatus === 'disconnected' || sessionState.sseStatus === 'error');
    const connectionLabel = ended
        ? 'Ended'
        : sessionState.sseStatus === 'connected'
          ? 'Live'
          : sessionState.sseStatus === 'connecting'
            ? 'Connecting'
            : sessionState.sseStatus === 'reconnecting'
              ? 'Reconnecting'
              : 'Offline';

    return (
        <GameShowContext.Provider value={ctx}>
            <GameThemeRoot themeId={theme.id} className={scoreBar ? 'gs-shell gs-has-scorebar' : 'gs-shell'}>
                <GameBackground themeId={theme.id} variant="phone" />
                <div className="gs-confetti-layer" aria-hidden="true">
                    <GameConfetti themeId={theme.id} fire={confetti} />
                </div>

                <header className="gs-header">
                    <div className="gs-header-inner">
                        {scoreBar ? <span className="gs-head-title">{data.slides?.title || 'Live session'}</span> : null}
                        <button
                            type="button"
                            className="gs-me"
                            onClick={openPicker}
                            disabled={!canChangeAvatar}
                            aria-label={canChangeAvatar ? `Change your avatar. Joined as ${name}` : `Joined as ${name}`}
                        >
                            <GameAvatarView avatar={avatar} size="md" imageUrl={imageUrl} />
                            <span className="gs-me-text">
                                <span className="gs-me-name">{name}</span>
                                <span className="gs-me-hint">{canChangeAvatar ? 'Tap to change avatar' : data.slides?.title || 'Live session'}</span>
                            </span>
                        </button>
                        <span className={`gs-conn${connectionDown ? ' is-down' : ''}`}>
                            <span className="gs-conn-dot" aria-hidden="true" />
                            {connectionLabel}
                        </span>
                        {phoneSounds ? <GameSoundControls showMusic={false} className="gs-sound-compact" /> : null}
                    </div>
                </header>

                <main className="gs-main">
                    {connectionDown ? (
                        <div className="gs-banner" role="status" aria-live="polite">
                            {sessionState.error || 'Reconnecting to the live session…'}
                        </div>
                    ) : null}
                    {content}
                </main>

                {scoreBar ? (
                    <footer className="gs-scorebar">
                        <div className="gs-scorebar-inner">
                            <button
                                type="button"
                                className="gs-scorebar-me"
                                onClick={openPicker}
                                disabled={!canChangeAvatar}
                                aria-label={canChangeAvatar ? `Change your avatar. Joined as ${name}` : `Joined as ${name}`}
                            >
                                <GameAvatarView avatar={avatar} size="md" imageUrl={imageUrl} />
                                <span className="gs-scorebar-name">{name}</span>
                            </button>
                            <span className="gs-scorebar-score gt-num" aria-label={`Score ${total}`}>
                                {formatPoints(total)}
                            </span>
                        </div>
                    </footer>
                ) : null}

                <div className="sr-only" role="status" aria-live="polite" aria-atomic="true">
                    {announcement}
                </div>

                {notice ? (
                    <div className="gs-notice" role="status">
                        <GameAvatarView avatar={avatar} size="sm" imageUrl={imageUrl} />
                        <span className="gs-notice-text">{notice.text}</span>
                        <button type="button" className="gs-icon-btn" onClick={() => setNotice(null)} aria-label="Dismiss">
                            ✕
                        </button>
                    </div>
                ) : null}

                {pickerOpen ? (
                    <AvatarPickerSheet
                        current={avatar}
                        allowUpload={data.allow_custom_avatars !== false}
                        uploadHint="Photo avatars are turned off for this session."
                        onClose={() => setPickerOpen(false)}
                        onSaveBuiltIn={saveBuiltIn}
                        onUploadPhoto={uploadPhoto}
                        imageUrl={imageUrl}
                    />
                ) : null}
            </GameThemeRoot>
        </GameShowContext.Provider>
    );
};
