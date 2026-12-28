// @vitest-environment jsdom
/**
 * When the grid fails and the learner presses "Try again", the grid must come back with
 * their latest work, not with the sheet it was first opened with (that silently threw the
 * answer away: the next edit then reported the old sheet + one cell as the answer).
 */
import { afterEach, describe, expect, it, vi } from "vitest";
import { act, forwardRef, useImperativeHandle } from "react";
import { createRoot, type Root } from "react-dom/client";
import { cbeSheetSignature, cbeToFortune, fortuneToCbe, type FortuneSheet } from "../fortune-adapter";
import type { CbeSheet } from "../types";

const mounts: unknown[] = [];
let crash = false;
let emit: ((sheets: unknown) => void) | null = null;

vi.mock("../fortune-workbook", () => {
  const FakeWorkbook = forwardRef(function FakeWorkbook(
    props: { data: unknown; onChange: (sheets: unknown) => void },
    ref,
  ) {
    useImperativeHandle(ref, () => ({ getSelection: () => [], getAllSheets: () => [], calculateFormula: () => undefined }));
    if (crash) throw new Error("grid crashed");
    if (mounts.at(-1) !== props.data) mounts.push(props.data);
    emit = props.onChange;
    return <div data-testid="grid" />;
  });
  return { default: FakeWorkbook };
});

const { SpreadsheetEditor } = await import("../SpreadsheetEditor");

const opened: CbeSheet = { sheets: [{ name: "Sheet1", cells: { A1: { v: 1 } } }] };
const worked: CbeSheet = { sheets: [{ name: "Sheet1", cells: { A1: { v: 1 }, A2: { v: 2 }, B5: { v: "my workings" } } }] };

const tick = () => act(async () => {
  await new Promise((resolve) => setTimeout(resolve, 5));
});

let root: Root | null = null;
afterEach(() => {
  act(() => root?.unmount());
  root = null;
  document.body.innerHTML = "";
  mounts.length = 0;
  crash = false;
  emit = null;
});

describe("SpreadsheetEditor retry after a grid failure", () => {
  it("rebuilds the grid from the latest work", async () => {
    vi.spyOn(console, "error").mockImplementation(() => undefined);
    const host = document.createElement("div");
    document.body.appendChild(host);
    root = createRoot(host);
    const changes: CbeSheet[] = [];
    const render = (className: string) =>
      act(() =>
        root!.render(
          <SpreadsheetEditor value={opened} debounceMs={0} className={className} onChange={(s) => changes.push(s)} />,
        ),
      );

    render("a");
    for (let i = 0; i < 5 && !emit; i += 1) await tick();
    expect(emit).not.toBeNull();

    // The learner works: the grid reports the new sheet, the editor passes it on.
    act(() => emit!(cbeToFortune(worked, { dense: true }) as FortuneSheet[]));
    await tick();
    expect(changes.map(cbeSheetSignature)).toEqual([cbeSheetSignature(worked)]);

    // The grid fails on its next render and the error panel shows.
    crash = true;
    render("b");
    await tick();
    const retry = Array.from(host.querySelectorAll("button")).find((b) => /try again/i.test(b.textContent ?? ""));
    expect(retry).toBeTruthy();

    // "Try again": the new grid opens with the learner's work.
    crash = false;
    act(() => retry!.click());
    for (let i = 0; i < 5 && !host.querySelector("[data-testid=grid]"); i += 1) await tick();
    expect(host.querySelector("[data-testid=grid]")).toBeTruthy();
    const reopened = fortuneToCbe(mounts.at(-1) as FortuneSheet[]);
    expect(cbeSheetSignature(reopened)).toBe(cbeSheetSignature(worked));
  });
});
