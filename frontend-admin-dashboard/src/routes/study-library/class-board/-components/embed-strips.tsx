import {
    forwardRef,
    memo,
    useCallback,
    useEffect,
    useImperativeHandle,
    useRef,
    useSyncExternalStore,
} from 'react';
import {
    ArrowSquareOut,
    BookmarkSimple,
    CaretDown,
    CaretLeft,
    CaretRight,
    CaretUp,
    ChalkboardTeacher,
    Eye,
    EyeSlash,
    HandTap,
    Pause,
    Play,
    X,
} from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Slider } from '@/components/ui/slider';
import { cn } from '@/lib/utils';
import type { BoardRuntime } from '@/components/common/class-board/board-runtime';
import type { BoardEmbedKind } from '@/components/common/class-board/board-scene';
import {
    embedCanInteract,
    embedCanTeach,
    embedControlGroup,
} from '@/components/common/class-board/board-kinds';
import type { LibraryItemType } from '@/components/common/class-board/board-library';
import { arrangeStrips, embedViewRect } from '@/components/common/class-board/strip-layout';
import type {
    CanvasView,
    EmbedBox,
    StripSize,
    StripToArrange,
} from '@/components/common/class-board/strip-layout';
import { ITEM_ICON } from './item-icons';

/**
 * The control strips: one small bar per placed lecture, in a layer ABOVE the
 * canvases, stuck under the lecture's bottom edge.
 *
 * Following pan / zoom / move / resize is done outside React: `layout()` reads
 * the editor's scroll, zoom and elements and writes a transform on each
 * strip's DOM node, at most once per frame. React only renders a strip when
 * the list of lectures changes or that lecture's own status does.
 *
 * Strips never lie over each other's buttons: where two would meet (items side
 * by side, zoomed out), layout() shrinks all but the focused one to a title
 * chip (`data-compact`, styled in class-board.css). A tap on a chip focuses
 * that item, which then gets its full strip.
 */

export interface StripEmbed {
    /** False for a slide that is in no lecture (nothing to copy from). */
    canAddToLecture: boolean;
    /** The batch it was taken from, when that is not the board's own. */
    sourceBatchId?: string;
    id: string;
    kind: BoardEmbedKind;
    /** What it is called and which icon it gets (a card shows the slide type it stands for). */
    type: LibraryItemType;
    title: string;
}

export interface EmbedStripsHandle {
    /** Ask for the strips to be put back under their embeds (coalesced per frame). */
    layout: () => void;
}

export interface StripGeometry {
    view: CanvasView;
    viewport: { width: number; height: number };
    /** Where each embed is, in scene units. */
    boxes: Record<string, EmbedBox>;
}

interface EmbedStripsProps {
    embeds: readonly StripEmbed[];
    runtime: BoardRuntime;
    focusedId: string | null;
    /** Read at layout time — must be cheap and must not set state. */
    readGeometry: () => StripGeometry | null;
    /** Room kept free for the board's own bars. */
    bottomInset: number;
    onFocus: (id: string) => void;
    onRemove: (id: string) => void;
    /** Open Teach mode on this lecture (decks and PDFs). */
    onTeach: (id: string) => void;
    /** Open the slide behind a card in its own viewer. */
    onOpen: (id: string) => void;
    /** Copy the slide behind this item into a lecture of the board's batch. */
    onAddToLecture: (id: string) => void;
    /** Whether this user can read the batch an item was taken from (it cannot be copied otherwise). */
    canReachSource: (sourceBatchId: string | undefined) => boolean;
}

const EDGE = 8;
const GAP = 8;
/** A chip's width before it has been measured once. */
const CHIP_WIDTH_GUESS = 160;

export const EmbedStrips = forwardRef<EmbedStripsHandle, EmbedStripsProps>(function EmbedStrips(
    {
        embeds,
        runtime,
        focusedId,
        readGeometry,
        bottomInset,
        onFocus,
        onRemove,
        onTeach,
        onOpen,
        onAddToLecture,
        canReachSource,
    },
    ref
) {
    const nodes = useRef<Record<string, HTMLDivElement | null>>({});
    const frame = useRef<number | null>(null);
    const readRef = useRef(readGeometry);
    readRef.current = readGeometry;
    const embedsRef = useRef(embeds);
    embedsRef.current = embeds;
    const insetRef = useRef(bottomInset);
    insetRef.current = bottomInset;
    const focusedIdRef = useRef(focusedId);
    focusedIdRef.current = focusedId;
    // Each strip's size as last measured, in full and as a chip (a strip can
    // only be measured in the form it is in).
    const fullSizes = useRef<Record<string, StripSize>>({});
    const chipSizes = useRef<Record<string, StripSize>>({});

    const run = useCallback(() => {
        frame.current = null;
        const geometry = readRef.current();
        const strips: StripToArrange[] = [];
        embedsRef.current.forEach((embed) => {
            const node = nodes.current[embed.id];
            if (!node) return;
            const box = geometry ? geometry.boxes[embed.id] : undefined;
            if (!geometry || !box) {
                node.style.visibility = 'hidden';
                return;
            }
            const size = { width: node.offsetWidth, height: node.offsetHeight };
            const isChip = node.dataset.compact === 'true';
            (isChip ? chipSizes : fullSizes).current[embed.id] = size;
            strips.push({
                id: embed.id,
                embed: embedViewRect(box, geometry.view),
                full: fullSizes.current[embed.id] ?? size,
                compact: chipSizes.current[embed.id] ?? {
                    width: Math.min(size.width, CHIP_WIDTH_GUESS),
                    height: size.height,
                },
                focused: focusedIdRef.current === embed.id,
            });
        });
        if (!geometry) return;
        const arranged = arrangeStrips({
            strips,
            viewport: geometry.viewport,
            insets: { top: EDGE, right: EDGE, bottom: insetRef.current, left: EDGE },
            gap: GAP,
        });
        strips.forEach((strip) => {
            const node = nodes.current[strip.id];
            const placed = arranged[strip.id];
            if (!node || !placed) return;
            // A change of form changes the strip's size: its observer asks for
            // one more layout, which then works from the measured size.
            const compact = placed.compact ? 'true' : 'false';
            if (node.dataset.compact !== compact) node.dataset.compact = compact;
            node.style.transform = `translate3d(${placed.x}px, ${placed.y}px, 0)`;
            node.style.visibility = placed.visible ? 'visible' : 'hidden';
        });
    }, []);

    const layout = useCallback(() => {
        if (frame.current !== null) return;
        frame.current = window.requestAnimationFrame(run);
    }, [run]);

    useImperativeHandle(ref, () => ({ layout }), [layout]);

    // A new / removed strip, or a strip whose size changed, needs placing.
    useEffect(() => {
        layout();
    }, [embeds, bottomInset, focusedId, layout]);
    useEffect(() => {
        window.addEventListener('resize', layout);
        return () => {
            window.removeEventListener('resize', layout);
            if (frame.current !== null) window.cancelAnimationFrame(frame.current);
            frame.current = null;
        };
    }, [layout]);

    const setNode = useCallback(
        (id: string, node: HTMLDivElement | null) => {
            nodes.current[id] = node;
            if (node) layout();
            else {
                delete fullSizes.current[id];
                delete chipSizes.current[id];
            }
        },
        [layout]
    );

    return (
        <div className="pointer-events-none absolute inset-0 z-10 overflow-hidden">
            {embeds.map((embed) => (
                <EmbedStrip
                    key={embed.id}
                    embed={embed}
                    runtime={runtime}
                    focused={focusedId === embed.id}
                    sourceReachable={canReachSource(embed.sourceBatchId)}
                    setNode={setNode}
                    onFocus={onFocus}
                    onRemove={onRemove}
                    onTeach={onTeach}
                    onOpen={onOpen}
                    onAddToLecture={onAddToLecture}
                    onResize={layout}
                />
            ))}
        </div>
    );
});

function formatTime(totalSeconds: number): string {
    const whole = Math.max(0, Math.floor(isFinite(totalSeconds) ? totalSeconds : 0));
    const minutes = Math.floor(whole / 60);
    const seconds = whole % 60;
    return `${minutes}:${seconds < 10 ? '0' : ''}${seconds}`;
}

interface EmbedStripProps {
    embed: StripEmbed;
    runtime: BoardRuntime;
    focused: boolean;
    /** False when the item comes from a batch this user cannot read. */
    sourceReachable: boolean;
    setNode: (id: string, node: HTMLDivElement | null) => void;
    onFocus: (id: string) => void;
    onRemove: (id: string) => void;
    onTeach: (id: string) => void;
    onOpen: (id: string) => void;
    onAddToLecture: (id: string) => void;
    onResize: () => void;
}

const EmbedStrip = memo(function EmbedStrip({
    embed,
    runtime,
    focused,
    sourceReachable,
    setNode,
    onFocus,
    onRemove,
    onTeach,
    onOpen,
    onAddToLecture,
    onResize,
}: EmbedStripProps) {
    const { t } = useTranslation('classBoard');
    const id = embed.id;
    const subscribe = useCallback(
        (listener: () => void) => runtime.subscribe(id, listener),
        [runtime, id]
    );
    const status = useSyncExternalStore(subscribe, () => runtime.getStatus(id));
    const interactive = useSyncExternalStore(subscribe, () => runtime.isInteractive(id));
    const nodeRef = useRef<HTMLDivElement | null>(null);

    const attach = useCallback(
        (node: HTMLDivElement | null) => {
            nodeRef.current = node;
            setNode(id, node);
        },
        [id, setNode]
    );

    // The strip's own size changes with its content (counter, scrubber).
    useEffect(() => {
        const node = nodeRef.current;
        if (!node || typeof ResizeObserver === 'undefined') return undefined;
        const observer = new ResizeObserver(onResize);
        observer.observe(node);
        return () => observer.disconnect();
    }, [onResize]);

    const controls = () => runtime.getControls(id);
    const ready = !!status && status.ready;
    const Icon = ITEM_ICON[embed.type];
    const title = embed.title || t(`type.${embed.type}`);
    const group = embedControlGroup(embed.kind);

    return (
        <div
            ref={attach}
            data-board-strip={id}
            data-focused={focused ? 'true' : 'false'}
            // Set by layout(): a title chip while its buttons would lie on another strip.
            data-compact="false"
            // Placed by layout() with a transform measured from the left edge
            // (in both directions); `invisible` until layout() first places it
            // (it then sets visibility itself).
            className={cn(
                // Stacking: the focused strip, then the other full strips, then chips.
                'pointer-events-auto invisible absolute top-0 flex max-w-full touch-manipulation select-none items-center gap-1 rounded-full bg-neutral-900/90 p-1 text-neutral-50 shadow-lg ltr:left-0 rtl:left-0',
                focused ? 'z-20 ring-2 ring-primary-400' : 'z-10'
            )}
            onPointerDown={() => onFocus(id)}
            // A long press on a touch board must not open the browser menu.
            onContextMenu={(event) => event.preventDefault()}
        >
            <span className="flex min-w-0 items-center gap-2 pe-1 ps-3" title={title}>
                <Icon size={18} className="shrink-0" aria-hidden />
                <span className="hidden max-w-40 truncate text-caption font-semibold sm:block">
                    {title}
                </span>
            </span>

            <div className="vboard-strip-controls flex min-w-0 items-center gap-1">
                {group === 'media' && (
                    <>
                        <StripButton
                            label={status?.playing ? t('strip.pause') : t('strip.play')}
                            disabled={!ready || !controls()?.togglePlay}
                            onClick={() => controls()?.togglePlay?.()}
                        >
                            {status?.playing ? (
                                <Pause size={22} weight="fill" />
                            ) : (
                                <Play size={22} weight="fill" />
                            )}
                        </StripButton>
                        <Slider
                            aria-label={t('strip.seek')}
                            className="w-28 touch-none py-4 sm:w-40"
                            min={0}
                            max={status && status.duration > 0 ? status.duration : 1}
                            step={0.1}
                            value={[status ? Math.min(status.time, status.duration || 0) : 0]}
                            disabled={!ready || !(status && status.duration > 0)}
                            onValueChange={(value) => {
                                const next = value[0];
                                if (typeof next === 'number') controls()?.seek?.(next);
                            }}
                        />
                        <span className="w-24 text-center text-caption font-semibold tabular-nums">
                            {formatTime(status?.time ?? 0)} / {formatTime(status?.duration ?? 0)}
                        </span>
                    </>
                )}
                {group === 'pager' && (
                    <>
                        <StripButton
                            label={t(embed.kind === 'pdf' ? 'strip.prevPage' : 'strip.prev')}
                            disabled={!ready || !!status?.atStart}
                            onClick={() => controls()?.step(-1)}
                        >
                            <CaretLeft size={22} weight="bold" />
                        </StripButton>
                        <span
                            className="min-w-24 px-1 text-center text-caption font-semibold tabular-nums"
                            aria-live="polite"
                        >
                            {ready && status
                                ? t(
                                      embed.kind === 'pdf'
                                          ? 'strip.pageCounter'
                                          : 'strip.slideCounter',
                                      {
                                          current: status.current,
                                          total: status.total,
                                      }
                                  )
                                : t('strip.loading')}
                        </span>
                        <StripButton
                            label={t(embed.kind === 'pdf' ? 'strip.nextPage' : 'strip.next')}
                            disabled={!ready || !!status?.atEnd}
                            onClick={() => controls()?.step(1)}
                        >
                            <CaretRight size={22} weight="bold" />
                        </StripButton>
                    </>
                )}
                {group === 'scroll' && (
                    <>
                        <StripButton
                            label={t('strip.scrollUp')}
                            disabled={!ready || !status?.canScrollUp}
                            onClick={() => controls()?.step(-1)}
                        >
                            <CaretUp size={22} weight="bold" />
                        </StripButton>
                        <StripButton
                            label={t('strip.scrollDown')}
                            disabled={!ready || !status?.canScrollDown}
                            onClick={() => controls()?.step(1)}
                        >
                            <CaretDown size={22} weight="bold" />
                        </StripButton>
                    </>
                )}
                {group === 'question' && (
                    <>
                        {(!status || status.total > 1) && (
                            <>
                                <StripButton
                                    label={t('strip.prevQuestion')}
                                    disabled={!ready || !!status?.atStart}
                                    onClick={() => controls()?.step(-1)}
                                >
                                    <CaretLeft size={22} weight="bold" />
                                </StripButton>
                                <span
                                    className="min-w-24 px-1 text-center text-caption font-semibold tabular-nums"
                                    aria-live="polite"
                                >
                                    {ready && status
                                        ? t('strip.questionCounter', {
                                              current: status.current,
                                              total: status.total,
                                          })
                                        : t('strip.loading')}
                                </span>
                                <StripButton
                                    label={t('strip.nextQuestion')}
                                    disabled={!ready || !!status?.atEnd}
                                    onClick={() => controls()?.step(1)}
                                >
                                    <CaretRight size={22} weight="bold" />
                                </StripButton>
                            </>
                        )}
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="large"
                            disable={!ready || !status?.canReveal}
                            aria-pressed={!!status?.revealed}
                            onClick={() => controls()?.reveal?.(!status?.revealed)}
                            data-testid={`strip-reveal-${id}`}
                            className="h-11 shrink-0 touch-manipulation gap-2 rounded-full px-3 text-caption font-semibold text-neutral-50 hover:bg-neutral-50/15 active:bg-neutral-50/25 disabled:bg-transparent disabled:text-neutral-50/30 sm:min-w-0"
                        >
                            {status?.revealed ? <EyeSlash size={20} /> : <Eye size={20} />}
                            {status?.revealed ? t('strip.hideAnswer') : t('strip.revealAnswer')}
                        </MyButton>
                    </>
                )}

                {group !== 'none' && (
                    <span className="mx-1 h-6 w-px shrink-0 bg-neutral-50/25" aria-hidden />
                )}
                {embedCanInteract(embed.kind) && (
                    <StripButton
                        label={interactive ? t('strip.useDone') : t('strip.use')}
                        pressed={interactive}
                        onClick={() => runtime.setInteractive(id, !interactive)}
                        testId={`strip-use-${id}`}
                    >
                        <HandTap size={22} weight={interactive ? 'fill' : 'regular'} />
                    </StripButton>
                )}
                {embedCanTeach(embed.kind) && (
                    <StripButton
                        label={t('strip.teach')}
                        onClick={() => onTeach(id)}
                        testId={`strip-teach-${id}`}
                    >
                        <ChalkboardTeacher size={22} />
                    </StripButton>
                )}
                {embed.kind === 'card' && (
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="large"
                        onClick={() => onOpen(id)}
                        data-testid={`strip-open-${id}`}
                        className="h-11 shrink-0 touch-manipulation gap-2 rounded-full px-3 text-caption font-semibold text-neutral-50 hover:bg-neutral-50/15 active:bg-neutral-50/25 sm:min-w-0"
                    >
                        <ArrowSquareOut size={20} />
                        {t('strip.open')}
                    </MyButton>
                )}
                <StripButton
                    // The reason is in the label when it cannot be done.
                    label={t(
                        !embed.canAddToLecture
                            ? 'strip.addToLectureNone'
                            : sourceReachable
                              ? 'strip.addToLecture'
                              : 'add.sourceNoAccess'
                    )}
                    disabled={!embed.canAddToLecture || !sourceReachable}
                    onClick={() => onAddToLecture(id)}
                    testId={`strip-add-${id}`}
                >
                    <BookmarkSimple size={22} />
                </StripButton>
                <StripButton label={t('strip.remove')} onClick={() => onRemove(id)}>
                    <X size={20} weight="bold" />
                </StripButton>
            </div>
        </div>
    );
});

/** A finger-sized round button for the dark strip. */
function StripButton({
    label,
    disabled,
    pressed,
    onClick,
    testId,
    children,
}: {
    label: string;
    disabled?: boolean;
    /** A toggle that is on. */
    pressed?: boolean;
    onClick: () => void;
    testId?: string;
    children: React.ReactNode;
}) {
    return (
        <MyButton
            type="button"
            layoutVariant="icon"
            scale="large"
            buttonType="text"
            aria-label={label}
            aria-pressed={pressed}
            title={label}
            disable={disabled}
            onClick={onClick}
            data-testid={testId}
            className={cn(
                'size-11 shrink-0 touch-manipulation rounded-full text-neutral-50 hover:bg-neutral-50/15 active:bg-neutral-50/25 disabled:bg-transparent disabled:text-neutral-50/30',
                pressed && 'bg-primary-500 hover:bg-primary-500'
            )}
        >
            {children}
        </MyButton>
    );
}
