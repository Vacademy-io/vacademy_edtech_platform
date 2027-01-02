/** One thing the voice says: a sentence, or a few very short ones together. */
export interface ReadSegment {
  text: string;
  /** PDF page (0-based) it is on. */
  page?: number;
}

export interface ViewportSpan {
  top: number;
  bottom: number;
}

export interface PageReader {
  /** The readable text under `root`, in reading order, one entry per segment. */
  collect: (root: Element) => ReadSegment[];
  /** Marks segment `i` on the page; returns where it is, null when it has gone. */
  show: (i: number) => ViewportSpan | null;
  clear: () => void;
  /** Plain text → segments. */
  split: (text: string) => ReadSegment[];
}

/**
 * Finds what there is to read in a document and marks the sentence being read.
 *
 * SELF-CONTAINED ON PURPOSE: creative HTML slides run in a sandboxed frame the
 * app cannot reach into, so this function's source is injected there
 * (`createPageReader.toString()`, see frame-reader.ts). It must not use
 * anything from outside its own body, not even an import or a module constant.
 *
 * The mark uses the CSS Custom Highlight API, which paints a range without
 * touching the page's elements; browsers without it simply show no mark.
 */
export function createPageReader(doc: Document, win: Window): PageReader {
  const MAX = 260; // engines cut long requests, and Chrome stops a long utterance
  const SHORT = 30;
  const NAME = "vac-read-aloud";
  const SKIP =
    'script,style,noscript,template,input,select,textarea,svg,canvas,video,audio,iframe,object,nav,annotation,annotation-xml,[aria-hidden="true"],[data-no-read],.sr-only';
  const ABBREVIATION =
    /(?:^|[\s(])(?:[A-Za-z]|\d{1,3}|Dr|Mr|Mrs|Ms|Prof|Figs?|No|vs|etc|e\.g|i\.e|St|Ch|Vol|pp|approx|al)$/;

  interface Piece {
    node: Text;
    /** Where this node's text starts in the block's text. */
    at: number;
  }
  let marks: { pieces: Piece[]; start: number; end: number }[] = [];

  const tidy = (s: string) => s.replace(/\s+/g, " ").trim();
  const speakable = (s: string) => /[\p{L}\p{N}]/u.test(s);

  /** [start, end) of each segment of one block of text. */
  const spans = (text: string): [number, number][] => {
    const sentences: [number, number][] = [];
    const stop = /[.!?।॥]+["'”’)\]]*(?=\s)/g;
    let from = 0;
    let m: RegExpExecArray | null;
    while ((m = stop.exec(text))) {
      if (text[m.index] === "." && ABBREVIATION.test(text.slice(from, m.index))) continue;
      sentences.push([from, m.index + m[0].length]);
      from = m.index + m[0].length;
    }
    if (from < text.length) sentences.push([from, text.length]);

    const out: [number, number][] = [];
    for (const [s, e] of sentences) {
      let start = s;
      while (e - start > MAX) {
        const part = text.slice(start, start + MAX);
        let cut = Math.max(part.lastIndexOf(", "), part.lastIndexOf("; "), part.lastIndexOf(": ")) + 1;
        if (cut < MAX / 3) cut = part.lastIndexOf(" ");
        if (cut < MAX / 3) cut = MAX;
        out.push([start, start + cut]);
        start += cut;
      }
      const last = out[out.length - 1];
      if (last && last[1] === start && last[1] - last[0] < SHORT && e - last[0] <= MAX) last[1] = e;
      else out.push([start, e]);
    }
    return out.filter(([s, e]) => speakable(text.slice(s, e)));
  };

  const collect = (root: Element): ReadSegment[] => {
    clear();
    marks = [];
    const out: ReadSegment[] = [];
    let pieces: Piece[] = [];
    let text = "";
    let gap = "";

    const flush = () => {
      if (pieces.length) {
        for (const [start, end] of spans(text)) {
          marks.push({ pieces, start, end });
          out.push({ text: tidy(text.slice(start, end)) });
        }
      }
      pieces = [];
      text = "";
      gap = "";
    };

    const walk = (el: Element) => {
      if (el.matches(SKIP)) return;
      const style = win.getComputedStyle(el);
      if (style.display === "none") return;
      // Controls ("Show answer") are not content; a card or an answer option is.
      if (el.tagName === "BUTTON" && tidy(el.textContent || "").length < 25) return;
      const display = style.display;
      const inline = display.indexOf("inline") === 0 || display === "contents" || display.indexOf("math") >= 0;
      const cell = display === "table-cell";
      if (cell) gap = text ? ", " : "";
      else if (!inline) flush();
      else if (display !== "inline" && display !== "contents" && text) gap = gap || " ";

      const closed = el.tagName === "DETAILS" && !(el as HTMLDetailsElement).open;
      for (let n = el.firstChild; n; n = n.nextSibling) {
        if (n.nodeType === 3) {
          const value = n.nodeValue || "";
          if (!value || closed || style.visibility === "hidden") continue;
          if (!value.trim() && !text) continue;
          if (value.trim()) {
            text += gap;
            gap = "";
          }
          pieces.push({ node: n as Text, at: text.length });
          text += value;
        } else if (n.nodeType === 1) {
          const child = n as Element;
          if (child.tagName === "BR") gap = gap || " ";
          else if (!closed || child.tagName === "SUMMARY") walk(child);
        }
      }
      if (!inline && !cell) flush();
    };
    walk(root);
    flush();
    return out;
  };

  const registry = () =>
    (win as unknown as { CSS?: { highlights?: Map<string, unknown> } }).CSS?.highlights;

  function clear() {
    const highlights = registry();
    if (highlights) highlights.delete(NAME);
  }

  const show = (i: number): ViewportSpan | null => {
    clear();
    const mark = marks[i];
    if (!mark) return null;
    const place = (offset: number, isEnd: boolean): [Text, number] | null => {
      let found: Piece | null = null;
      for (const p of mark.pieces) {
        if (isEnd ? p.at < offset : p.at <= offset) found = p;
      }
      if (!found || !found.node.isConnected) return null;
      return [found.node, Math.min(Math.max(offset - found.at, 0), found.node.length)];
    };
    const a = place(mark.start, false);
    const b = place(mark.end, true);
    if (!a || !b) return null;
    const range = doc.createRange();
    range.setStart(a[0], a[1]);
    range.setEnd(b[0], b[1]);
    const highlights = registry();
    const Paint = (win as unknown as { Highlight?: new (r: Range) => unknown }).Highlight;
    if (highlights && Paint) {
      if (!doc.getElementById(NAME)) {
        const css = doc.createElement("style");
        css.id = NAME;
        css.textContent = "::highlight(" + NAME + "){background-color:gold;color:black}";
        (doc.head || doc.documentElement).appendChild(css);
      }
      highlights.set(NAME, new Paint(range));
    }
    const box = range.getBoundingClientRect();
    return box.height || box.width ? { top: box.top, bottom: box.bottom } : null;
  };

  return {
    collect,
    show,
    clear,
    split: (value: string) => spans(value).map(([s, e]) => ({ text: tidy(value.slice(s, e)) })),
  };
}
