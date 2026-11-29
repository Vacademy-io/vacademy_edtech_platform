import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { PointerEvent as ReactPointerEvent, ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
    ArrowCounterClockwise,
    CaretLeft,
    CaretRight,
    CheckCircle,
    CloudSlash,
    CornersIn,
    CornersOut,
    Eraser,
    HandPointing,
    Highlighter,
    PencilSimple,
    SignOut,
    Spinner,
    Trash,
    WarningCircle,
} from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { InkCanvas } from '@/components/common/class-notes/ink-canvas';
import { INK_COLORS, INK_DEFAULT_HIGHLIGHT_COLOR } from '@/components/common/class-notes/ink-model';
import type { InkStroke, InkTool } from '@/components/common/class-notes/ink-model';
import { startClassSitting } from '@/services/class-notes';
import type { StartSittingRequest, StartedSitting } from '@/services/class-notes';
import DeckPlayer from '../deck-player';
import type { DeckPlayerHost } from '../deck-player';
import { EndOfClassPanel } from './end-of-class-panel';
import { useTeachSync } from './use-teach-sync';
import type { TeachSaveStatus } from './use-teach-sync';

/**
 * Teach mode — a full-screen presenter for an animated deck with a pen layer.
 * Ink, the class position and each sitting are saved per batch (package
 * session), so the same central lecture keeps a separate record for every
 * batch that is taught from it.
 *
 * The slide itself is drawn by the normal DeckPlayer in host mode, so Teach
 * shows exactly the same builds, exits and transitions; this file adds the
 * toolbar, the ink layer (through the player's overlay slot) and the saving.
 *
 * Rendered in a portal over the whole app; nothing here runs until a teacher
 * presses Teach.
 */
export interface TeachPlayerProps {
    /** Deck prefix; `<baseUrl>manifest.json` is the manifest. */
    baseUrl: string;
    instituteId: string;
    packageSessionId: string;
    batchName: string;
    slideId: string;
    slideTitle: string;
    chapterId: string | null;
    onClose: () => void;
}

const NO_STROKES: InkStroke[] = [];
const COLOR_KEYS = ['black', 'red', 'blue', 'green', 'yellow', 'white'];
const DARK_ICON_BUTTON = 'rounded-full hover:bg-neutral-50/10';
const SWIPE_MIN_PX = 40;
const TAP_MAX_PX = 10;

type DeckCountError = 'noSlides' | 'loadFailed';

/** The server needs the deck's slide count before the sitting can open. */
async function fetchDeckSlideCount(baseUrl: string): Promise<number> {
    const base = baseUrl.endsWith('/') ? baseUrl : `${baseUrl}/`;
    const response = await fetch(`${base}manifest.json`);
    if (!response.ok) throw new Error('loadFailed');
    const manifest = (await response.json()) as { slides?: unknown[][] };
    const slides = Array.isArray(manifest.slides) ? manifest.slides : [];
    if (!slides.some((group) => Array.isArray(group) && group.length > 0)) {
        throw new Error('noSlides');
    }
    return slides.length;
}

function errorStatus(error: unknown): number | undefined {
    return (error as { response?: { status?: number } } | null)?.response?.status;
}

export default function TeachPlayer(props: TeachPlayerProps) {
    const { baseUrl, instituteId, packageSessionId, slideId, chapterId, onClose } = props;
    const { t } = useTranslation('classNotes');
    const { t: tDeck } = useTranslation('studyLibraryDeckPlayer');
    const queryClient = useQueryClient();
    const containerRef = useRef<HTMLDivElement>(null);
    const deck = useQuery({
        queryKey: ['CLASS_NOTES_DECK_SLIDE_COUNT', baseUrl],
        queryFn: () => fetchDeckSlideCount(baseUrl),
        retry: false,
        staleTime: Infinity,
    });
    const deckError: DeckCountError | null = deck.isError
        ? deck.error?.message === 'noSlides'
            ? 'noSlides'
            : 'loadFailed'
        : null;
    const [isFullscreen, setIsFullscreen] = useState(false);

    const start = useMutation({
        mutationFn: (body: StartSittingRequest) => startClassSitting(body),
    });
    const { mutate: startSitting } = start;

    const slideCount = deck.data ?? 0;
    const startBody = useMemo<StartSittingRequest | null>(
        () =>
            slideCount > 0
                ? {
                      institute_id: instituteId,
                      package_session_id: packageSessionId,
                      slide_id: slideId,
                      chapter_id: chapterId,
                      total_slides: slideCount,
                  }
                : null,
        [slideCount, instituteId, packageSessionId, slideId, chapterId]
    );

    // Open the sitting once the deck is known (the server needs the slide count).
    // The ref keeps React StrictMode's double effect from opening two sittings.
    const startedFor = useRef<StartSittingRequest | null>(null);
    useEffect(() => {
        if (!startBody || startedFor.current === startBody) return;
        startedFor.current = startBody;
        startSitting(startBody);
    }, [startBody, startSitting]);

    // Present full screen. Browsers may refuse without a fresh tap — the
    // overlay already covers the app, and the toolbar has a full-screen button.
    useEffect(() => {
        const el = containerRef.current;
        const onFs = () => setIsFullscreen(document.fullscreenElement === el);
        document.addEventListener('fullscreenchange', onFs);
        try {
            const request = el?.requestFullscreen?.();
            if (request && typeof request.catch === 'function') request.catch(() => undefined);
        } catch (e) {
            // Not allowed here; stay as an in-page overlay.
        }
        return () => {
            document.removeEventListener('fullscreenchange', onFs);
            if (el && document.fullscreenElement === el) {
                void document.exitFullscreen?.().catch(() => undefined);
            }
        };
    }, []);

    const toggleFullscreen = useCallback(() => {
        try {
            if (document.fullscreenElement) {
                void document.exitFullscreen?.().catch(() => undefined);
            } else {
                void containerRef.current?.requestFullscreen?.().catch(() => undefined);
            }
        } catch (e) {
            // Full screen is optional.
        }
    }, []);

    const close = useCallback(() => {
        void queryClient.invalidateQueries({ queryKey: ['CLASS_NOTES_LOG'] });
        onClose();
    }, [queryClient, onClose]);

    let body: ReactNode;
    if (deckError) {
        body = (
            <TeachMessage
                icon={<WarningCircle size={32} className="text-danger-500" />}
                text={tDeck(`error.${deckError}`)}
                actions={
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('player.close')}
                    </MyButton>
                }
            />
        );
    } else if (start.isError) {
        body = (
            <TeachMessage
                icon={<WarningCircle size={32} className="text-danger-500" />}
                text={
                    errorStatus(start.error) === 403
                        ? t('player.noAccess')
                        : t('player.startFailed')
                }
                actions={
                    <>
                        <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                            {t('player.close')}
                        </MyButton>
                        {errorStatus(start.error) !== 403 && startBody && (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={() => startSitting(startBody)}
                            >
                                {t('player.retry')}
                            </MyButton>
                        )}
                    </>
                }
            />
        );
    } else if (!start.data) {
        body = (
            <TeachMessage
                icon={<Spinner size={28} className="animate-spin text-neutral-300" />}
                text={t('player.starting')}
                actions={
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('player.close')}
                    </MyButton>
                }
            />
        );
    } else {
        body = (
            <TeachSession
                // A new sitting is a new session: never carry ink state across.
                key={start.data.sitting_id}
                {...props}
                started={start.data}
                isFullscreen={isFullscreen}
                onToggleFullscreen={toggleFullscreen}
                onClose={close}
            />
        );
    }

    return createPortal(
        <div
            ref={containerRef}
            role="dialog"
            aria-modal="true"
            aria-label={t('teach.button')}
            className="fixed inset-0 z-popover-above-modal flex flex-col bg-neutral-900 text-neutral-50"
        >
            {body}
        </div>,
        document.body
    );
}

function TeachMessage({
    icon,
    text,
    actions,
}: {
    icon: ReactNode;
    text: string;
    actions: ReactNode;
}) {
    return (
        <div className="flex size-full flex-col items-center justify-center gap-4 p-6 text-center">
            {icon}
            <p className="text-body text-neutral-200">{text}</p>
            <div className="flex flex-wrap items-center justify-center gap-2 rounded-lg bg-white p-2">
                {actions}
            </div>
        </div>
    );
}

interface TeachSessionProps extends TeachPlayerProps {
    started: StartedSitting;
    isFullscreen: boolean;
    onToggleFullscreen: () => void;
}

function TeachSession({
    baseUrl,
    started,
    batchName,
    slideTitle,
    isFullscreen,
    onToggleFullscreen,
    onClose,
}: TeachSessionProps) {
    const { t } = useTranslation('classNotes');
    const { t: tDeck } = useTranslation('studyLibraryDeckPlayer');
    // Resume where this batch stopped; the player clamps it if the deck changed.
    const initialIndex = Math.max(0, started.position_index || 0);
    // Where the deck is now, as reported by the player (null until it has loaded).
    const [step, setStep] = useState<{
        index: number;
        slideIndex: number;
        stepCount: number;
        slideCount: number;
    } | null>(null);
    const controls = useRef<{ go: (delta: number) => void } | null>(null);
    const [tool, setTool] = useState<InkTool>('pointer');
    const [penColor, setPenColor] = useState<string>(INK_COLORS[1] ?? INK_DEFAULT_HIGHLIGHT_COLOR);
    const [highlightColor, setHighlightColor] = useState<string>(INK_DEFAULT_HIGHLIGHT_COLOR);
    const [ending, setEnding] = useState(false);
    const sync = useTeachSync(started);
    const { reportPosition, flushSlide, flushAll, setSlideInk } = sync;

    const index = step?.index ?? initialIndex;
    const slideIndex = step?.slideIndex ?? Math.max(0, started.position_slide || 0);
    const total = step?.stepCount ?? 0;
    const slideCount = step?.slideCount ?? started.total_slides ?? 0;
    const visited = useRef<{ from: number; to: number } | null>(null);

    // The player owns navigation (and its rule that a "next" during an
    // animation just completes it); Teach only asks it to move.
    const go = useCallback((delta: number) => controls.current?.go(delta), []);

    // Every step change: remember how far the class got and save the position.
    useEffect(() => {
        if (!step) return;
        const seen = visited.current;
        visited.current = {
            from: seen ? Math.min(seen.from, step.slideIndex) : step.slideIndex,
            to: seen ? Math.max(seen.to, step.slideIndex) : step.slideIndex,
        };
        reportPosition(step.index, step.slideIndex);
    }, [step, reportPosition]);

    // Leaving a slide: save its ink now instead of waiting for the timer.
    useEffect(() => {
        return () => flushSlide(slideIndex);
    }, [slideIndex, flushSlide]);

    // Clickers and keyboards: arrows, Space, PageUp/PageDown.
    useEffect(() => {
        if (ending) return;
        const onKey = (e: KeyboardEvent) => {
            if (e.altKey || e.ctrlKey || e.metaKey) return;
            const next = e.key === 'ArrowRight' || e.key === 'PageDown' || e.key === ' ';
            const prev = e.key === 'ArrowLeft' || e.key === 'PageUp';
            if (!next && !prev) return;
            e.preventDefault();
            // Space on a focused toolbar button would also "click" it.
            const active = document.activeElement as HTMLElement | null;
            if (active && active.tagName === 'BUTTON') active.blur();
            go(next ? 1 : -1);
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [ending, go]);

    // Pointer tool: a tap moves on (a tap on the left third goes back) and a
    // swipe moves in its direction. With a drawing tool the ink layer keeps
    // every touch, so writing can never change the slide.
    const gesture = useRef<{ id: number; x: number; y: number } | null>(null);
    const onStageDown = (e: ReactPointerEvent<HTMLDivElement>) => {
        if (tool !== 'pointer' || ending) return;
        if (e.pointerType === 'mouse' && e.button !== 0) return;
        gesture.current = { id: e.pointerId, x: e.clientX, y: e.clientY };
    };
    const onStageUp = (e: ReactPointerEvent<HTMLDivElement>) => {
        const startPoint = gesture.current;
        gesture.current = null;
        if (!startPoint || startPoint.id !== e.pointerId || tool !== 'pointer' || ending) return;
        const dx = e.clientX - startPoint.x;
        const dy = e.clientY - startPoint.y;
        if (Math.abs(dx) >= SWIPE_MIN_PX && Math.abs(dx) > Math.abs(dy)) {
            go(dx < 0 ? 1 : -1);
            return;
        }
        if (Math.abs(dx) > TAP_MAX_PX || Math.abs(dy) > TAP_MAX_PX) return;
        const box = e.currentTarget.getBoundingClientRect();
        go(e.clientX - box.left < box.width / 3 ? -1 : 1);
    };

    const endClass = useCallback(() => {
        setEnding(true);
        // Always stamp the final position — this is what closes the sitting.
        reportPosition(index, slideIndex, true);
        void flushAll();
    }, [reportPosition, flushAll, index, slideIndex]);

    const strokes = sync.inkPages[slideIndex] ?? NO_STROKES;
    const onInkChange = useCallback(
        (next: InkStroke[]) => setSlideInk(slideIndex, next),
        [setSlideInk, slideIndex]
    );

    const activeColor = tool === 'hl' ? highlightColor : penColor;
    const pickColor = (color: string) => {
        if (tool === 'hl') {
            setHighlightColor(color);
        } else {
            setPenColor(color);
            if (tool !== 'pen') setTool('pen');
        }
    };

    const atStart = !step || index === 0;
    const atEnd = !step || index >= total - 1;
    const resuming = !!step && step.index > 0 && step.index === initialIndex;

    const host: DeckPlayerHost = {
        initialIndex,
        controlsRef: controls,
        onStep: setStep,
        // The ink sits inside the player's stage, on the letterboxed slide
        // rect and above the animation layers, so it stays put while builds
        // and transitions play underneath.
        renderOverlay: ({ fit }) => (
            <InkCanvas
                rect={fit ? { left: fit.l, top: fit.t, width: fit.w, height: fit.h } : null}
                strokes={strokes}
                tool={ending ? 'pointer' : tool}
                color={activeColor}
                onChange={onInkChange}
            />
        ),
    };

    return (
        <>
            {/* Header: what is being taught, to whom, and whether it is saved */}
            <div className="flex shrink-0 items-center gap-3 px-3 py-2">
                <MyButton
                    buttonType="secondary"
                    scale="medium"
                    className="border-neutral-50/30 !text-neutral-50 hover:bg-neutral-50/10 sm:min-w-0"
                    onClick={endClass}
                >
                    <SignOut size={18} />
                    {t('player.endClass')}
                </MyButton>
                <div className="min-w-0 flex-1">
                    <p className="truncate text-body font-semibold text-neutral-50">{slideTitle}</p>
                    <p className="truncate text-caption text-neutral-300">
                        {t('player.batch', { batch: batchName })}
                        {resuming && (
                            <span className="text-primary-300">
                                {' · '}
                                {t('player.resuming', { number: slideIndex + 1 })}
                            </span>
                        )}
                    </p>
                </div>
                <SaveIndicator status={sync.status} />
            </div>

            {/* The slide + ink */}
            <div
                className="relative min-h-0 flex-1 select-none"
                onPointerDown={onStageDown}
                // A mouse swipe must not start dragging the slide image.
                onDragStart={(e) => e.preventDefault()}
                onPointerUp={onStageUp}
                onPointerCancel={() => {
                    gesture.current = null;
                }}
            >
                <DeckPlayer baseUrl={baseUrl} host={host} />
            </div>

            {/* Toolbar */}
            <div className="flex shrink-0 flex-wrap items-center justify-center gap-x-1 gap-y-2 p-2">
                <ToolButton
                    label={tDeck('aria.previous')}
                    disabled={atStart}
                    onClick={() => go(-1)}
                >
                    <CaretLeft size={22} className="text-neutral-50" />
                </ToolButton>
                <span className="w-20 text-center text-body font-semibold tabular-nums text-neutral-50">
                    {t('player.slideCounter', { current: slideIndex + 1, total: slideCount })}
                </span>
                <ToolButton label={tDeck('aria.next')} disabled={atEnd} onClick={() => go(1)}>
                    <CaretRight size={22} className="text-neutral-50" />
                </ToolButton>

                <Divider />

                <ToolButton
                    label={t('tools.pointer')}
                    active={tool === 'pointer'}
                    onClick={() => setTool('pointer')}
                >
                    <HandPointing size={22} className="text-neutral-50" />
                </ToolButton>
                <ToolButton
                    label={t('tools.pen')}
                    active={tool === 'pen'}
                    onClick={() => setTool('pen')}
                >
                    <PencilSimple size={22} className="text-neutral-50" />
                </ToolButton>
                <ToolButton
                    label={t('tools.highlighter')}
                    active={tool === 'hl'}
                    onClick={() => setTool('hl')}
                >
                    <Highlighter size={22} className="text-neutral-50" />
                </ToolButton>
                <ToolButton
                    label={t('tools.eraser')}
                    active={tool === 'eraser'}
                    onClick={() => setTool('eraser')}
                >
                    <Eraser size={22} className="text-neutral-50" />
                </ToolButton>

                <Divider />

                {INK_COLORS.map((color, i) => (
                    <ToolButton
                        key={color}
                        label={t(`colors.${COLOR_KEYS[i] ?? 'black'}`)}
                        onClick={() => pickColor(color)}
                    >
                        <span
                            className={cn(
                                'block size-6 rounded-full border border-neutral-50/40',
                                activeColor === color &&
                                    tool !== 'pointer' &&
                                    tool !== 'eraser' &&
                                    'ring-2 ring-primary-400 ring-offset-2 ring-offset-neutral-900'
                            )}
                            // The swatch shows the ink colour itself — a data value, not a theme colour.
                            style={{ backgroundColor: color }}
                        />
                    </ToolButton>
                ))}

                <Divider />

                <ToolButton
                    label={t('tools.undo')}
                    disabled={!sync.canUndo(slideIndex)}
                    onClick={() => sync.undo(slideIndex)}
                >
                    <ArrowCounterClockwise size={22} className="text-neutral-50" />
                </ToolButton>
                <ToolButton
                    label={t('tools.clear')}
                    disabled={strokes.length === 0}
                    onClick={() => sync.clearSlide(slideIndex)}
                >
                    <Trash size={22} className="text-neutral-50" />
                </ToolButton>

                <Divider />

                <ToolButton
                    label={
                        isFullscreen ? tDeck('aria.exitFullScreen') : tDeck('aria.playFullScreen')
                    }
                    onClick={onToggleFullscreen}
                >
                    {isFullscreen ? (
                        <CornersIn size={22} className="text-neutral-50" />
                    ) : (
                        <CornersOut size={22} className="text-neutral-50" />
                    )}
                </ToolButton>
            </div>

            {ending && (
                <EndOfClassPanel
                    recordId={started.id}
                    initiallyShared={started.shared_with_learners}
                    batchName={batchName}
                    fromSlide={(visited.current?.from ?? slideIndex) + 1}
                    toSlide={(visited.current?.to ?? slideIndex) + 1}
                    totalSlides={slideCount}
                    status={sync.status}
                    onRetrySave={() => void flushAll()}
                    onKeepTeaching={() => setEnding(false)}
                    onDone={onClose}
                />
            )}
        </>
    );
}

function Divider() {
    return <span className="mx-1 h-6 w-px bg-neutral-50/25" aria-hidden />;
}

function ToolButton({
    label,
    active,
    disabled,
    onClick,
    children,
}: {
    label: string;
    active?: boolean;
    disabled?: boolean;
    onClick: () => void;
    children: ReactNode;
}) {
    return (
        <MyButton
            layoutVariant="icon"
            scale="large"
            buttonType="text"
            aria-label={label}
            title={label}
            aria-pressed={active}
            disable={disabled}
            onClick={onClick}
            className={cn(
                DARK_ICON_BUTTON,
                active && 'bg-primary-500 hover:bg-primary-500',
                disabled && 'opacity-30'
            )}
        >
            {children}
        </MyButton>
    );
}

function SaveIndicator({ status }: { status: TeachSaveStatus }) {
    const { t } = useTranslation('classNotes');
    return (
        <span
            className="flex shrink-0 items-center gap-1 text-caption text-neutral-300"
            role="status"
            aria-live="polite"
        >
            {status === 'saved' && <CheckCircle size={16} className="text-success-400" />}
            {status === 'saving' && <Spinner size={16} className="animate-spin" />}
            {status === 'offline' && <CloudSlash size={16} className="text-warning-400" />}
            {t(`status.${status}`)}
        </span>
    );
}
