import { useCallback, useEffect, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent } from "react";
import { useTranslation } from "react-i18next";
import {
  ArrowLeft,
  ArrowsIn,
  ArrowsOut,
  CaretLeft,
  CaretRight,
  CornersOut,
  ListBullets,
  Minus,
  Plus,
} from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { useMediaQuery } from "@/hooks/use-media-query";
import { cn } from "@/lib/utils";
import type { BoardView, ParsedBoard } from "./board-scene";
import { looseElementBounds } from "./board-ink";
import { sheetStyle } from "./board-background";
import { embedCanInteract, embedControlGroup } from "./board-kinds";
import { createBoardRuntime } from "./board-runtime";
import { buildSections, neighbourSection } from "./board-sections";
import {
  DEFAULT_VIEW,
  ZOOM_STEP,
  boundsOfBox,
  currentRectIndex,
  easeInOut,
  fitRect,
  interpolateView,
  panBy,
  pinchView,
  placeStrip,
  rectToScreen,
  rectsIntersect,
  separateStrips,
  unionRects,
  wheelIntent,
  zoomAt,
  type Point,
  type Rect,
  type Size,
} from "./board-viewport";
import { BoardInkLayer } from "./board-ink-layer";
import { BoardSectionsPanel, useSectionLabel } from "./board-sections-panel";
import { BoardEmbed } from "./embeds/board-embed";
import { EmbedStrip } from "./embeds/embed-strip";

const GLIDE_MS = 420;
const SETTLE_MS = 220;
/** Room kept clear when something is brought into view: the bottom has the bar and an item's strip. */
const FIT_PADDING = { top: 24, right: 24, bottom: 132, left: 24 };
const BOTTOM_BAR = 72;
const STRIP_HEIGHT = 48;
/** Below this width on screen an item is an overview thumbnail: its controls would only be clutter. */
const STRIP_MIN_ITEM_WIDTH = 220;
const DOUBLE_TAP_MS = 300;
const DOUBLE_TAP_PX = 30;
const KEY_PAN = 80;

const prefersReducedMotion = () =>
  typeof window !== "undefined" && !!window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;

interface BoardViewerProps {
  board: ParsedBoard;
  name: string;
  onBack: () => void;
}

/**
 * The learner's read-only board. Nothing here can change the board: there is
 * no editor on the page at all. From the bottom up:
 *   board colour → placed items (live players, never taking the pointer)
 *   → the teacher's drawing as one SVG → each item's control strip → the bars.
 * One finger or a drag moves the board, two fingers or Ctrl/⌘ + wheel zoom.
 */
export default function BoardViewer({ board, name, onBack }: BoardViewerProps) {
  const { t, i18n } = useTranslation("classBoard");
  const sectionLabel = useSectionLabel();
  const containerRef = useRef<HTMLDivElement>(null);
  const surfaceRef = useRef<HTMLDivElement>(null);
  const [viewport, setViewport] = useState<Size | null>(null);
  const [view, setViewState] = useState<BoardView>(DEFAULT_VIEW);
  const viewRef = useRef(view);
  const [settledZoom, setSettledZoom] = useState(1);
  const [mounted, setMounted] = useState<ReadonlySet<string>>(() => new Set());
  const [inkFailed, setInkFailed] = useState(false);
  const onInkFailed = useCallback(() => setInkFailed(true), []);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const wide = useMediaQuery("(min-width: 1024px)");
  const [panelOpen, setPanelOpen] = useState(false);
  const [panelPinned, setPanelPinned] = useState(true);
  const runtime = useMemo(createBoardRuntime, []);
  /** The item being "used": above the drawing and taking taps. Never saved. */
  const [liveId, setLiveId] = useState<string | null>(null);
  const glide = useRef<number | null>(null);

  const sections = useMemo(() => buildSections(board.frames, board.embeds), [board]);
  const sectionRects = useMemo(() => sections.map((section) => section.rect), [sections]);
  /** Everything on the board, for "show the whole board". */
  const contentRect = useMemo<Rect | null>(() => {
    const rects: Rect[] = board.embeds.map(boundsOfBox);
    for (const element of board.ink) {
      const box = looseElementBounds(element);
      if (box) rects.push(box);
    }
    return unionRects(rects);
  }, [board]);

  const setView = useCallback((next: BoardView) => {
    viewRef.current = next;
    setViewState(next);
  }, []);

  const stopGlide = useCallback(() => {
    if (glide.current !== null) cancelAnimationFrame(glide.current);
    glide.current = null;
  }, []);

  const glideTo = useCallback(
    (target: BoardView) => {
      stopGlide();
      const size = viewport;
      if (!size || prefersReducedMotion()) {
        setView(target);
        return;
      }
      const from = viewRef.current;
      const started = performance.now();
      const frame = (now: number) => {
        const progress = Math.min(1, (now - started) / GLIDE_MS);
        setView(interpolateView(from, target, easeInOut(progress), size));
        glide.current = progress < 1 ? requestAnimationFrame(frame) : null;
      };
      glide.current = requestAnimationFrame(frame);
    },
    [viewport, setView, stopGlide]
  );
  useEffect(() => stopGlide, [stopGlide]);

  // The surface's size (also changes on rotate, fullscreen and when the panel opens).
  useEffect(() => {
    const el = surfaceRef.current;
    if (!el) return;
    const measure = () => {
      if (el.clientWidth && el.clientHeight) setViewport({ width: el.clientWidth, height: el.clientHeight });
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const fitAllView = useCallback(
    (size: Size): BoardView =>
      contentRect ? fitRect(contentRect, size, { padding: FIT_PADDING, maxZoom: 1.5 }) : DEFAULT_VIEW,
    [contentRect]
  );

  // Open on the whole board (the teacher's saved view was for the teacher's screen).
  const opened = useRef(false);
  useEffect(() => {
    if (opened.current || !viewport) return;
    opened.current = true;
    const first = fitAllView(viewport);
    setView(first);
    setSettledZoom(first.zoom);
  }, [viewport, fitAllView, setView]);

  // The zoom "settles" a moment after it stops changing: the drawing and PDF pages redraw sharp then.
  useEffect(() => {
    if (view.zoom === settledZoom) return;
    const timer = window.setTimeout(() => setSettledZoom(view.zoom), SETTLE_MS);
    return () => window.clearTimeout(timer);
  }, [view.zoom, settledZoom]);

  // A placed item's player starts the first time it comes near the screen, and then stays.
  useEffect(() => {
    if (!viewport || !opened.current) return;
    const near: Rect = {
      x: -viewport.width / 2,
      y: -viewport.height / 2,
      width: viewport.width * 2,
      height: viewport.height * 2,
    };
    const fresh = board.embeds.filter(
      (item) => !mounted.has(item.id) && rectsIntersect(rectToScreen(boundsOfBox(item), view), near)
    );
    if (fresh.length) setMounted((before) => new Set([...before, ...fresh.map((item) => item.id)]));
  }, [board.embeds, mounted, view, viewport]);

  /* ── Moving the board ──────────────────────────────────────────────── */

  const pointers = useRef(new Map<number, Point>());
  const pinch = useRef<{ view: BoardView; mid: Point; distance: number } | null>(null);
  const lastTap = useRef<{ time: number; x: number; y: number } | null>(null);
  const moved = useRef(false);
  const [dragging, setDragging] = useState(false);

  const localPoint = (e: { clientX: number; clientY: number }): Point => {
    const box = surfaceRef.current?.getBoundingClientRect();
    return { x: e.clientX - (box?.left ?? 0), y: e.clientY - (box?.top ?? 0) };
  };
  const startPinch = () => {
    const [a, b] = [...pointers.current.values()];
    if (!a || !b) return;
    pinch.current = {
      view: viewRef.current,
      mid: { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 },
      distance: Math.hypot(a.x - b.x, a.y - b.y),
    };
  };

  const onPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if ((e.target as Element).closest?.("[data-board-ui]")) return;
    // A touch anywhere else on the board gives a "used" item back to the drawing.
    setLiveId(null);
    if (e.pointerType === "mouse" && e.button !== 0 && e.button !== 1) return;
    stopGlide();
    e.currentTarget.setPointerCapture?.(e.pointerId);
    pointers.current.set(e.pointerId, localPoint(e));
    moved.current = false;
    setDragging(true);
    if (pointers.current.size === 2) startPinch();
  };
  const onPointerMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    const before = pointers.current.get(e.pointerId);
    if (!before) return;
    const now = localPoint(e);
    pointers.current.set(e.pointerId, now);
    if (Math.hypot(now.x - before.x, now.y - before.y) > 0) moved.current = true;
    if (pointers.current.size >= 2 && pinch.current) {
      const [a, b] = [...pointers.current.values()];
      if (!a || !b) return;
      setView(
        pinchView(
          pinch.current.view,
          pinch.current.mid,
          pinch.current.distance,
          { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 },
          Math.hypot(a.x - b.x, a.y - b.y)
        )
      );
      return;
    }
    setView(panBy(viewRef.current, now.x - before.x, now.y - before.y));
  };
  const onPointerEnd = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!pointers.current.has(e.pointerId)) return;
    const at = pointers.current.get(e.pointerId) as Point;
    pointers.current.delete(e.pointerId);
    pinch.current = null;
    if (pointers.current.size === 0) {
      setDragging(false);
      // Double tap / double click: zoom in on that spot.
      if (!moved.current && e.type === "pointerup") {
        const now = performance.now();
        const last = lastTap.current;
        if (last && now - last.time < DOUBLE_TAP_MS && Math.hypot(at.x - last.x, at.y - last.y) < DOUBLE_TAP_PX) {
          lastTap.current = null;
          glideTo(zoomAt(viewRef.current, at, viewRef.current.zoom * 2));
        } else {
          lastTap.current = { time: now, x: at.x, y: at.y };
        }
      }
    }
  };

  // Wheel: needs a non-passive listener to keep the page itself from scrolling or zooming.
  useEffect(() => {
    const el = surfaceRef.current;
    if (!el) return;
    const onWheel = (e: WheelEvent) => {
      if ((e.target as Element).closest?.("[data-board-scroll]")) return;
      e.preventDefault();
      stopGlide();
      const intent = wheelIntent(e);
      const box = el.getBoundingClientRect();
      if (intent.kind === "zoom") {
        setView(
          zoomAt(viewRef.current, { x: e.clientX - box.left, y: e.clientY - box.top }, viewRef.current.zoom * intent.factor)
        );
      } else {
        setView(panBy(viewRef.current, intent.dx, intent.dy));
      }
    };
    el.addEventListener("wheel", onWheel, { passive: false });
    return () => el.removeEventListener("wheel", onWheel);
  }, [setView, stopGlide]);

  const zoomBy = useCallback(
    (factor: number) => {
      if (!viewport) return;
      glideTo(zoomAt(viewRef.current, { x: viewport.width / 2, y: viewport.height / 2 }, viewRef.current.zoom * factor));
    },
    [viewport, glideTo]
  );
  const fitAll = useCallback(() => {
    if (viewport) glideTo(fitAllView(viewport));
  }, [viewport, glideTo, fitAllView]);

  /* ── Sections ──────────────────────────────────────────────────────── */

  const current = useMemo(
    () => (viewport ? currentRectIndex(sectionRects, view, viewport) : -1),
    [sectionRects, view, viewport]
  );
  const jumpTo = useCallback(
    (index: number) => {
      const section = sections[index];
      if (!section || !viewport) return;
      glideTo(fitRect(section.rect, viewport, { padding: FIT_PADDING, maxZoom: 2 }));
      if (!wide) setPanelOpen(false);
    },
    [sections, viewport, glideTo, wide]
  );
  const previous = neighbourSection(sections.length, current, -1);
  const next = neighbourSection(sections.length, current, 1);
  const hasSections = sections.length > 0;
  const showPanel = hasSections && (wide ? panelPinned : panelOpen);
  const togglePanel = () => (wide ? setPanelPinned((on) => !on) : setPanelOpen((on) => !on));

  /* ── Fullscreen and keys ───────────────────────────────────────────── */

  const canFullscreen = typeof document !== "undefined" && !!document.fullscreenEnabled;
  useEffect(() => {
    const onChange = () => setIsFullscreen(document.fullscreenElement === containerRef.current);
    document.addEventListener("fullscreenchange", onChange);
    return () => document.removeEventListener("fullscreenchange", onChange);
  }, []);
  const toggleFullscreen = () => {
    // A refused request (embedded page, no user gesture) is harmless.
    if (document.fullscreenElement) document.exitFullscreen?.().catch(() => undefined);
    else containerRef.current?.requestFullscreen?.().catch(() => undefined);
  };

  const onKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    const target = e.target as HTMLElement;
    if (target.closest("[role=slider]")) return;
    const pan = (dx: number, dy: number) => {
      stopGlide();
      setView(panBy(viewRef.current, dx, dy));
    };
    switch (e.key) {
      case "+":
      case "=":
        zoomBy(ZOOM_STEP);
        break;
      case "-":
      case "_":
        zoomBy(1 / ZOOM_STEP);
        break;
      case "0":
        fitAll();
        break;
      case "ArrowLeft":
        pan(KEY_PAN, 0);
        break;
      case "ArrowRight":
        pan(-KEY_PAN, 0);
        break;
      case "ArrowUp":
        pan(0, KEY_PAN);
        break;
      case "ArrowDown":
        pan(0, -KEY_PAN);
        break;
      case "PageUp":
        if (previous !== null) jumpTo(previous);
        break;
      case "PageDown":
        if (next !== null) jumpTo(next);
        break;
      case "Escape":
        if (liveId) setLiveId(null);
        else if (!wide && panelOpen) setPanelOpen(false);
        else return;
        break;
      default:
        return;
    }
    e.preventDefault();
  };

  /* ── Item controls ─────────────────────────────────────────────────── */

  // Where each item's strip sits; neighbours' strips never lie on each other.
  const stripPlaces = useMemo(() => {
    if (!viewport) return null;
    const widths: Record<string, number> = {};
    const strips = [];
    for (const item of board.embeds) {
      if (!item.data || !mounted.has(item.id)) continue;
      const kind = item.data.kind;
      const group = embedControlGroup(kind);
      // A kind with no controls of its own (a card) has no strip.
      if (group === "none" && !embedCanInteract(kind)) continue;
      const width = group === "media" ? Math.min(400, viewport.width - 16) : 176;
      widths[item.id] = width;
      const size = { width, height: STRIP_HEIGHT };
      strips.push({
        id: item.id,
        size,
        place: placeStrip({
          item: rectToScreen(boundsOfBox(item), view),
          strip: size,
          viewport,
          bottomInset: BOTTOM_BAR,
          topInset: 0,
          gap: 8,
          minItemWidth: STRIP_MIN_ITEM_WIDTH,
        }),
      });
    }
    return { widths, places: separateStrips({ strips, viewport, bottomInset: BOTTOM_BAR, gap: 8, first: liveId }) };
  }, [board.embeds, mounted, view, viewport, liveId]);

  /* ── Render ────────────────────────────────────────────────────────── */

  const zoom = view.zoom;
  // The world moves with a transform only (cheap while dragging); its children are laid out at the zoom.
  const worldStyle = {
    transform: `translate3d(${view.scrollX * zoom}px, ${view.scrollY * zoom}px, 0)`,
  };
  const barButton = "rounded-full hover:bg-neutral-50/10";

  return (
    <div
      ref={containerRef}
      tabIndex={0}
      onKeyDown={onKeyDown}
      onContextMenu={(e) => e.preventDefault()}
      onDragStart={(e) => e.preventDefault()}
      className="vboard-view flex size-full select-none flex-col bg-white outline-none"
    >
      <header className="flex shrink-0 items-center gap-2 border-b border-neutral-200 bg-white px-2 py-1">
        <MyButton layoutVariant="icon" scale="large" buttonType="text" onClick={onBack} aria-label={t("viewer.back")}>
          <ArrowLeft size={20} className="text-neutral-700 rtl:rotate-180" />
        </MyButton>
        <h1 className="min-w-0 flex-1 truncate text-subtitle font-semibold text-neutral-700">{name}</h1>
        {hasSections && (
          <MyButton
            buttonType="secondary"
            scale="medium"
            className="min-w-0 gap-2"
            onClick={togglePanel}
            aria-expanded={showPanel}
          >
            <ListBullets size={18} />
            {t("sections.open")}
          </MyButton>
        )}
      </header>

      <div className="relative flex min-h-0 flex-1">
        {showPanel && wide && (
          <BoardSectionsPanel
            sections={sections}
            current={current}
            onJump={jumpTo}
            onClose={() => setPanelPinned(false)}
            className="shrink-0"
          />
        )}

        <div
          ref={surfaceRef}
          // Board geometry is not mirrored for right-to-left languages.
          dir="ltr"
          data-board-surface
          onPointerDown={onPointerDown}
          onPointerMove={onPointerMove}
          onPointerUp={onPointerEnd}
          onPointerCancel={onPointerEnd}
          className={cn(
            "relative min-w-0 flex-1 touch-none overflow-hidden",
            dragging ? "cursor-grabbing" : "cursor-grab"
          )}
          // The board's sheet (colour, rules, light or dark) is saved with the board: scene data.
          style={sheetStyle({ background: board.background, theme: board.theme, pattern: board.pattern, view })}
        >
          <div className="absolute start-0 top-0 will-change-transform" style={worldStyle}>
            {board.embeds.map((item) => {
              // Follows the item's saved box and the zoom: runtime values.
              const boxStyle = {
                left: item.x * zoom,
                top: item.y * zoom,
                width: item.width * zoom,
                height: item.height * zoom,
                transform: item.angle ? `rotate(${item.angle}rad)` : undefined,
              };
              const innerStyle = {
                width: item.width,
                height: item.height,
                transform: `scale(${zoom})`,
                transformOrigin: "0 0",
              };
              return (
                <div
                  key={item.id}
                  data-board-item={item.id}
                  // While it is being used it takes the pointer and the wheel itself.
                  {...(liveId === item.id ? { "data-board-ui": true, "data-board-scroll": true } : {})}
                  className={cn(
                    "absolute overflow-hidden",
                    liveId === item.id ? "z-10 cursor-default" : "pointer-events-none"
                  )}
                  style={boxStyle}
                >
                  <div className="overflow-hidden" style={innerStyle}>
                    {mounted.has(item.id) ? (
                      <BoardEmbed item={item} runtime={runtime} zoom={settledZoom} />
                    ) : null}
                  </div>
                </div>
              );
            })}
            <BoardInkLayer
              elements={board.ink}
              files={board.files}
              zoom={zoom}
              settledZoom={settledZoom}
              dark={board.theme === "dark"}
              onFailed={onInkFailed}
            />
          </div>

          {/* Each item's controls, above the drawing. */}
          {viewport &&
            stripPlaces &&
            board.embeds.map((item) => {
              const place = stripPlaces.places[item.id];
              const stripWidth = stripPlaces.widths[item.id];
              if (!item.data || !place?.visible || stripWidth === undefined) return null;
              return (
                <div
                  key={item.id}
                  data-board-ui
                  data-board-strip={item.id}
                  className="absolute flex cursor-default justify-center"
                  // Follows the item on screen: runtime values.
                  style={{ left: place.x - stripWidth / 2, top: place.y, width: stripWidth }}
                >
                  <EmbedStrip
                    id={item.id}
                    kind={item.data.kind}
                    title={item.title}
                    runtime={runtime}
                    interactive={liveId === item.id}
                    onInteractive={(on) => setLiveId(on ? item.id : null)}
                  />
                </div>
              );
            })}

          {inkFailed && (
            <p
              data-board-ui
              className="absolute start-3 top-3 rounded-full bg-neutral-900/70 px-3 py-1 text-caption text-neutral-50"
            >
              {t("viewer.inkFailed")}
            </p>
          )}

          {/* Bottom bar: sections on one side, zoom on the other. */}
          <div
            data-board-ui
            dir={i18n.dir()}
            className="pointer-events-none absolute inset-x-0 bottom-0 flex cursor-default items-end justify-between gap-2 p-3"
          >
            {hasSections ? (
              <div className="pointer-events-auto flex min-w-0 items-center gap-1 rounded-full bg-neutral-900/80 p-1 shadow-lg backdrop-blur-sm">
                <MyButton
                  layoutVariant="icon"
                  scale="large"
                  buttonType="text"
                  className={barButton}
                  onClick={() => previous !== null && jumpTo(previous)}
                  disable={previous === null}
                  aria-label={t("sections.previous")}
                >
                  <CaretLeft size={20} className={cn("rtl:rotate-180", previous === null ? "text-neutral-50/30" : "text-neutral-50")} />
                </MyButton>
                <span
                  aria-live="polite"
                  className="hidden min-w-0 max-w-48 truncate px-1 text-caption font-semibold text-neutral-50 sm:block"
                >
                  {current >= 0 && sections[current]
                    ? sectionLabel(sections[current])
                    : t("sections.count", { count: sections.length })}
                </span>
                <MyButton
                  layoutVariant="icon"
                  scale="large"
                  buttonType="text"
                  className={barButton}
                  onClick={() => next !== null && jumpTo(next)}
                  disable={next === null}
                  aria-label={t("sections.next")}
                >
                  <CaretRight size={20} className={cn("rtl:rotate-180", next === null ? "text-neutral-50/30" : "text-neutral-50")} />
                </MyButton>
              </div>
            ) : (
              <span />
            )}
            <div className="pointer-events-auto flex items-center gap-1 rounded-full bg-neutral-900/80 p-1 shadow-lg backdrop-blur-sm">
              <MyButton
                layoutVariant="icon"
                scale="large"
                buttonType="text"
                className={barButton}
                onClick={() => zoomBy(1 / ZOOM_STEP)}
                aria-label={t("toolbar.zoomOut")}
              >
                <Minus size={20} className="text-neutral-50" />
              </MyButton>
              <span className="hidden w-12 text-center text-caption font-semibold tabular-nums text-neutral-50 sm:block">
                {t("toolbar.zoomLevel", { percent: Math.round(zoom * 100) })}
              </span>
              <MyButton
                layoutVariant="icon"
                scale="large"
                buttonType="text"
                className={barButton}
                onClick={() => zoomBy(ZOOM_STEP)}
                aria-label={t("toolbar.zoomIn")}
              >
                <Plus size={20} className="text-neutral-50" />
              </MyButton>
              <MyButton
                layoutVariant="icon"
                scale="large"
                buttonType="text"
                className={barButton}
                onClick={fitAll}
                aria-label={t("toolbar.fitAll")}
                title={t("toolbar.fitAll")}
              >
                <CornersOut size={20} className="text-neutral-50" />
              </MyButton>
              {canFullscreen && (
                <MyButton
                  layoutVariant="icon"
                  scale="large"
                  buttonType="text"
                  className={barButton}
                  onClick={toggleFullscreen}
                  aria-label={isFullscreen ? t("toolbar.exitFullscreen") : t("toolbar.fullscreen")}
                >
                  {isFullscreen ? (
                    <ArrowsIn size={20} className="text-neutral-50" />
                  ) : (
                    <ArrowsOut size={20} className="text-neutral-50" />
                  )}
                </MyButton>
              )}
            </div>
          </div>
        </div>

        {/* Phone: the sections list slides over the board. Kept inside this element
            (not a portal) so it still shows when the board is fullscreen. */}
        {showPanel && !wide && (
          <div className="absolute inset-0 z-10 flex">
            <BoardSectionsPanel
              sections={sections}
              current={current}
              onJump={jumpTo}
              onClose={() => setPanelOpen(false)}
              className="shadow-lg animate-in slide-in-from-left duration-200 motion-reduce:animate-none rtl:slide-in-from-right"
            />
            <MyButton
              buttonType="text"
              className="h-full min-w-0 flex-1 rounded-none bg-neutral-900/40 hover:bg-neutral-900/40"
              onClick={() => setPanelOpen(false)}
              aria-label={t("sections.close")}
            />
          </div>
        )}
      </div>
    </div>
  );
}
