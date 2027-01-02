import { useMediaRefsStore } from "@/stores/mediaRefsStore";
import { clearFrame, collectFrame, showInFrame } from "./frame-reader";
import { createPageReader, type ReadSegment, type ViewportSpan } from "./page-reader";
import { pdfPageSegments, readablePdf } from "./pdf-text";

/** Something that can be read aloud, sentence by sentence. */
export interface ReadSource {
  segments: ReadSegment[];
  /** Reads on past the last segment; empty when there is nothing more. */
  more?: () => Promise<ReadSegment[]>;
  show?: (index: number) => void;
  clear?: () => void;
}

/** A learner who has just scrolled is looking at something: leave them there. */
const HANDS_OFF_MS = 6000;
let lastHandScroll = 0;
if (typeof window !== "undefined") {
  for (const type of ["wheel", "touchmove"] as const) {
    window.addEventListener(type, () => (lastHandScroll = Date.now()), { capture: true, passive: true });
  }
}

/** Room kept for the player at the bottom of the screen. */
const BOTTOM_ROOM = 150;

function scrollToSpan(anchor: Element, span: ViewportSpan | null) {
  if (!span || Date.now() - lastHandScroll < HANDS_OFF_MS) return;
  let box: Element | null = anchor;
  while (box) {
    const overflow = getComputedStyle(box).overflowY;
    if ((overflow === "auto" || overflow === "scroll") && box.scrollHeight > box.clientHeight + 1) break;
    box = box.parentElement;
  }
  const scroller = box ?? document.scrollingElement;
  if (!scroller) return;
  const top = box ? Math.max(0, box.getBoundingClientRect().top) : 0;
  const bottom = Math.min(window.innerHeight, box ? box.getBoundingClientRect().bottom : window.innerHeight);
  if (span.top >= top + 8 && span.bottom <= bottom - BOTTOM_ROOM) return;
  scroller.scrollBy({ top: span.top - top - (bottom - top) / 4, behavior: "smooth" });
}

async function pdfSource(): Promise<ReadSource | null> {
  const pdf = readablePdf();
  if (!pdf) return null;
  let next = Math.min(useMediaRefsStore.getState().currentPdfPage, pdf.numPages - 1);
  // Pages without words (plates, blank pages) are passed over.
  const more = async () => {
    while (next < pdf.numPages) {
      const found = await pdfPageSegments(pdf, next++);
      if (found.length) return found;
    }
    return [];
  };
  const segments = await more();
  return {
    segments,
    more,
    show: (index) => {
      const page = segments[index]?.page;
      const { currentPdfPage, navigateToPdfPage } = useMediaRefsStore.getState();
      const turned = index === 0 || segments[index - 1]?.page !== page;
      if (page !== undefined && turned && page !== currentPdfPage) navigateToPdfPage(page);
    },
  };
}

/** The whole slide on screen. A PDF is read from the page being looked at. */
export async function slideSource(root: HTMLElement, isPdf: boolean): Promise<ReadSource | null> {
  if (isPdf) return pdfSource();
  const frame = root.querySelector<HTMLIFrameElement>("iframe[data-lesson-frame]");
  if (frame) {
    return {
      segments: await collectFrame(frame),
      show: (index) => void showInFrame(frame, index).then((span) => scrollToSpan(frame, span)),
      clear: () => clearFrame(frame),
    };
  }
  const reader = createPageReader(document, window);
  const body = root.querySelector(".markdown-content, .docx-content") ?? root;
  return {
    segments: reader.collect(root.contains(body) ? body : root),
    show: (index) => scrollToSpan(body, reader.show(index)),
    clear: reader.clear,
  };
}

export const textSource = (text: string): ReadSource => ({
  segments: createPageReader(document, window).split(text),
});
