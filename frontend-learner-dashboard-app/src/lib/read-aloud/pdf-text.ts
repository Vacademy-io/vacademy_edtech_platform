import { createPageReader, type ReadSegment } from "./page-reader";

/** The parts of a pdf.js document this needs. */
export interface ReadablePdf {
  numPages: number;
  getPage: (n: number) => Promise<{
    getTextContent: () => Promise<{ items: unknown[] }>;
  }>;
}

interface TextItem {
  str: string;
  hasEOL?: boolean;
  height?: number;
  transform?: number[];
}

/**
 * A page's text in paragraphs. A new one starts where the type size changes (a
 * heading) or the lines are far apart; a word split over two lines is rejoined.
 */
export function pdfParagraphs(items: unknown[]): string[] {
  const out: string[] = [];
  let text = "";
  let size = 0;
  let y: number | null = null;
  const flush = () => {
    const t = text.replace(/\s+/g, " ").trim();
    // A line with no letters is a page number or a rule.
    if (/\p{L}/u.test(t)) out.push(t);
    text = "";
  };
  for (const raw of items) {
    const item = raw as TextItem;
    if (typeof item?.str !== "string") continue;
    const height = item.height || 0;
    const line = item.transform?.[5] ?? null;
    if (item.str.trim()) {
      const resized = size > 0 && height > 0 && (height / size > 1.15 || size / height > 1.15);
      const newLine = y !== null && line !== null && Math.abs(line - y) > (size || height) * 0.5;
      const far = y !== null && line !== null && Math.abs(line - y) > Math.max(size, height, 1) * 2;
      if (text && ((resized && newLine) || far)) flush();
      if (height > 0) size = height;
      if (line !== null) y = line;
    }
    if (/\p{L}-$/u.test(text) && /^\p{Ll}/u.test(item.str)) text = text.slice(0, -1);
    text += item.str;
    if (item.hasEOL && !/\p{L}-$/u.test(text)) text += " ";
  }
  flush();
  return out;
}

export async function pdfPageSegments(pdf: ReadablePdf, page: number): Promise<ReadSegment[]> {
  const content = await (await pdf.getPage(page + 1)).getTextContent();
  const { split } = createPageReader(document, window);
  return pdfParagraphs(content.items).flatMap((p) => split(p).map((s) => ({ ...s, page })));
}

let openPdf: ReadablePdf | null = null;

/** The PDF on screen, registered by the viewer while it is open. */
export const registerReadablePdf = (pdf: ReadablePdf): (() => void) => {
  openPdf = pdf;
  return () => {
    if (openPdf === pdf) openPdf = null;
  };
};
export const readablePdf = () => openPdf;
