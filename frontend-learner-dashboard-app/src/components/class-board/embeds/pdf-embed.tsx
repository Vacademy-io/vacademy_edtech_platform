import { createContext, useContext, useEffect, useMemo, useRef, useState } from "react";
import { Viewer, Worker, type PdfJs, type Plugin, type RenderViewer } from "@react-pdf-viewer/core";
import "@react-pdf-viewer/core/lib/styles/index.css";
import { getPublicUrl } from "@/services/upload_file";
import { initialPdfPage, type PdfEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { EmbedLoading, UnavailableCard } from "./unavailable-card";

// The app's self-hosted pdf.js worker (same copy every PDF viewer in the app uses).
const PDF_WORKER_URL = "/pdfjs/3.11.174/pdf.worker.min.js";
/** Backing-store pixels one page may use (kept under mobile canvas limits). */
const MAX_PAGE_PIXELS = 8_000_000;

interface PageRequest {
  id: string;
  runtime: BoardRuntime;
  savedPage: number;
  /** How sharply to draw: the board's zoom × the device's pixel ratio. */
  renderScale: number;
  onFailed: () => void;
}
const PageRequestContext = createContext<PageRequest | null>(null);

/** Whole page inside the box, centred — how the teacher's board shows it. */
function containRect(box: { width: number; height: number }, page: { width: number; height: number }) {
  const scale = Math.min(box.width / page.width, box.height / page.height);
  const width = page.width * scale;
  const height = page.height * scale;
  return { left: (box.width - width) / 2, top: (box.height - height) / 2, width, height };
}

/**
 * One page of the open document, drawn on our own canvas so it fills the item's
 * box exactly (the ink above it is positioned against that box). The document
 * itself is loaded by the app's PDF viewer; this replaces its scrolling pages.
 */
function PdfPageSurface({ doc }: { doc: PdfJs.PdfDocument }) {
  const request = useContext(PageRequestContext);
  const wrapRef = useRef<HTMLDivElement>(null);
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const [box, setBox] = useState<{ width: number; height: number } | null>(null);
  const [page, setPage] = useState(() => initialPdfPage({ page: request?.savedPage ?? 0 }, doc.numPages));
  const [fit, setFit] = useState<{ left: number; top: number; width: number; height: number } | null>(null);
  const id = request?.id ?? "";
  const runtime = request?.runtime;
  const renderScale = request?.renderScale ?? 1;
  const onFailed = request?.onFailed;
  const pageCount = doc.numPages;

  useEffect(() => {
    const el = wrapRef.current;
    if (!el) return;
    // The observer's own (fractional) size: clientWidth would round the box and
    // leave the page a fraction of a pixel short of it.
    const observer = new ResizeObserver((entries) => {
      const size = entries[0]?.contentRect;
      if (size && size.width > 0 && size.height > 0) setBox({ width: size.width, height: size.height });
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    if (!runtime) return;
    runtime.setControls(id, {
      step: (delta) => setPage((p) => Math.min(pageCount - 1, Math.max(0, p + delta))),
    });
    return () => runtime.setControls(id, null);
  }, [id, runtime, pageCount]);

  useEffect(() => {
    runtime?.publish(id, {
      ready: true,
      failed: false,
      current: page + 1,
      total: pageCount,
      atStart: page <= 0,
      atEnd: page >= pageCount - 1,
    });
  }, [id, runtime, page, pageCount]);

  useEffect(() => {
    if (!box) return;
    let cancelled = false;
    let task: PdfJs.PageRenderTask | null = null;
    doc
      .getPage(page + 1)
      .then((pdfPage) => {
        if (cancelled) return;
        const natural = pdfPage.getViewport({ scale: 1 });
        const rect = containRect(box, natural);
        const wanted = Math.max(1, renderScale);
        const cap = Math.sqrt(MAX_PAGE_PIXELS / Math.max(1, rect.width * rect.height));
        const ratio = Math.min(wanted, cap);
        const viewport = pdfPage.getViewport({ scale: (rect.width * ratio) / natural.width });
        // Draw off screen, then swap, so a page turn never shows a half-drawn page.
        const buffer = document.createElement("canvas");
        buffer.width = Math.max(1, Math.round(viewport.width));
        buffer.height = Math.max(1, Math.round(viewport.height));
        const context = buffer.getContext("2d");
        if (!context) return;
        task = pdfPage.render({ canvasContext: context, viewport });
        return task.promise.then(() => {
          const canvas = canvasRef.current;
          if (cancelled || !canvas) return;
          canvas.width = buffer.width;
          canvas.height = buffer.height;
          canvas.getContext("2d")?.drawImage(buffer, 0, 0);
          setFit(rect);
        });
      })
      .catch((error: unknown) => {
        // A cancelled render (page turned, zoom changed) is not a failure.
        const name = (error as { name?: string } | null)?.name;
        if (cancelled || name === "RenderingCancelledException") return;
        onFailed?.();
      });
    return () => {
      cancelled = true;
      task?.cancel();
    };
  }, [doc, page, box, renderScale, onFailed]);

  return (
    <div ref={wrapRef} className="relative size-full overflow-hidden bg-neutral-900">
      <canvas
        ref={canvasRef}
        aria-hidden
        className="absolute bg-white"
        // The page's fitted rect inside the box: measured, so it rides an inline style.
        style={fit ?? { left: 0, top: 0, width: 0, height: 0 }}
      />
    </div>
  );
}

/** Replaces the viewer's scrolling pages with our single page surface. */
function createSinglePagePlugin(): Plugin {
  return {
    renderViewer: (props: RenderViewer) => {
      const { slot } = props;
      slot.children = <PdfPageSurface doc={props.doc} />;
      if (slot.subSlot) {
        slot.subSlot.attrs = {};
        slot.subSlot.children = <></>;
      }
      return slot;
    },
  };
}

interface PdfEmbedProps {
  id: string;
  data: PdfEmbedData;
  runtime: BoardRuntime;
  /** The board's zoom once it has settled (redraws the page sharper when zoomed in). */
  zoom: number;
}

/** A PDF on the board, one page at a time, opened on the saved page and turned from the board's strip. */
export function PdfEmbed({ id, data, runtime, zoom }: PdfEmbedProps) {
  const [url, setUrl] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  const fileId = data.source.file_id;
  const plugin = useMemo(createSinglePagePlugin, []);

  const request = useMemo<PageRequest>(() => {
    const pixelRatio = typeof window !== "undefined" ? window.devicePixelRatio || 1 : 1;
    return {
      id,
      runtime,
      savedPage: data.state.page,
      renderScale: Math.min(4, Math.max(1, zoom)) * pixelRatio,
      onFailed: () => {
        setFailed(true);
        runtime.publish(id, { failed: true, ready: false });
      },
    };
    // The saved page is only where the document OPENS.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id, runtime, zoom]);

  // The file id becomes a signed link (they expire, so it is asked for on every open).
  useEffect(() => {
    let cancelled = false;
    setUrl(null);
    setFailed(false);
    getPublicUrl(fileId).then(
      (resolved) => {
        if (cancelled) return;
        if (resolved && typeof resolved === "string") setUrl(resolved);
        else request.onFailed();
      },
      () => {
        if (!cancelled) request.onFailed();
      }
    );
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [fileId]);

  if (failed) return <UnavailableCard title={data.title} />;
  if (!url) return <EmbedLoading />;
  return (
    <div className="size-full overflow-hidden bg-neutral-900">
      <PageRequestContext.Provider value={request}>
        <Worker workerUrl={PDF_WORKER_URL}>
          <Viewer
            fileUrl={url}
            plugins={[plugin]}
            renderLoader={() => <EmbedLoading />}
            renderError={() => <FailOnMount onFailed={request.onFailed} />}
          />
        </Worker>
      </PageRequestContext.Provider>
    </div>
  );
}

/** The viewer's error slot: swaps the whole item for the "not available" card. */
function FailOnMount({ onFailed }: { onFailed: () => void }) {
  useEffect(() => {
    onFailed();
  }, [onFailed]);
  return null;
}
