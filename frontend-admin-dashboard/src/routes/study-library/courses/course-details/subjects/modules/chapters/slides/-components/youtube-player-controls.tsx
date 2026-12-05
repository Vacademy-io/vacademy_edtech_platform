import React, { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
    ArrowClockwise,
    ArrowCounterClockwise,
    CornersIn,
    CornersOut,
    Gauge,
    Pause,
    Play,
    SpeakerHigh,
    SpeakerX,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { ControlButton, formatTime } from './file-video-player';

const SKIP_SECONDS = 10;
const VOLUME_STEP = 10;
const HIDE_AFTER_MS = 2500;

const ratioAt = (element: HTMLElement | null, clientX: number): number | null => {
    const rect = element?.getBoundingClientRect();
    if (!rect || !rect.width) return null;
    return Math.min(Math.max((clientX - rect.left) / rect.width, 0), 1);
};

interface YouTubePlayerControlsProps {
    isReady: boolean;
    isPlaying: boolean;
    currentTime: number;
    duration: number;
    /** Share of the video YouTube has loaded, 0 to 1. */
    loadedFraction: number;
    /** 0 to 100, as the YouTube API reports it. */
    volume: number;
    isMuted: boolean;
    playbackRate: number;
    playbackRates: number[];
    isFullscreen: boolean;
    canFullscreen: boolean;
    blockContextMenu: boolean;
    onTogglePlay: () => void;
    /** `isFinal` is false while the handle is still being dragged. */
    onSeek: (seconds: number, isFinal: boolean) => void;
    onVolumeChange: (volume: number) => void;
    onToggleMute: () => void;
    onPlaybackRateChange: (rate: number) => void;
    onToggleFullscreen: () => void;
    /** Markers drawn on the seek bar (in-video questions). */
    children?: React.ReactNode;
}

/**
 * The whole interactive surface of the YouTube editor player, laid over the
 * iframe. YouTube's own controls are switched off, so this looks and behaves like
 * the uploaded-video player (`FileVideoPlayer`) and still works when Slide
 * Content Protection forbids touching the iframe.
 */
export function YouTubePlayerControls({
    isReady,
    isPlaying,
    currentTime,
    duration,
    loadedFraction,
    volume,
    isMuted,
    playbackRate,
    playbackRates,
    isFullscreen,
    canFullscreen,
    blockContextMenu,
    onTogglePlay,
    onSeek,
    onVolumeChange,
    onToggleMute,
    onPlaybackRateChange,
    onToggleFullscreen,
    children,
}: YouTubePlayerControlsProps) {
    const { t } = useTranslation('fileVideoPlayer');
    const rootRef = useRef<HTMLDivElement>(null);
    const seekRef = useRef<HTMLDivElement>(null);
    const volumeRef = useRef<HTMLDivElement>(null);
    const menuRef = useRef<HTMLDivElement>(null);
    const hideTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

    const [isActive, setIsActive] = useState(false);
    const [isScrubbing, setIsScrubbing] = useState(false);
    const [isAdjustingVolume, setIsAdjustingVolume] = useState(false);
    const [isMenuOpen, setIsMenuOpen] = useState(false);
    const [hoverRatio, setHoverRatio] = useState<number | null>(null);

    const canSeek = isReady && duration > 0;
    const isSilent = isMuted || volume === 0;
    const progressPct = duration > 0 ? Math.min((currentTime / duration) * 100, 100) : 0;
    const clampTime = (seconds: number) => Math.min(Math.max(seconds, 0), duration);
    // A paused video always shows its controls; a playing one only while in use.
    const isVisible = !isPlaying || isActive || isScrubbing || isAdjustingVolume || isMenuOpen;

    const reveal = useCallback(() => {
        setIsActive(true);
        if (hideTimer.current) clearTimeout(hideTimer.current);
        hideTimer.current = setTimeout(() => setIsActive(false), HIDE_AFTER_MS);
    }, []);

    useEffect(
        () => () => {
            if (hideTimer.current) clearTimeout(hideTimer.current);
        },
        []
    );

    useEffect(() => {
        if (!isMenuOpen) return undefined;
        const onPointerDown = (e: PointerEvent) => {
            if (!menuRef.current?.contains(e.target as Node)) setIsMenuOpen(false);
        };
        document.addEventListener('pointerdown', onPointerDown, true);
        return () => document.removeEventListener('pointerdown', onPointerDown, true);
    }, [isMenuOpen]);

    const seekToPointer = (clientX: number, isFinal: boolean) => {
        const ratio = ratioAt(seekRef.current, clientX);
        if (ratio !== null) onSeek(ratio * duration, isFinal);
    };

    const endScrub = (e: React.PointerEvent<HTMLDivElement>) => {
        if (!isScrubbing) return;
        setIsScrubbing(false);
        // A cancelled pointer carries no reliable position; keep the last one.
        if (e.type === 'pointercancel') onSeek(currentTime, true);
        else seekToPointer(e.clientX, true);
        // Keyboard shortcuts keep working after a drag.
        rootRef.current?.focus({ preventScroll: true });
    };

    const volumeToPointer = (clientX: number) => {
        const ratio = ratioAt(volumeRef.current, clientX);
        if (ratio !== null) onVolumeChange(Math.round(ratio * 100));
    };

    const handleKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
        if (!isReady) return;
        // Enter / Space on a focused button already press it.
        if (e.code === 'Space' && (e.target as HTMLElement).tagName === 'BUTTON') return;
        const actions: Record<string, () => void> = {
            Space: onTogglePlay,
            KeyK: onTogglePlay,
            ArrowLeft: () => canSeek && onSeek(clampTime(currentTime - SKIP_SECONDS), true),
            ArrowRight: () => canSeek && onSeek(clampTime(currentTime + SKIP_SECONDS), true),
            ArrowUp: () => onVolumeChange(Math.min((isMuted ? 0 : volume) + VOLUME_STEP, 100)),
            ArrowDown: () => onVolumeChange(Math.max((isMuted ? 0 : volume) - VOLUME_STEP, 0)),
            KeyM: onToggleMute,
            KeyF: onToggleFullscreen,
            Escape: () => setIsMenuOpen(false),
        };
        const action = actions[e.code];
        if (!action) return;
        e.preventDefault();
        action();
        reveal();
    };

    const rateLabel = (rate: number) => (rate === 1 ? t('menu.normalSpeed') : `${rate}x`);

    return (
        <div
            ref={rootRef}
            tabIndex={0}
            onKeyDown={handleKeyDown}
            onPointerMove={reveal}
            onPointerLeave={() => setIsActive(false)}
            onContextMenu={blockContextMenu ? (e) => e.preventDefault() : undefined}
            className={cn(
                'absolute inset-0 z-50 select-none outline-none',
                !isVisible && 'cursor-none'
            )}
        >
            {/* Click on the picture: play / pause. Double click: full screen. */}
            <div
                className="absolute inset-0 cursor-pointer"
                onClick={() => {
                    rootRef.current?.focus({ preventScroll: true });
                    if (isReady) onTogglePlay();
                    reveal();
                }}
                onDoubleClick={() => canFullscreen && onToggleFullscreen()}
                aria-hidden
            />

            {isReady && !isPlaying && (
                <button
                    type="button"
                    aria-label={t('controls.play')}
                    onClick={onTogglePlay}
                    className="absolute inset-0 m-auto grid size-16 place-items-center rounded-full bg-black/70 text-white shadow-lg transition-transform hover:scale-110 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-white"
                >
                    <Play size={30} weight="fill" />
                </button>
            )}

            <div
                className={cn(
                    'absolute inset-x-0 bottom-0 flex flex-col gap-1 bg-gradient-to-t from-black/90 via-black/60 to-transparent px-4 pb-2 pt-10 text-white transition-opacity duration-200',
                    isVisible ? 'opacity-100' : 'pointer-events-none opacity-0'
                )}
            >
                {/* Time runs left to right in every language, including RTL ones. */}
                <div
                    dir="ltr"
                    ref={seekRef}
                    role="slider"
                    tabIndex={canSeek ? 0 : -1}
                    aria-label={t('controls.seek')}
                    aria-valuemin={0}
                    aria-valuemax={Math.floor(duration)}
                    aria-valuenow={Math.floor(currentTime)}
                    aria-valuetext={formatTime(currentTime)}
                    aria-disabled={!canSeek}
                    onPointerDown={(e) => {
                        if (!canSeek || e.button !== 0) return;
                        e.preventDefault();
                        e.currentTarget.setPointerCapture(e.pointerId);
                        setIsScrubbing(true);
                        seekToPointer(e.clientX, false);
                    }}
                    onPointerMove={(e) => {
                        setHoverRatio(ratioAt(seekRef.current, e.clientX));
                        if (isScrubbing) seekToPointer(e.clientX, false);
                    }}
                    onPointerLeave={() => setHoverRatio(null)}
                    onPointerUp={endScrub}
                    onPointerCancel={endScrub}
                    onKeyDown={(e) => {
                        if (!canSeek || (e.key !== 'Home' && e.key !== 'End')) return;
                        e.preventDefault();
                        onSeek(e.key === 'Home' ? 0 : duration, true);
                    }}
                    className={cn(
                        'group/seek relative flex h-5 w-full touch-none items-center rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-white',
                        canSeek && 'cursor-pointer'
                    )}
                >
                    <div className="relative h-1.5 w-full overflow-hidden rounded-full bg-white/25 transition-all group-hover/seek:h-2">
                        {/* dynamic fills — runtime buffering and playback progress */}
                        <div
                            className="absolute inset-y-0 start-0 bg-white/35"
                            style={{ width: `${loadedFraction * 100}%` }}
                        />
                        <div
                            className="absolute inset-y-0 start-0 bg-primary-500"
                            style={{ width: `${progressPct}%` }}
                        />
                    </div>
                    <div
                        className={cn(
                            'pointer-events-none absolute size-4 -translate-x-1/2 rounded-full border-2 border-white bg-primary-500 shadow-md transition-transform group-hover/seek:scale-125',
                            isScrubbing && 'scale-125'
                        )}
                        // dynamic position — runtime playback progress
                        style={{ left: `${progressPct}%` }}
                    />
                    {canSeek && hoverRatio !== null && (
                        <span
                            className="pointer-events-none absolute bottom-7 -translate-x-1/2 rounded-md bg-black/90 px-2 py-1 text-xs font-semibold tabular-nums"
                            // dynamic position — follows the pointer, kept inside the bar
                            style={{ left: `clamp(24px, ${hoverRatio * 100}%, 100% - 24px)` }}
                        >
                            {formatTime(hoverRatio * duration)}
                        </span>
                    )}
                    {children}
                </div>

                <div dir="ltr" className="flex flex-wrap items-center gap-1">
                    <ControlButton
                        label={isPlaying ? t('controls.pause') : t('controls.play')}
                        onClick={onTogglePlay}
                    >
                        {isPlaying ? (
                            <Pause size={22} weight="fill" />
                        ) : (
                            <Play size={22} weight="fill" />
                        )}
                    </ControlButton>
                    <ControlButton
                        label={t('controls.rewindSeconds', { count: SKIP_SECONDS })}
                        onClick={() =>
                            canSeek && onSeek(clampTime(currentTime - SKIP_SECONDS), true)
                        }
                    >
                        <ArrowCounterClockwise size={20} weight="bold" />
                        <span className="text-xs font-semibold">{SKIP_SECONDS}</span>
                    </ControlButton>
                    <ControlButton
                        label={t('controls.forwardSeconds', { count: SKIP_SECONDS })}
                        onClick={() =>
                            canSeek && onSeek(clampTime(currentTime + SKIP_SECONDS), true)
                        }
                    >
                        <span className="text-xs font-semibold">{SKIP_SECONDS}</span>
                        <ArrowClockwise size={20} weight="bold" />
                    </ControlButton>

                    <ControlButton
                        label={isSilent ? t('controls.unmute') : t('controls.mute')}
                        onClick={onToggleMute}
                    >
                        {isSilent ? <SpeakerX size={20} /> : <SpeakerHigh size={20} />}
                    </ControlButton>
                    <div
                        ref={volumeRef}
                        onPointerDown={(e) => {
                            e.preventDefault();
                            e.currentTarget.setPointerCapture(e.pointerId);
                            setIsAdjustingVolume(true);
                            volumeToPointer(e.clientX);
                        }}
                        onPointerMove={(e) => {
                            if (isAdjustingVolume) volumeToPointer(e.clientX);
                        }}
                        onPointerUp={() => setIsAdjustingVolume(false)}
                        onPointerCancel={() => setIsAdjustingVolume(false)}
                        className="hidden h-5 w-16 cursor-pointer touch-none items-center sm:flex"
                    >
                        <div className="h-1 w-full overflow-hidden rounded-full bg-white/25">
                            {/* dynamic fill — runtime volume level */}
                            <div
                                className="h-full bg-white"
                                style={{ width: `${isSilent ? 0 : volume}%` }}
                            />
                        </div>
                    </div>

                    <span className="ms-2 text-body tabular-nums">
                        {formatTime(currentTime)} / {formatTime(duration)}
                    </span>

                    <div className="ms-auto flex items-center gap-1">
                        {/* Rendered inside the player: a portalled menu would not
                            show in full screen. */}
                        <div ref={menuRef} className="relative">
                            <ControlButton
                                label={t('menu.playbackSpeed')}
                                onClick={() => setIsMenuOpen((open) => !open)}
                                className="gap-1"
                            >
                                <Gauge size={20} />
                                <span className="text-xs font-semibold">{playbackRate}x</span>
                            </ControlButton>
                            {isMenuOpen && (
                                <div className="absolute bottom-10 end-0 flex max-h-56 w-32 flex-col overflow-y-auto rounded-md bg-black/90 p-1 shadow-lg">
                                    {playbackRates.map((rate) => (
                                        <button
                                            key={rate}
                                            type="button"
                                            onClick={() => {
                                                onPlaybackRateChange(rate);
                                                setIsMenuOpen(false);
                                            }}
                                            className={cn(
                                                'rounded-sm px-2 py-1 text-start text-caption hover:bg-white/20',
                                                rate === playbackRate && 'bg-primary-500'
                                            )}
                                        >
                                            {rateLabel(rate)}
                                        </button>
                                    ))}
                                </div>
                            )}
                        </div>
                        {canFullscreen && (
                            <ControlButton
                                label={
                                    isFullscreen
                                        ? t('controls.exitFullScreen')
                                        : t('controls.fullScreen')
                                }
                                onClick={onToggleFullscreen}
                            >
                                {isFullscreen ? <CornersIn size={20} /> : <CornersOut size={20} />}
                            </ControlButton>
                        )}
                    </div>
                </div>
            </div>
        </div>
    );
}
