// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, describe, expect, it, vi } from "vitest";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const DEFAULTS = { courseDetails: { hideSlideTypeLabels: false } };
const settings = (hide: boolean) => ({ courseDetails: { hideSlideTypeLabels: hide } });

let currentInstitute: string | null | undefined = "inst-a";
const learnerPending = new Map<string, (hide: boolean) => void>();
// Public reads: the saved browser copy answers at once, the fresh read when told to.
let savedPublic: boolean | null = null;
let freshPublic: ((value: unknown) => void) | null = null;

vi.mock("@/constants/display-settings/student-defaults", () => ({
  DEFAULT_STUDENT_DISPLAY_SETTINGS: DEFAULTS,
}));
vi.mock("@/services/points", () => ({ useCurrentInstituteId: () => currentInstitute }));
vi.mock("@/services/student-display-settings", () => ({
  getStudentDisplaySettings: () =>
    new Promise((resolve) => {
      learnerPending.set(String(currentInstitute), (hide) => resolve(settings(hide)));
    }),
  getPublicStudentDisplaySettings: (_id: string, opts?: { skipLocalCache?: boolean }) =>
    opts?.skipLocalCache
      ? new Promise((resolve) => {
          freshPublic = resolve;
        })
      : Promise.resolve(savedPublic === null ? DEFAULTS : settings(savedPublic)),
}));

const { useHideSlideTypeLabels } = await import("./use-hide-slide-type-labels");

let root: Root | null = null;
let host: HTMLDivElement | null = null;
const seen: boolean[] = [];

function Probe({ publicId }: { publicId?: string }) {
  seen.push(useHideSlideTypeLabels(publicId));
  return null;
}

function mount(publicId?: string) {
  host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
  act(() => root!.render(<Probe publicId={publicId} />));
}

function unmount() {
  act(() => root?.unmount());
  host?.remove();
  root = null;
  host = null;
}

const flush = () => act(async () => {
  await Promise.resolve();
  await Promise.resolve();
});

afterEach(() => {
  unmount();
  seen.length = 0;
  learnerPending.clear();
  freshPublic = null;
  savedPublic = null;
});

describe("useHideSlideTypeLabels", () => {
  it("shows labels until the setting is read, then follows it", async () => {
    currentInstitute = "inst-a";
    mount();
    expect(seen.at(-1)).toBe(false);
    await act(async () => learnerPending.get("inst-a")?.(true));
    expect(seen.at(-1)).toBe(true);
  });

  it("keeps the answer for the next mount of the same institute", () => {
    currentInstitute = "inst-a";
    mount();
    expect(seen[0]).toBe(true);
  });

  it("never carries one institute's answer into another", async () => {
    currentInstitute = "inst-b";
    mount();
    expect(seen[0]).toBe(false);
    await act(async () => learnerPending.get("inst-b")?.(false));
    expect(seen.at(-1)).toBe(false);
  });

  it("public page: the fresh read wins over the saved copy", async () => {
    savedPublic = true;
    mount("inst-pub");
    await flush();
    expect(seen.at(-1)).toBe(true);
    await act(async () => freshPublic?.(settings(false)));
    expect(seen.at(-1)).toBe(false);
  });

  it("public page: a failed fresh read leaves the saved copy standing", async () => {
    savedPublic = true;
    mount("inst-pub-2");
    await flush();
    expect(seen.at(-1)).toBe(true);
    await act(async () => freshPublic?.(DEFAULTS));
    expect(seen.at(-1)).toBe(true);
  });
});
