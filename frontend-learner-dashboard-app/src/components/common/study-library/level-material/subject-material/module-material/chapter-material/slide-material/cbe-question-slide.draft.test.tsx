// @vitest-environment jsdom
/**
 * The CBE question slide keeps a server copy of the unsent answer: it comes back on load
 * (another device, a cleared browser), it is saved a few seconds after the last edit, and a
 * submit never races a save that is still on its way.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, forwardRef, useImperativeHandle } from "react";
import { createRoot, type Root } from "react-dom/client";
import type { CbeAnswer } from "@/components/cbe/types";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }));
const workspace = vi.hoisted(() => ({
  props: null as null | { value: unknown; onChange?: (a: unknown) => void; readOnly?: boolean },
}));

vi.mock("@/lib/auth/axiosInstance", () => ({ default: api }));
vi.mock("@tanstack/react-router", () => ({
  useRouter: () => ({ state: { location: { search: { chapterId: "ch-1", moduleId: "m-1", subjectId: "s-1" } } } }),
}));
vi.mock("@tanstack/react-query", () => ({ useQueryClient: () => ({}) }));
vi.mock("@capacitor/preferences", () => ({
  Preferences: { get: async () => ({ value: null }), set: async () => undefined, remove: async () => undefined },
}));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key: string) => key, i18n: { language: "en" } }),
}));
vi.mock("@/hooks/study-library/useResolvedPackageSessionId", () => ({
  useResolvedPackageSessionId: () => async () => "ps-1",
}));
vi.mock("@/utils/study-library/tracking/refreshProgressAfterSubmit", () => ({
  refreshProgressAfterSubmit: async () => undefined,
}));
vi.mock("@/components/cbe/CbeWorkspace", () => ({
  CbeWorkspace: forwardRef(function FakeWorkspace(props: { value: unknown; onChange?: (a: unknown) => void; readOnly?: boolean }, ref) {
    workspace.props = props;
    useImperativeHandle(ref, () => ({ commit: () => workspace.props?.value ?? null }));
    return <div data-testid="workspace" />;
  }),
}));

const { default: CbeQuestionSlide } = await import("./cbe-question-slide");

const A = (html: string): CbeAnswer => ({ parts: { p_a: { kind: "DOCUMENT", html } } });
const CONFIG = JSON.stringify({
  type: "CBE_RESPONSE",
  data: { version: 1, parts: [{ id: "p_a", label: "(a)", kind: "DOCUMENT", marks: 10, template: null }] },
});
const questionData = { auto_evaluation_json: CONFIG, question_type: "CBE_RESPONSE", text_data: { content: "<p>Q</p>" } };
const evaluated = {
  slide_id: "slide-1",
  attempt_number: 1,
  attempts_left: 2,
  max_attempts: 3,
  response_status: "EVALUATED",
  marks: 6,
  submitted_at_millis: 1000,
  answer: A("<p>submitted</p>"),
  evaluation: { marks_awarded: 6, max_marks: 10, verdict: "PARTIAL" },
};

const wait = (ms: number) => act(async () => {
  await new Promise((resolve) => setTimeout(resolve, ms));
});

let root: Root | null = null;
let host: HTMLDivElement;
beforeEach(() => {
  // jsdom has no scrollIntoView; the slide scrolls the result into view after a check.
  Element.prototype.scrollIntoView = () => undefined;
  window.history.replaceState(null, "", "/?slideId=slide-1");
  host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
  api.get.mockReset();
  api.post.mockReset();
  api.put.mockReset();
  workspace.props = null;
});
afterEach(() => {
  act(() => root?.unmount());
  root = null;
  host.remove();
});

const mount = async () => {
  act(() => root!.render(<CbeQuestionSlide questionData={questionData} />));
  await wait(20);
};
const submitButton = () =>
  Array.from(host.querySelectorAll("button")).find((b) => b.textContent === "cbeSlide.submit");

describe("CBE question slide: server draft", () => {
  it("shows the submitted result when there is no newer draft (unchanged)", async () => {
    api.get.mockResolvedValue({ data: evaluated });
    await mount();
    expect(workspace.props?.value).toEqual(A("<p>submitted</p>"));
    expect(workspace.props?.readOnly).toBe(true); // result view
    expect(host.textContent).toContain("cbeSlide.tryAgain");
  });

  it("brings back the server draft saved after the submission, ready to edit", async () => {
    api.get.mockResolvedValue({ data: { ...evaluated, draft: { answer: A("<p>draft</p>"), saved_at_millis: 2000 } } });
    await mount();
    expect(workspace.props?.value).toEqual(A("<p>draft</p>"));
    expect(workspace.props?.readOnly).toBe(false);
    expect(submitButton()).toBeTruthy();
  });

  it("saves the answer to the server after the learner stops typing", async () => {
    api.get.mockResolvedValue({ data: { attempts_left: 3, max_attempts: 3 } });
    api.put.mockResolvedValue({ status: 204 });
    await mount();
    act(() => workspace.props?.onChange?.(A("<p>one</p>")));
    act(() => workspace.props?.onChange?.(A("<p>two</p>")));
    await wait(1000);
    expect(api.put).not.toHaveBeenCalled();
    await wait(2300);
    expect(api.put).toHaveBeenCalledTimes(1);
    const [url, body] = api.put.mock.calls[0]!;
    expect(String(url)).toContain("/question-slide/cbe/draft");
    expect(body).toMatchObject({ slide_id: "slide-1", answer: A("<p>two</p>") });
    expect(typeof body.saved_at_millis).toBe("number");
  }, 10000);

  it("submits only after a draft save that is on its way has finished", async () => {
    api.get.mockResolvedValue({ data: { attempts_left: 3, max_attempts: 3 } });
    const order: string[] = [];
    let finishSave: () => void = () => undefined;
    api.put.mockImplementation(
      () =>
        new Promise((resolve) => {
          finishSave = () => {
            order.push("draft saved");
            resolve({ status: 204 });
          };
        }),
    );
    api.post.mockImplementation(async () => {
      order.push("submitted");
      return { data: { ...evaluated, answer: A("<p>final</p>") } };
    });
    await mount();
    act(() => workspace.props?.onChange?.(A("<p>final</p>")));
    await wait(3200); // the draft save starts and hangs
    expect(api.put).toHaveBeenCalledTimes(1);
    act(() => submitButton()!.click());
    await wait(50);
    expect(api.post).not.toHaveBeenCalled(); // waiting for the save
    act(() => finishSave());
    await wait(50);
    expect(order).toEqual(["draft saved", "submitted"]);
    expect(api.post.mock.calls[0]![1]).toMatchObject({ slide_id: "slide-1", answer: A("<p>final</p>") });
    // after a submit, leaving the slide sends no draft
    act(() => root?.unmount());
    root = null;
    expect(api.put).toHaveBeenCalledTimes(1);
  }, 10000);

  it("sends the unsaved work when the learner leaves the slide before the save timer", async () => {
    api.get.mockResolvedValue({ data: { attempts_left: 3, max_attempts: 3 } });
    api.put.mockResolvedValue({ status: 204 });
    await mount();
    act(() => workspace.props?.onChange?.(A("<p>half done</p>")));
    await wait(200);
    act(() => root?.unmount());
    root = null;
    await wait(20);
    expect(api.put).toHaveBeenCalledTimes(1);
    expect(api.put.mock.calls[0]![1]).toMatchObject({ answer: A("<p>half done</p>") });
  });
});
