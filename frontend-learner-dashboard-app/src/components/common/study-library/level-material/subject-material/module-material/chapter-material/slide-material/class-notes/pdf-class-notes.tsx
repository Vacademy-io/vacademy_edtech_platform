import { useEffect, useRef, useSyncExternalStore } from "react";
import { useTranslation } from "react-i18next";
import { PencilSimpleLine, PencilSimpleSlash } from "@phosphor-icons/react";
import type {
  Plugin,
  PluginOnDocumentLoad,
  PluginRenderPageLayer,
  ViewerState,
} from "@react-pdf-viewer/core";
import { MyButton } from "@/components/design-system/button";
import { coveredInfo, formatTaughtDay, parseTaughtAt } from "./class-notes-progress";
import { renderInk } from "./ink-renderer";
import { cappedPixelRatio, inkBoxForLayer } from "./pdf-ink-geometry";
import { useClassNotes, type ClassNotes } from "./use-class-notes";

/**
 * Class notes on a PDF lecture: what the teacher wrote on each page in class,
 * drawn by a viewer plugin (one layer per rendered page, the same mechanism the
 * learner's own marks use), plus a small line saying how far the class got and
 * a show/hide switch. For a PDF a "slide" is a page: `page_key`,
 * `max_slide_reached` and `total_slides` all count pages.
 *
 * The plugin is always installed and draws nothing until notes arrive, so a PDF
 * with no shared class notes renders exactly as it did before.
 */

interface PdfClassNotesState {
  notes: ClassNotes | null;
  show: boolean;
  /** Pages in the open document (0 until it has loaded). */
  pageCount: number;
  /** Degrees the learner has turned the whole document. */
  rotation: number;
  /** Degrees the learner has turned single pages, by page index. */
  pagesRotation: ReadonlyMap<number, number>;
}

export interface PdfClassNotesController {
  /** Pass to the viewer's `plugins`. */
  plugin: Plugin;
  subscribe: (listener: () => void) => () => void;
  getState: () => PdfClassNotesState;
  setState: (patch: Partial<PdfClassNotesState>) => void;
}

const NO_PAGE_TURNS: ReadonlyMap<number, number> = new Map();

/** One per viewer. Create it once (e.g. in `useMemo`) and keep it for the viewer's life. */
export function createPdfClassNotes(): PdfClassNotesController {
  let state: PdfClassNotesState = {
    notes: null,
    show: true,
    pageCount: 0,
    rotation: 0,
    pagesRotation: NO_PAGE_TURNS,
  };
  const listeners = new Set<() => void>();
  const setState = (patch: Partial<PdfClassNotesState>) => {
    const keys = Object.keys(patch) as (keyof PdfClassNotesState)[];
    if (keys.every((key) => state[key] === patch[key])) return;
    state = { ...state, ...patch };
    listeners.forEach((listener) => listener());
  };
  const controller: PdfClassNotesController = {
    subscribe: (listener) => {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    getState: () => state,
    setState,
    plugin: {
      renderPageLayer: (props: PluginRenderPageLayer) => (
        <PdfClassNotesPageLayer
          controller={controller}
          pageIndex={props.pageIndex}
          width={props.width}
          height={props.height}
        />
      ),
      onDocumentLoad: (props: PluginOnDocumentLoad) => {
        setState({ pageCount: props.doc.numPages });
      },
      onViewerStateChange: (viewerState: ViewerState) => {
        // The viewer calls this while it renders; our own listeners render too,
        // so tell them once it has finished.
        const { rotation, pagesRotation } = viewerState;
        queueMicrotask(() =>
          setState({ rotation: rotation ?? 0, pagesRotation: pagesRotation ?? NO_PAGE_TURNS })
        );
        return viewerState;
      },
    },
  };
  return controller;
}

const usePdfClassNotesState = (controller: PdfClassNotesController) =>
  useSyncExternalStore(controller.subscribe, controller.getState, controller.getState);

interface PageLayerProps {
  controller: PdfClassNotesController;
  pageIndex: number;
  /** The page layer's size right now (follows zoom; swapped on a quarter turn). */
  width: number;
  height: number;
}

/** The ink for one rendered page. Renders nothing for a page with no ink. */
function PdfClassNotesPageLayer({ controller, pageIndex, width, height }: PageLayerProps) {
  const { notes, show, rotation, pagesRotation } = usePdfClassNotesState(controller);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const strokes = show ? notes?.inkBySlide.get(pageIndex) : undefined;
  const box = strokes
    ? inkBoxForLayer(width, height, rotation + (pagesRotation.get(pageIndex) ?? 0))
    : null;
  const boxWidth = box?.width ?? 0;
  const boxHeight = box?.height ?? 0;

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas || !strokes || !boxWidth || !boxHeight) return;
    try {
      const ratio = cappedPixelRatio(boxWidth, boxHeight, window.devicePixelRatio || 1);
      renderInk(canvas, strokes, boxWidth, boxHeight, ratio);
    } catch {
      // Ink is an optional layer: a canvas failure must never break the viewer.
    }
  }, [strokes, boxWidth, boxHeight]);

  if (!strokes || !box) return null;
  // Follows the page's size at the current zoom and turn: runtime values.
  const inkStyle = {
    left: box.left,
    top: box.top,
    width: box.width,
    height: box.height,
    transform: box.rotate ? `rotate(${box.rotate}deg)` : undefined,
  };
  return (
    // Above the page and the learner's own marks, but never in the way of
    // selecting text or tapping a mark: the whole layer ignores the pointer.
    <div className="pointer-events-none absolute inset-0 z-1" data-class-notes-page={pageIndex}>
      <canvas
        ref={canvasRef}
        aria-hidden
        className="pointer-events-none absolute"
        style={inkStyle}
      />
    </div>
  );
}

interface BarProps {
  /** The PDF slide whose class notes to show. */
  slideId: string;
  controller: PdfClassNotesController;
}

/**
 * Fetches the class notes for this slide, hands them to the page layers, and
 * shows "Covered in class up to page N of M · date" with the show/hide switch.
 * Mount it only for a lecture slide; it renders nothing when there are no notes.
 */
export function PdfClassNotesBar({ slideId, controller }: BarProps) {
  const { t, i18n } = useTranslation("libraryCommonA");
  const notes = useClassNotes(slideId);
  const { show, pageCount } = usePdfClassNotesState(controller);

  useEffect(() => {
    controller.setState({ notes });
    return () => controller.setState({ notes: null });
  }, [controller, notes]);

  if (!notes) return null;
  const covered = coveredInfo(notes.maxSlideReached, notes.totalSlides, pageCount);
  const taughtAt = parseTaughtAt(notes.lastTaughtAt);
  const label = !covered
    ? null
    : taughtAt
      ? t("deckPlayer.classNotes.coveredPageWithDate", {
          page: covered.slideNo,
          total: covered.total,
          date: formatTaughtDay(taughtAt, i18n.language),
        })
      : t("deckPlayer.classNotes.coveredPage", { page: covered.slideNo, total: covered.total });
  return (
    <div className="pointer-events-none absolute inset-x-5 top-12 z-10 flex justify-end">
      <div className="pointer-events-auto flex max-w-full items-center gap-1 rounded-full bg-neutral-900/70 py-0.5 pe-0.5 ps-3 shadow-sm backdrop-blur-sm">
        {label && <p className="truncate text-caption text-neutral-50">{label}</p>}
        <MyButton
          layoutVariant="icon"
          scale="small"
          buttonType="text"
          className="shrink-0 rounded-full hover:bg-neutral-50/10"
          onClick={() => controller.setState({ show: !show })}
          aria-pressed={show}
          aria-label={t("deckPlayer.classNotes.toggle")}
          title={show ? t("deckPlayer.classNotes.hide") : t("deckPlayer.classNotes.show")}
        >
          {show ? (
            <PencilSimpleLine size={16} className="text-neutral-50" />
          ) : (
            <PencilSimpleSlash size={16} className="text-neutral-50/60" />
          )}
        </MyButton>
      </div>
    </div>
  );
}
