/**
 * Spreadsheet answer editor: Fortune-sheet behind React.lazy, our own trimmed
 * accounting toolbar on top, CbeSheet in and out.
 *
 *  - `value` seeds the grid. Changes that come back from our own onChange are
 *    recognised and do not remount it; any other new value (template import,
 *    reset) does.
 *  - `onChange` is debounced (400 ms) and flushed on unmount, and only fires
 *    when the sheet really changed.
 *  - Formulas imported without cached values are recalculated on load.
 *  - `commit()` (ref handle, and the commit registry for submits) saves the
 *    cell being typed in and emits the pending change at once. A pointerdown
 *    outside the editor does the same: Fortune's in-cell editor has no blur
 *    handling, so a click on Submit / Next would otherwise drop the entry.
 *  - Excel-like input on top of Fortune (helpers in ./grid-input):
 *    the wheel scrolls by its real distance, Shift + wheel scrolls sideways
 *    and the page scrolls on once the grid is at its edge; "(30,000)" and
 *    "1,20,000" are stored as numbers; after "=", "+", "(" … the arrow keys
 *    pick a cell reference (Shift + arrow a range); a full-screen toggle.
 */
import {
  forwardRef,
  lazy,
  Suspense,
  useCallback,
  useEffect,
  useImperativeHandle,
  useMemo,
  useRef,
  useState,
} from "react";
import { flushSync } from "react-dom";
import type { WorkbookInstance } from "@fortune-sheet/react";
import {
  AlignBottomSimple,
  AlignTopSimple,
  ArrowClockwise,
  ArrowCounterClockwise,
  ArrowsIn,
  ArrowsMerge,
  ArrowsOut,
  Percent,
  Square,
  TextAlignCenter,
  TextAlignLeft,
  TextAlignRight,
  TextB,
  TextItalic,
  TextUnderline,
} from "@phosphor-icons/react";
import { Skeleton } from "@/components/ui/skeleton";
import { cn } from "@/lib/utils";
import { CbeErrorBoundary } from "./cbe-error-boundary";
import { useCbeStrings } from "./cbe-strings";
import { registerCbeCommit } from "./commit-registry";
import { ToolButton, ToolDivider, ToolText, Toolbar } from "./cbe-toolbar";
import type { CellPos } from "./a1";
import { adjustDecimals } from "./format";
import {
  cbeSheetSignature,
  cbeToFortune,
  fortuneToCbe,
  hasUncomputedFormulas,
  type FortuneSheet,
} from "./fortune-adapter";
import {
  canScroll,
  canStartPointing,
  isPointKey,
  normaliseTypedNumber,
  pointRef,
  stepCell,
  wheelPixels,
} from "./grid-input";
import { emptyCbeSheet, type CbeSheet } from "./types";

const loadWorkbook = () => import("./fortune-workbook");

/** Pixels per wheel "line" (Firefox reports lines): about one default row. */
const WHEEL_LINE_PX = 20;

/** Fortune's in-cell editor is lifted above the grid (z-index > 0) only while a cell is being edited. */
function openCellEditor(grid: HTMLElement | null): HTMLElement | null {
  const box = grid?.querySelector<HTMLElement>(".luckysheet-input-box");
  const input = grid?.querySelector<HTMLElement>(".luckysheet-cell-input");
  return box && input && Number(box.style.zIndex) > 0 ? input : null;
}

/** The editor's text without the trailing line break contenteditable can leave. */
const editorText = (el: HTMLElement): string => el.innerText.replace(/\n$/, "");

function caretAtEnd(el: HTMLElement): boolean {
  const sel = window.getSelection();
  if (!sel || sel.rangeCount === 0 || !sel.isCollapsed) return false;
  const range = sel.getRangeAt(0);
  if (!el.contains(range.endContainer)) return false;
  const rest = document.createRange();
  rest.selectNodeContents(el);
  rest.setStart(range.endContainer, range.endOffset);
  return rest.toString().replace(/\n$/, "") === "";
}

type PendingFormat = { value: number; format: string; sheetId?: string; at: number };

/**
 * A selection box handed to Fortune's setSelection. Fortune normalises the boxes in place,
 * inside a React state updater, and immer freezes the plain objects it stores; when React
 * runs that updater a second time (StrictMode, a re-based render) the second run threw on
 * the frozen box and the grid fell over ("could not be loaded"). Immer leaves class
 * instances alone.
 */
class SelectionBox {
  row: number[];
  column: number[];
  constructor(row: number[], column: number[]) {
    this.row = row;
    this.column = column;
  }
}
type PointState = { text: string; prefix: string; anchor: CellPos; cell: CellPos; span: HTMLSpanElement };

export const CBE_THOUSANDS_FORMAT = "#,##0";
export const CBE_PERCENT_FORMAT = "0%";

export type SpreadsheetEditorProps = {
  value: CbeSheet | null | undefined;
  onChange?: (sheet: CbeSheet) => void;
  readOnly?: boolean;
  /** Grid height in px (default 420). */
  height?: number;
  /** onChange debounce in ms (default 400). */
  debounceMs?: number;
  className?: string;
  /** Accessible name of the grid region. */
  label?: string;
};

export type SpreadsheetEditorHandle = {
  /** Saves an open cell edit and emits any pending change now (synchronously). */
  commit: () => void;
};

type FocusState = { b: boolean; i: boolean; u: boolean; ht: number | null; merged: boolean };
const NO_FOCUS: FocusState = { b: false, i: false, u: false, ht: null, merged: false };

type Sel = { row: number[]; column: number[] };

const CELL_MENU = ["copy", "paste", "|", "insert-row", "insert-column", "delete-row", "delete-column", "|", "clear"];
const HEADER_MENU = [
  "copy",
  "paste",
  "|",
  "insert-row",
  "insert-column",
  "delete-row",
  "delete-column",
  "|",
  "set-column-width",
  "set-row-height",
  "|",
  "clear",
];
const TAB_MENU = ["rename", "delete"];

export const SpreadsheetEditor = forwardRef<SpreadsheetEditorHandle, SpreadsheetEditorProps>(function SpreadsheetEditor(
  { value, onChange, readOnly = false, height = 420, debounceMs = 400, className, label },
  ref,
) {
  const strings = useCbeStrings();
  const tools = strings.tools;
  const [Workbook, setWorkbook] = useState(() => lazy(loadWorkbook));
  const wbRef = useRef<WorkbookInstance | null>(null);
  const onChangeRef = useRef(onChange);
  onChangeRef.current = onChange;

  // --- seed / external value tracking ------------------------------------
  const lastSigRef = useRef<string>(cbeSheetSignature(value ?? emptyCbeSheet()));
  const [seed, setSeed] = useState(() => ({ sheet: value ?? emptyCbeSheet(), key: 0 }));
  /** The newest content: the seed, or what the grid last reported. A retry rebuilds from it. */
  const latestSheetRef = useRef<CbeSheet>(seed.sheet);
  useEffect(() => {
    if (!value) return;
    const sig = cbeSheetSignature(value);
    if (sig === lastSigRef.current) return; // our own echo, or no real change
    lastSigRef.current = sig;
    latestSheetRef.current = value;
    setSeed((s) => ({ sheet: value, key: s.key + 1 }));
  }, [value]);

  const data = useMemo(() => cbeToFortune(seed.sheet, { dense: true }), [seed]);
  // Fortune sheet ids whose imported formulas still need computing. Fortune's
  // calculateFormula writes results into the ACTIVE sheet, so each tab is
  // recalculated only while it is the active one (on mount / on activation).
  const recalcPlan = useMemo(
    () =>
      new Set(
        data
          .filter((fs, i) => fs.id && hasUncomputedFormulas({ sheets: [seed.sheet.sheets[i] ?? { name: "", cells: {} }] }))
          .map((fs) => fs.id as string),
      ),
    [data, seed.sheet],
  );
  // Read by the ref callback, which can run before effects; one Set per seed.
  const recalcPlanRef = useRef(recalcPlan);
  recalcPlanRef.current = recalcPlan;
  const recalc = useCallback((sheetId: string | undefined) => {
    const wb = wbRef.current;
    const plan = recalcPlanRef.current;
    if (!wb || !sheetId || !plan.has(sheetId)) return;
    plan.delete(sheetId);
    setTimeout(() => {
      try {
        wb.calculateFormula(sheetId);
      } catch (e) {
        console.warn("[cbe] formula recalculation failed", e);
      }
    }, 0);
  }, []);

  // --- debounced change emission -----------------------------------------
  const pendingRef = useRef<FortuneSheet[] | null>(null);
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const flush = useCallback(() => {
    if (timerRef.current) clearTimeout(timerRef.current);
    timerRef.current = null;
    const pending = pendingRef.current;
    pendingRef.current = null;
    if (!pending) return;
    const next = fortuneToCbe(pending);
    const sig = cbeSheetSignature(next);
    if (sig === lastSigRef.current) return;
    lastSigRef.current = sig;
    latestSheetRef.current = next;
    onChangeRef.current?.(next);
  }, []);
  const handleChange = useCallback(
    (sheets: unknown) => {
      if (readOnly) return;
      pendingRef.current = sheets as FortuneSheet[];
      if (timerRef.current) clearTimeout(timerRef.current);
      timerRef.current = setTimeout(flush, debounceMs);
    },
    [debounceMs, flush, readOnly],
  );
  useEffect(() => flush, [flush]);

  // --- commit: save the cell being edited, then emit now ---------------------
  const rootRef = useRef<HTMLDivElement>(null);
  const gridRef = useRef<HTMLDivElement>(null);

  /**
   * Fortune keeps "(30,000)" and "1,20,000" as text, so sums skip them. Right
   * before the entry is saved, the editor's text becomes the plain number and
   * the matching format is applied once Fortune has stored it (afterUpdateCell).
   */
  const pendingFormatRef = useRef<PendingFormat | null>(null);
  /** The cell being edited (the selection's focus while the editor is open). */
  const editingCell = useCallback((): CellPos | null => {
    try {
      const sel = wbRef.current?.getSelection() as Array<Sel & { row_focus?: number; column_focus?: number }> | undefined;
      const first = sel?.[0];
      const r = first?.row_focus ?? first?.row?.[0];
      const c = first?.column_focus ?? first?.column?.[0];
      return r === undefined || c === undefined ? null : { r, c };
    } catch {
      return null;
    }
  }, []);
  const normaliseOpenEntry = useCallback(() => {
    const grid = gridRef.current;
    const wb = wbRef.current;
    const input = openCellEditor(grid);
    if (readOnly || !grid || !wb || !input) return;
    // A cell formatted as text (teacher's template) keeps exactly what was typed, as in Excel.
    const at = editingCell();
    if (at) {
      try {
        const ct = wb.getCellValue(at.r, at.c, { type: "ct" as never }) as { fa?: string } | undefined;
        if (ct?.fa === "@") return;
      } catch {
        /* unknown format: treat as General */
      }
    }
    const fx = grid.querySelector<HTMLElement>(".fortune-fx-input");
    // An edit typed in the formula bar is saved from the formula bar.
    const source = fx && document.activeElement === fx ? fx : input;
    const typed = normaliseTypedNumber(editorText(source));
    if (!typed) return;
    input.textContent = typed.text;
    if (fx) fx.textContent = typed.text;
    let sheetId: string | undefined;
    try {
      sheetId = wb.getSheet()?.id;
    } catch {
      sheetId = undefined;
    }
    pendingFormatRef.current = { value: typed.value, format: typed.format, sheetId, at: Date.now() };
  }, [editingCell, readOnly]);
  const applyPendingFormat = useCallback((r: number, c: number, stored: unknown) => {
    const pending = pendingFormatRef.current;
    if (!pending) return;
    pendingFormatRef.current = null;
    // Fortune may store the number as a numeric string ("-30000").
    const raw = (stored as { v?: unknown } | null)?.v;
    const v = typeof raw === "number" ? raw : typeof raw === "string" && raw.trim() !== "" ? Number(raw) : NaN;
    if (Date.now() - pending.at > 3000 || !Number.isFinite(v) || Math.abs(v - pending.value) > 1e-9) return;
    try {
      wbRef.current?.setCellFormat(r, c, "ct" as never, { fa: pending.format, t: "n" } as never, {
        id: pending.sheetId,
      } as never);
    } catch (e) {
      console.warn("[cbe] number format could not be applied", e);
    }
  }, []);

  /** Ends an open in-cell edit the way Enter does. True when one was open. */
  const commitOpenEdit = useCallback((): boolean => {
    const grid = gridRef.current;
    const wb = wbRef.current;
    if (readOnly || !grid || !wb) return false;
    const input = openCellEditor(grid);
    if (!input) return false;
    normaliseOpenEntry();
    // An open formula suggestion would take the Enter instead of the cell.
    grid
      .querySelectorAll(".luckysheet-formula-search-item-active")
      .forEach((el) => el.classList.remove("luckysheet-formula-search-item-active"));
    let selection: unknown;
    try {
      selection = wb.getSelection();
    } catch {
      selection = undefined;
    }
    try {
      // flushSync: the grid's state (and our ref handle) is current when this returns.
      flushSync(() => {
        input.dispatchEvent(
          new KeyboardEvent("keydown", { key: "Enter", code: "Enter", keyCode: 13, bubbles: true, cancelable: true }),
        );
      });
    } catch (e) {
      console.warn("[cbe] committing the open cell failed", e);
      return false;
    }
    // Enter also moves the cursor down a row; leave it where the learner was.
    if (Array.isArray(selection) && selection.length) {
      try {
        const boxes = (selection as Sel[]).map((box) => new SelectionBox([...box.row], [...box.column]));
        wbRef.current?.setSelection(boxes as never);
      } catch {
        /* selection restore is cosmetic */
      }
    }
    return true;
  }, [normaliseOpenEntry, readOnly]);

  const commit = useCallback(() => {
    if (readOnly) return;
    if (commitOpenEdit()) {
      try {
        const sheets = wbRef.current?.getAllSheets();
        if (sheets?.length) pendingRef.current = sheets as unknown as FortuneSheet[];
      } catch (e) {
        console.warn("[cbe] reading the sheet after commit failed", e);
      }
    }
    flush();
  }, [commitOpenEdit, flush, readOnly]);

  useImperativeHandle(ref, () => ({ commit }), [commit]);

  useEffect(() => {
    if (readOnly) return;
    const unregister = registerCbeCommit(commit);
    // Capture phase: runs before the clicked control (Submit, Next, a tab) acts.
    const onPointerDown = (event: PointerEvent) => {
      const root = rootRef.current;
      if (!root || (event.target instanceof Node && root.contains(event.target))) return;
      commit();
    };
    document.addEventListener("pointerdown", onPointerDown, true);
    return () => {
      unregister();
      document.removeEventListener("pointerdown", onPointerDown, true);
    };
  }, [commit, readOnly]);

  // --- full screen -------------------------------------------------------
  const [expanded, setExpanded] = useState(false);
  const expandedRef = useRef(expanded);
  expandedRef.current = expanded;
  // Read-only (submitted, being checked) has no toolbar, so no way out of full screen.
  useEffect(() => {
    if (readOnly) setExpanded(false);
  }, [readOnly]);
  // Fortune sizes its canvas only on a window resize; it measures itself on mount.
  const sizedRef = useRef({ expanded, height });
  useEffect(() => {
    const last = sizedRef.current;
    if (last.expanded === expanded && last.height === height) return;
    const id = window.setTimeout(() => {
      sizedRef.current = { expanded, height };
      window.dispatchEvent(new Event("resize"));
    }, 0);
    return () => window.clearTimeout(id);
  }, [expanded, height]);
  useEffect(() => {
    if (!expanded) return;
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    // Capture phase: Fortune stops Escape from bubbling. Escape first cancels an open
    // cell edit (checked before Fortune closes it); the next one leaves full screen.
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape" && !openCellEditor(gridRef.current)) setExpanded(false);
    };
    document.addEventListener("keydown", onKeyDown, true);
    return () => {
      document.body.style.overflow = previousOverflow;
      document.removeEventListener("keydown", onKeyDown, true);
    };
  }, [expanded]);
  const toggleExpanded = () => {
    commit();
    setExpanded((v) => !v);
  };

  // --- wheel: real distance, Shift = sideways, page scrolls on at the edge ---
  useEffect(() => {
    const grid = gridRef.current;
    if (!grid) return;
    const onWheel = (event: WheelEvent) => {
      if (event.ctrlKey || event.metaKey) return; // zoom gestures stay Fortune's
      const target = event.target instanceof Element ? event.target : null;
      if (!target?.closest(".fortune-sheet-container")) return;
      const sy = grid.querySelector<HTMLElement>(".luckysheet-scrollbar-y");
      const sx = grid.querySelector<HTMLElement>(".luckysheet-scrollbar-x");
      if (!sy || !sx) return;
      const { dx, dy } = wheelPixels(event, WHEEL_LINE_PX, sy.clientHeight || grid.clientHeight);
      const moveY = canScroll(sy.scrollTop, sy.clientHeight, sy.scrollHeight, dy);
      const moveX = canScroll(sx.scrollLeft, sx.clientWidth, sx.scrollWidth, dx);
      // Fortune's own handler moves one row per event and always blocks the page.
      event.stopPropagation();
      if (!moveY && !moveX) {
        // At the edge a vertical wheel scrolls the page on. A mostly sideways one stops
        // here (on a Mac trackpad it would be the browser's swipe-Back, leaving the page),
        // and so does any wheel in full screen.
        if (expandedRef.current || Math.abs(dx) > Math.abs(dy)) event.preventDefault();
        return;
      }
      event.preventDefault();
      if (moveY) sy.scrollTop += dy;
      if (moveX) sx.scrollLeft += dx;
    };
    grid.addEventListener("wheel", onWheel, { capture: true, passive: false });
    return () => grid.removeEventListener("wheel", onWheel, { capture: true });
  }, []);

  // --- keys and clicks that save an entry; arrow-key references ------------
  const pointStateRef = useRef<PointState | null>(null);
  useEffect(() => {
    const grid = gridRef.current;
    if (!grid || readOnly) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.isComposing) return; // an IME is composing text: its keys are not ours
      const input = openCellEditor(grid);
      if (!input) {
        pointStateRef.current = null;
        return;
      }
      // Fortune re-renders the editor after a picked reference and can leave the caret
      // mid-text; until the learner moves it, the next key belongs at the end.
      const picked = pointStateRef.current;
      if (picked && event.target === input && editorText(input) === picked.text && !caretAtEnd(input)) {
        const end = document.createRange();
        end.setStart(picked.span.firstChild ?? picked.span, picked.span.textContent?.length ?? 0);
        end.collapse(true);
        window.getSelection()?.removeAllRanges();
        window.getSelection()?.addRange(end);
      }
      if ((event.key === "Enter" && !event.altKey && !event.metaKey) || event.key === "Tab") {
        pointStateRef.current = null;
        normaliseOpenEntry();
        return;
      }
      if (!isPointKey(event.key) || event.ctrlKey || event.metaKey || event.altKey) return;
      // Typing in the formula bar, or choosing a function from the suggestions: arrows behave as usual.
      if (event.target !== input || grid.querySelector(".luckysheet-formula-search-item")) return;
      const text = editorText(input);
      const previous = pointStateRef.current;
      const state = previous && previous.text === text ? previous : null;
      if (!caretAtEnd(input) || (!state && !canStartPointing(text))) {
        pointStateRef.current = null;
        return;
      }
      const origin = state ? state.cell : editingCell();
      if (!origin) return;
      let maxRow = 9999;
      let maxCol = 701;
      try {
        const data = wbRef.current?.getSheet()?.data;
        if (data?.length) {
          maxRow = data.length - 1;
          maxCol = Math.max(0, (data[0]?.length ?? 1) - 1);
        }
      } catch {
        /* keep the defaults */
      }
      const cell = stepCell(origin, event.key, maxRow, maxCol);
      const anchor = event.shiftKey && state ? state.anchor : cell;
      const prefix = state ? state.prefix : text;
      const ref = pointRef(anchor, cell);
      event.preventDefault();
      event.stopPropagation(); // Fortune would move the caret instead
      // The reference goes in as one more span after Fortune's own spans, shaped like the
      // ones it writes: its caret bookkeeping (span index + offset) then stays right
      // when the learner types the next character.
      let span = state?.span && state.span.isConnected && input.contains(state.span) ? state.span : null;
      if (!span) {
        span = document.createElement("span");
        span.setAttribute("dir", "auto");
        span.className = "fortune-formula-functionrange-cell";
        input.appendChild(span);
      }
      span.textContent = ref;
      const caret = document.createRange();
      caret.setStart(span.firstChild ?? span, ref.length);
      caret.collapse(true);
      const sel = window.getSelection();
      sel?.removeAllRanges();
      sel?.addRange(caret);
      const fx = grid.querySelector<HTMLElement>(".fortune-fx-input");
      if (fx) fx.innerHTML = input.innerHTML;
      pointStateRef.current = { text: editorText(input), prefix, anchor, cell, span };
    };
    // A click on a cell or a row / column header saves the open entry, so it is
    // normalised first. Other clicks (scrollbars, sheet tabs) leave the entry open.
    const onMouseDown = (event: MouseEvent) => {
      const target = event.target instanceof Element ? event.target : null;
      pointStateRef.current = null; // a click moves the caret or picks a cell itself
      if (target?.closest(".luckysheet-input-box, .fortune-fx-input")) return;
      if (!target?.closest(".fortune-cell-area, .fortune-row-header, .fortune-col-header")) return;
      normaliseOpenEntry();
    };
    grid.addEventListener("keydown", onKeyDown, true);
    grid.addEventListener("mousedown", onMouseDown, true);
    return () => {
      grid.removeEventListener("keydown", onKeyDown, true);
      grid.removeEventListener("mousedown", onMouseDown, true);
    };
  }, [editingCell, normaliseOpenEntry, readOnly]);

  // --- toolbar state -----------------------------------------------------
  const [focus, setFocus] = useState<FocusState>(NO_FOCUS);
  const focusPosRef = useRef<{ r: number; c: number } | null>(null);
  const refreshFocus = useCallback(() => {
    const wb = wbRef.current;
    const pos = focusPosRef.current;
    if (!wb || !pos) return;
    const get = (type: string) => {
      try {
        return wb.getCellValue(pos.r, pos.c, { type: type as never });
      } catch {
        return undefined;
      }
    };
    const ht = get("ht");
    setFocus({
      b: Number(get("bl")) === 1,
      i: Number(get("it")) === 1,
      u: Number(get("un")) === 1,
      ht: ht === undefined || ht === null || ht === "" ? null : Number(ht),
      merged: !!get("mc"),
    });
  }, []);
  const hooks = useMemo(
    () => ({
      afterSelectionChange: (sheetId: string, sel: { row_focus?: number; column_focus?: number; row: number[]; column: number[] }) => {
        // Fortune's tab bar switches sheets without firing afterActivateSheet;
        // this hook does run on every sheet switch, so recalc from here too.
        recalc(sheetId);
        const r = sel.row_focus ?? sel.row[0];
        const c = sel.column_focus ?? sel.column[0];
        if (r === undefined || c === undefined) return;
        focusPosRef.current = { r, c };
        // Hooks run inside Fortune's render cycle; read state after it settles.
        setTimeout(refreshFocus, 0);
      },
      afterActivateSheet: (sheetId: string) => recalc(sheetId),
      afterUpdateCell: (r: number, c: number, _oldValue: unknown, newValue: unknown) =>
        applyPendingFormat(r, c, newValue),
    }),
    [applyPendingFormat, recalc, refreshFocus],
  );

  const firstSheetId = data[0]?.id;
  const setWorkbookRef = useCallback(
    (inst: WorkbookInstance | null) => {
      wbRef.current = inst;
      if (inst) recalc(firstSheetId);
    },
    [firstSheetId, recalc],
  );

  // --- toolbar actions ---------------------------------------------------
  const withSelection = useCallback(
    (fn: (wb: WorkbookInstance, sel: Sel[]) => void) => {
      const wb = wbRef.current;
      const sel = wb?.getSelection() as Sel[] | undefined;
      if (!wb || !sel?.length) return;
      try {
        fn(wb, sel);
      } catch (e) {
        console.warn("[cbe] toolbar action failed", e);
      }
      setTimeout(refreshFocus, 0);
    },
    [refreshFocus],
  );
  const setAttr = (attr: string, v: unknown) =>
    withSelection((wb, sel) => wb.setCellFormatByRange(attr as never, v, sel));
  const setFormat = (fa: string) => setAttr("ct", { fa, t: "n" });
  const changeDecimals = (delta: 1 | -1) =>
    withSelection((wb, sel) => {
      const pos = focusPosRef.current;
      const ct = pos ? (wb.getCellValue(pos.r, pos.c, { type: "ct" }) as { fa?: string } | undefined) : undefined;
      wb.setCellFormatByRange("ct", { fa: adjustDecimals(ct?.fa, delta), t: "n" }, sel);
    });
  const border = (edge: "top" | "bottom" | "none") =>
    withSelection((wb, sel) => {
      for (const s of sel) {
        const [r1 = 0, r2 = r1] = s.row;
        const row = edge === "top" ? [r1, r1] : edge === "bottom" ? [r2, r2] : [r1, r2];
        wb.setCellFormatByRange("bd" as never, { borderType: `border-${edge}` }, { row, column: s.column });
      }
    });
  const toggleMerge = () =>
    withSelection((wb, sel) => {
      if (focus.merged) wb.cancelMerge(sel);
      else wb.mergeCells(sel, "merge-all");
    });

  // After a grid failure, rebuild from the newest content, never from the sheet the grid was
  // opened with: the learner's work since then exists only in what the grid reported.
  const retry = useCallback(() => {
    flush();
    setSeed((s) => ({ sheet: latestSheetRef.current, key: s.key + 1 }));
    setWorkbook(() => lazy(loadWorkbook));
  }, [flush]);

  const showTabs = !readOnly || seed.sheet.sheets.length > 1;

  return (
    <div
      ref={rootRef}
      className={cn(
        "flex w-full flex-col overflow-hidden rounded-md border border-border bg-card",
        className,
        // Full screen: the grid takes the whole window above everything else on the page.
        expanded && "fixed inset-0 z-50 h-screen rounded-none border-0",
      )}
      aria-label={label ?? strings.spreadsheetAnswer}
      role="region"
      // Answer surface marker (same in both apps; the learner app's proctoring allows copy / select here).
      data-cbe-workspace=""
    >
      {!readOnly && (
        <Toolbar label={tools.spreadsheetToolbar}>
          <ToolButton label={tools.undo} onClick={() => wbRef.current?.handleUndo()}>
            <ArrowCounterClockwise size={16} />
          </ToolButton>
          <ToolButton label={tools.redo} onClick={() => wbRef.current?.handleRedo()}>
            <ArrowClockwise size={16} />
          </ToolButton>
          <ToolDivider />
          <ToolButton label={tools.bold} active={focus.b} onClick={() => setAttr("bl", focus.b ? 0 : 1)}>
            <TextB size={16} weight="bold" />
          </ToolButton>
          <ToolButton label={tools.italic} active={focus.i} onClick={() => setAttr("it", focus.i ? 0 : 1)}>
            <TextItalic size={16} />
          </ToolButton>
          <ToolButton label={tools.underline} active={focus.u} onClick={() => setAttr("un", focus.u ? 0 : 1)}>
            <TextUnderline size={16} />
          </ToolButton>
          <ToolDivider />
          <ToolButton label={tools.alignLeft} active={focus.ht === 1} onClick={() => setAttr("ht", 1)}>
            <TextAlignLeft size={16} />
          </ToolButton>
          <ToolButton label={tools.alignCentre} active={focus.ht === 0} onClick={() => setAttr("ht", 0)}>
            <TextAlignCenter size={16} />
          </ToolButton>
          <ToolButton label={tools.alignRight} active={focus.ht === 2} onClick={() => setAttr("ht", 2)}>
            <TextAlignRight size={16} />
          </ToolButton>
          <ToolDivider />
          <ToolButton label={tools.thousands} onClick={() => setFormat(CBE_THOUSANDS_FORMAT)}>
            <ToolText>1,000</ToolText>
          </ToolButton>
          <ToolButton label={tools.moreDecimals} onClick={() => changeDecimals(1)}>
            <ToolText>.0+</ToolText>
          </ToolButton>
          <ToolButton label={tools.fewerDecimals} onClick={() => changeDecimals(-1)}>
            <ToolText>.0−</ToolText>
          </ToolButton>
          <ToolButton label={tools.percent} onClick={() => setFormat(CBE_PERCENT_FORMAT)}>
            <Percent size={16} />
          </ToolButton>
          <ToolDivider />
          <ToolButton label={tools.topBorder} onClick={() => border("top")}>
            <AlignTopSimple size={16} />
          </ToolButton>
          <ToolButton label={tools.bottomBorder} onClick={() => border("bottom")}>
            <AlignBottomSimple size={16} />
          </ToolButton>
          <ToolButton label={tools.clearBorders} onClick={() => border("none")}>
            <Square size={16} />
          </ToolButton>
          <ToolButton label={focus.merged ? tools.unmergeCells : tools.mergeCells} active={focus.merged} onClick={toggleMerge}>
            <ArrowsMerge size={16} />
          </ToolButton>
          <ToolDivider />
          <ToolButton
            label={expanded ? tools.exitFullScreen : tools.fullScreen}
            active={expanded}
            onClick={toggleExpanded}
          >
            {expanded ? <ArrowsIn size={16} /> : <ArrowsOut size={16} />}
          </ToolButton>
        </Toolbar>
      )}
      <div
        ref={gridRef}
        className={cn("relative w-full", expanded && "min-h-0 flex-1")}
        style={expanded ? undefined : { height }} /* design-lint-ignore: runtime height prop; Fortune-sheet needs a pixel box */
        data-cbe-grid=""
      >
        <CbeErrorBoundary
          label="spreadsheet"
          message={strings.spreadsheetLoadFailed}
          retryLabel={strings.tryAgain}
          onRetry={retry}
        >
          <Suspense fallback={<Skeleton className="size-full rounded-none" />}>
            <Workbook
              key={seed.key}
              ref={setWorkbookRef}
              data={data as never}
              onChange={handleChange}
              lang="en"
              allowEdit={!readOnly}
              showToolbar={false}
              showFormulaBar
              showSheetTabs={showTabs}
              cellContextMenu={readOnly ? [] : CELL_MENU}
              headerContextMenu={readOnly ? [] : HEADER_MENU}
              sheetTabContextMenu={readOnly ? [] : TAB_MENU}
              hooks={hooks as never}
            />
          </Suspense>
        </CbeErrorBoundary>
      </div>
    </div>
  );
});

export default SpreadsheetEditor;
