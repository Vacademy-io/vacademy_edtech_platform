import {
    useCallback,
    useEffect,
    useLayoutEffect,
    useRef,
    useState,
    type MutableRefObject,
    type ReactNode,
} from 'react';
import { useTranslation } from 'react-i18next';
import {
    CaretLeft,
    CaretRight,
    CornersIn,
    CornersOut,
    Spinner,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import {
    buildDuration,
    playEffect,
    playTransition,
    playUnder,
    prefersReducedMotion,
    type DeckBuild,
    type DeckTransition,
} from './deck-effects';

/**
 * DeckPlayer — plays a .pptx converted to build-step snapshot images
 * (ai_service render_worker /pptx-anim-jobs). Each original slide is a group of
 * ordered step images (one per click). Manifest v2 decks also carry, per click,
 * the cut-out of every animated element plus its effect (wipe, fade, fly, zoom,
 * exit…) and each slide's transition, which deck-effects replays. Older decks
 * fall back to a cross-fade within a slide and a hard cut between slides.
 *
 * `baseUrl` is the deck prefix (e.g. "https://cdn/decks/123/"); the manifest is
 * fetched from `<baseUrl>manifest.json` and image paths in it are relative.
 */
/** An animated GIF re-overlaid on the snapshot; rect is a fraction of the slide. */
interface DeckOverlay {
    url: string;
    x: number;
    y: number;
    w: number;
    h: number;
}

interface DeckManifest {
    slides: string[][];
    steps_per_slide?: number[];
    /** Real slide size (EMU). Older decks omit it — default 16:9. */
    aspect?: { w: number; h: number };
    /** [slide][step][] — GIFs visible at that build step. Older decks omit it. */
    overlays?: DeckOverlay[][][];
    /** v2: [slide][step] — how to animate INTO that step. */
    builds?: DeckBuild[][];
    /** v2: [slide] — how the slide enters (null = cut). */
    transitions?: (DeckTransition | null)[];
}

interface FlatStep {
    url: string;
    slideIndex: number;
    isSlideStart: boolean;
    overlays: DeckOverlay[];
    build?: DeckBuild;
    transition?: DeckTransition | null;
}

/** One running animation: an optional slide transition, then the click's effects. */
interface Playing {
    id: number;
    /** Outgoing slide image (transitions only). */
    outgoing?: string;
    /** Image the effects play on top of. */
    base: string;
    build?: DeckBuild;
    transition?: DeckTransition | null;
}

/** Resolve a build's relative image paths against the deck base URL. */
function toAbsBuild(b: DeckBuild | undefined, base: string): DeckBuild | undefined {
    if (!b) return undefined;
    return {
        from: b.from ? base + b.from : undefined,
        effects: (b.effects || []).map((e) => ({
            ...e,
            img: base + e.img,
            under: e.under ? base + e.under : undefined,
        })),
    };
}

/**
 * Optional hooks for a host that presents the deck with its own controls (Teach
 * mode). Leave `host` unset and the player behaves exactly as it always has.
 * With a host: the player's own pill, progress bar and click-to-advance are off,
 * and the host drives it through `controlsRef` (same `go` as the buttons, so
 * animations and "a click during an animation completes it" are unchanged).
 */
export interface DeckPlayerHost {
    /** Flat step to open on (resume). Shown as it rests — nothing is replayed. */
    initialIndex?: number;
    /** Called once the deck has loaded and after every step change. */
    onStep?: (step: {
        index: number;
        slideIndex: number;
        stepCount: number;
        slideCount: number;
    }) => void;
    /** Filled with the player's navigation while it is mounted. */
    controlsRef?: MutableRefObject<{ go: (delta: number) => void } | null>;
    /** Drawn inside the stage, above the slide and its animations (e.g. ink). */
    renderOverlay?: (stage: {
        fit: { l: number; t: number; w: number; h: number } | null;
        slideIndex: number;
    }) => ReactNode;
}

interface DeckPlayerProps {
    baseUrl: string;
    host?: DeckPlayerHost;
}

export default function DeckPlayer({ baseUrl, host }: DeckPlayerProps) {
    const hostRef = useRef(host);
    hostRef.current = host;
    const { t } = useTranslation('studyLibraryDeckPlayer');
    const [steps, setSteps] = useState<FlatStep[] | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [index, setIndex] = useState(0);
    const [isFullscreen, setIsFullscreen] = useState(false);
    const [controlsVisible, setControlsVisible] = useState(true);
    const [aspect, setAspect] = useState(16 / 9);
    // Rect of the letterboxed snapshot inside the stage. GIF overlays are fractions
    // of the SLIDE, so they must be placed against the contained image box — not the
    // stage — or they drift whenever the stage isn't exactly the slide's ratio.
    const [fit, setFit] = useState<{ l: number; t: number; w: number; h: number } | null>(null);
    const containerRef = useRef<HTMLDivElement>(null);
    const stageRef = useRef<HTMLDivElement>(null);
    const hideTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
    const [playing, setPlaying] = useState<Playing | null>(null);
    const playSeq = useRef(0);
    const incomingRef = useRef<HTMLDivElement>(null);
    const outgoingRef = useRef<HTMLImageElement>(null);
    const fxRefs = useRef<(HTMLImageElement | null)[]>([]);
    const underRefs = useRef<(HTMLImageElement | null)[]>([]);

    const base = baseUrl.endsWith('/') ? baseUrl : `${baseUrl}/`;

    // Load + flatten the manifest into an ordered list of build-step images.
    useEffect(() => {
        let cancelled = false;
        setSteps(null);
        setError(null);
        setIndex(0);

        fetch(`${base}manifest.json`)
            .then((r) => {
                if (!r.ok) throw new Error(`manifest ${r.status}`);
                return r.json();
            })
            .then((m: DeckManifest) => {
                if (cancelled) return;
                if (m.aspect?.w && m.aspect?.h) setAspect(m.aspect.w / m.aspect.h);
                const flat: FlatStep[] = [];
                (m.slides || []).forEach((group, si) => {
                    group.forEach((path, gi) => {
                        flat.push({
                            url: base + path,
                            slideIndex: si,
                            isSlideStart: gi === 0,
                            overlays: (m.overlays?.[si]?.[gi] || []).map((o) => ({
                                ...o,
                                url: base + o.url,
                            })),
                            build: toAbsBuild(m.builds?.[si]?.[gi], base),
                            transition: gi === 0 ? m.transitions?.[si] ?? null : undefined,
                        });
                    });
                });
                if (!flat.length) {
                    setError(t('error.noSlides'));
                    return;
                }
                setSteps(flat);
                // Host resume: open on the saved step as it rests (no animation).
                const startAt = Math.min(
                    flat.length - 1,
                    Math.max(0, Math.floor(hostRef.current?.initialIndex || 0))
                );
                if (startAt > 0) {
                    setIndex(startAt);
                    return;
                }
                const first = flat[0]?.build;
                if (first?.from && first.effects.length && !prefersReducedMotion()) {
                    setPlaying({ id: ++playSeq.current, base: first.from, build: first });
                }
            })
            .catch((e) => {
                if (cancelled) return;
                setError(t('error.loadFailed'));
                console.error('[DeckPlayer] manifest load failed', e);
            });

        return () => {
            cancelled = true;
        };
    }, [base, t]);

    const total = steps?.length ?? 0;
    const current = steps?.[index];
    const prev = index > 0 ? steps?.[index - 1] : undefined;
    // v1 decks (no per-effect data): cross-fade when revealing the next build
    // step of the SAME slide.
    const fade =
        !playing &&
        !current?.build &&
        !!current &&
        !current.isSlideStart &&
        !!prev &&
        prev.slideIndex === current.slideIndex;

    const go = useCallback(
        (delta: number) => {
            if (!steps) return;
            // Like PowerPoint: a click during an animation just completes it.
            if (playing && delta > 0) {
                setPlaying(null);
                return;
            }
            setPlaying(null);
            const next = Math.min(total - 1, Math.max(0, index + delta));
            if (next === index) return;
            const from = steps[index];
            const to = steps[next];
            if (!from || !to) {
                setIndex(next);
                return;
            }
            // Animate only a single step forward (jumps/back are instant, as in PowerPoint).
            if (delta === 1 && !prefersReducedMotion()) {
                const build = to.build?.effects.length ? to.build : undefined;
                if (to.isSlideStart) {
                    const transition = to.transition || undefined;
                    if (transition || build) {
                        setPlaying({
                            id: ++playSeq.current,
                            outgoing: transition ? from.url : undefined,
                            base: build?.from ?? to.url,
                            build,
                            transition,
                        });
                    }
                } else if (build) {
                    setPlaying({ id: ++playSeq.current, base: from.url, build });
                }
            }
            setIndex(next);
        },
        [steps, playing, total, index]
    );

    // Host mode (Teach): hand out navigation and report where the deck is.
    useEffect(() => {
        const controls = hostRef.current?.controlsRef;
        if (!controls) return;
        controls.current = { go };
        return () => {
            controls.current = null;
        };
    }, [go]);
    useEffect(() => {
        const step = steps?.[index];
        if (!steps || !step) return;
        hostRef.current?.onStep?.({
            index,
            slideIndex: step.slideIndex,
            stepCount: steps.length,
            slideCount: (steps[steps.length - 1]?.slideIndex ?? 0) + 1,
        });
    }, [steps, index]);

    // Run the current animation; when everything has finished, rest on the step image.
    useLayoutEffect(() => {
        if (!playing) return;
        const anims: Animation[] = [];
        let offset = 0;
        if (playing.transition && incomingRef.current) {
            anims.push(
                ...playTransition(outgoingRef.current, incomingRef.current, playing.transition)
            );
            offset = playing.transition.dur;
        }
        const box = { w: fit?.w ?? 0, h: fit?.h ?? 0 };
        playing.build?.effects.forEach((e, i) => {
            const el = fxRefs.current[i];
            if (el) anims.push(playEffect(el, e, box, offset));
            const under = underRefs.current[i];
            if (under) anims.push(playUnder(under, e, offset));
        });
        const id = playing.id;
        const total = offset + buildDuration(playing.build);
        // A timer (not anim.finished) so a tab in the background can't strand us mid-build.
        const timer = setTimeout(() => {
            setPlaying((p) => (p?.id === id ? null : p));
        }, total + 50);
        return () => {
            clearTimeout(timer);
            anims.forEach((a) => a.cancel());
        };
        // fit is read once at start; resizing mid-animation just snaps at the end.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [playing]);

    // Reveal the controls, then auto-hide them after a short idle.
    const revealControls = useCallback(() => {
        setControlsVisible(true);
        if (hideTimer.current) clearTimeout(hideTimer.current);
        hideTimer.current = setTimeout(() => setControlsVisible(false), 2500);
    }, []);
    useEffect(() => {
        revealControls();
        return () => {
            if (hideTimer.current) clearTimeout(hideTimer.current);
        };
    }, [revealControls, index]);

    // Arrow/space navigation — only while presenting (fullscreen), so it never
    // hijacks the keys during normal editing.
    useEffect(() => {
        if (!isFullscreen) return;
        const onKey = (e: KeyboardEvent) => {
            if (e.key === 'ArrowRight' || e.key === ' ') {
                e.preventDefault();
                go(1);
            } else if (e.key === 'ArrowLeft') {
                e.preventDefault();
                go(-1);
            }
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [isFullscreen, go]);

    useEffect(() => {
        const onFs = () => setIsFullscreen(document.fullscreenElement === containerRef.current);
        document.addEventListener('fullscreenchange', onFs);
        return () => document.removeEventListener('fullscreenchange', onFs);
    }, []);

    // Track where object-contain actually lands the snapshot inside the stage, so
    // GIF overlays sit exactly on top of their baked-in first frame at any size.
    useEffect(() => {
        const el = stageRef.current;
        if (!el) return;
        const measure = () => {
            const cw = el.clientWidth;
            const ch = el.clientHeight;
            if (!cw || !ch) return;
            const h = Math.min(ch, cw / aspect);
            const w = h * aspect;
            setFit({ l: (cw - w) / 2, t: (ch - h) / 2, w, h });
        };
        measure();
        const ro = new ResizeObserver(measure);
        ro.observe(el);
        return () => ro.disconnect();
    }, [aspect, steps]);

    // Preload neighbouring step images (and the next click's cut-outs) so
    // animations start instantly.
    useEffect(() => {
        if (!steps) return;
        const urls: string[] = [];
        [index + 1, index + 2, index - 1].forEach((i) => {
            const step = steps[i];
            if (step) urls.push(step.url);
        });
        const nb = steps[index + 1]?.build;
        if (nb) {
            if (nb.from) urls.push(nb.from);
            nb.effects.forEach((e) => {
                urls.push(e.img);
                if (e.under) urls.push(e.under);
            });
        }
        urls.forEach((u) => {
            const img = new Image();
            img.src = u;
        });
    }, [index, steps]);

    const toggleFullscreen = useCallback(() => {
        // Both APIs return a Promise that rejects (with a TypeError) when the browser
        // refuses the request — e.g. fullscreen blocked by Permissions Policy in an
        // embedded/iframe context, or without a qualifying user gesture. A denied
        // fullscreen is benign here, so swallow the rejection instead of letting it
        // bubble up as an unhandled promise rejection (surfaced to Sentry).
        if (document.fullscreenElement) {
            document.exitFullscreen?.().catch(() => {});
        } else {
            containerRef.current?.requestFullscreen?.().catch(() => {});
        }
    }, []);

    if (error) {
        return (
            <div className="flex size-full flex-col items-center justify-center gap-2 rounded-lg bg-neutral-900 text-neutral-300">
                <WarningCircle size={32} className="text-danger-500" />
                <p className="text-body">{error}</p>
            </div>
        );
    }

    if (!steps) {
        return (
            <div className="flex size-full items-center justify-center rounded-lg bg-neutral-900 text-neutral-400">
                <Spinner size={28} className="animate-spin" />
            </div>
        );
    }

    const slideCount = (steps[steps.length - 1]?.slideIndex ?? 0) + 1;
    const currentSlideNo = current ? current.slideIndex + 1 : 0;
    const atStart = index === 0;
    const atEnd = index >= total - 1;
    // Width tracks position through the deck — a genuinely dynamic value, so it
    // rides an inline style (kept out of the className per the design system).
    const progressStyle = { width: `${total > 1 ? (index / (total - 1)) * 100 : 100}%` };

    return (
        <div
            ref={containerRef}
            onPointerMove={revealControls}
            onPointerDown={revealControls}
            className={cn(
                'relative flex size-full items-center justify-center overflow-hidden rounded-lg bg-neutral-900',
                isFullscreen && 'fixed inset-0 z-50 rounded-none'
            )}
        >
            <div
                ref={stageRef}
                className={cn('relative size-full', !host && 'cursor-pointer')}
                onClick={host ? undefined : () => go(1)}
            >
                {fade && prev && (
                    <img
                        src={prev.url}
                        alt=""
                        aria-hidden
                        className="absolute inset-0 size-full object-contain"
                    />
                )}
                {current && (
                    <img
                        key={index}
                        src={current.url}
                        alt={t('slideAlt', { number: currentSlideNo })}
                        className={cn(
                            'absolute inset-0 size-full object-contain',
                            fade && 'duration-300 animate-in fade-in'
                        )}
                    />
                )}
                {/* A running transition / build: the outgoing slide, then the image the
            effects play on, then each element's cut-out animating in or out. */}
                {playing && (
                    <>
                        {playing.outgoing && (
                            <img
                                ref={outgoingRef}
                                src={playing.outgoing}
                                alt=""
                                aria-hidden
                                className="absolute inset-0 size-full bg-neutral-900 object-contain"
                            />
                        )}
                        <div ref={incomingRef} className="absolute inset-0 bg-neutral-900">
                            <img
                                src={playing.base}
                                alt=""
                                aria-hidden
                                className="absolute inset-0 size-full object-contain"
                            />
                            {fit &&
                                playing.build?.effects.map((e, i) => {
                                    // Rect is a fraction of the slide; place it on the contained image box.
                                    const rect = {
                                        left: fit.l + e.x * fit.w,
                                        top: fit.t + e.y * fit.h,
                                        width: e.w * fit.w,
                                        height: e.h * fit.h,
                                    };
                                    return (
                                        <span key={`${playing.id}-${i}`}>
                                            {e.under && (
                                                <img
                                                    ref={(el) => {
                                                        underRefs.current[i] = el;
                                                    }}
                                                    src={e.under}
                                                    alt=""
                                                    aria-hidden
                                                    className="pointer-events-none absolute"
                                                    style={rect}
                                                />
                                            )}
                                            <img
                                                ref={(el) => {
                                                    fxRefs.current[i] = el;
                                                }}
                                                src={e.img}
                                                alt=""
                                                aria-hidden
                                                className="pointer-events-none absolute"
                                                style={rect}
                                            />
                                        </span>
                                    );
                                })}
                        </div>
                    </>
                )}
                {/* Animated GIFs: LibreOffice can only bake their first frame into the
            snapshot, so play the real .gif on top of that frame. */}
                {fit &&
                    !playing &&
                    current?.overlays.map((o, i) => (
                        <img
                            key={`${index}-${i}`}
                            src={o.url}
                            alt=""
                            aria-hidden
                            className="pointer-events-none absolute"
                            style={{
                                left: fit.l + o.x * fit.w,
                                top: fit.t + o.y * fit.h,
                                width: o.w * fit.w,
                                height: o.h * fit.h,
                            }}
                        />
                    ))}
                {host?.renderOverlay?.({ fit, slideIndex: current?.slideIndex ?? 0 })}
            </div>

            {/* Deck progress */}
            <div
                className={cn('absolute inset-x-0 bottom-0 h-1 bg-neutral-50/15', host && 'hidden')}
            >
                <div
                    className="h-full bg-primary-500 transition-all duration-300"
                    style={progressStyle}
                />
            </div>

            {/* Floating control pill — auto-hides on idle, reappears on mouse move */}
            <div
                onMouseEnter={revealControls}
                className={cn(
                    'absolute bottom-4 left-1/2 flex -translate-x-1/2 items-center gap-1 rounded-full bg-neutral-900/70 px-2 py-1 shadow-lg backdrop-blur-sm transition-opacity duration-300',
                    controlsVisible ? 'opacity-100' : 'pointer-events-none opacity-0',
                    host && 'hidden'
                )}
            >
                <MyButton
                    layoutVariant="icon"
                    scale="medium"
                    buttonType="text"
                    className="rounded-full hover:bg-neutral-50/10"
                    onClick={() => go(-1)}
                    disable={atStart}
                    aria-label={t('aria.previous')}
                >
                    <CaretLeft
                        size={18}
                        className={atStart ? 'text-neutral-50/30' : 'text-neutral-50'}
                    />
                </MyButton>
                <span className="w-16 text-center text-caption font-semibold tabular-nums text-neutral-50">
                    {currentSlideNo} / {slideCount}
                </span>
                <MyButton
                    layoutVariant="icon"
                    scale="medium"
                    buttonType="text"
                    className="rounded-full hover:bg-neutral-50/10"
                    onClick={() => go(1)}
                    disable={atEnd}
                    aria-label={t('aria.next')}
                >
                    <CaretRight
                        size={18}
                        className={atEnd ? 'text-neutral-50/30' : 'text-neutral-50'}
                    />
                </MyButton>
                <span className="mx-1 h-5 w-px bg-neutral-50/25" aria-hidden />
                <MyButton
                    layoutVariant="icon"
                    scale="medium"
                    buttonType="text"
                    className="rounded-full hover:bg-neutral-50/10"
                    onClick={toggleFullscreen}
                    aria-label={isFullscreen ? t('aria.exitFullScreen') : t('aria.playFullScreen')}
                >
                    {isFullscreen ? (
                        <CornersIn size={18} className="text-neutral-50" />
                    ) : (
                        <CornersOut size={18} className="text-neutral-50" />
                    )}
                </MyButton>
            </div>
        </div>
    );
}
