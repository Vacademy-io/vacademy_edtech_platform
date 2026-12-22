// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act } from "react";
import { createRoot } from "react-dom/client";

vi.mock("@capacitor/storage", () => ({
  Storage: {
    get: async () => ({ value: null }),
    set: async () => undefined,
    remove: async () => undefined,
    keys: async () => ({ keys: [] }),
  },
}));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key: string) => key }),
}));
const navigate = vi.fn();
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigate }));
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn() }));
vi.mock("sonner", () => ({ toast }));
const post = vi.hoisted(() => vi.fn());
vi.mock("@/lib/auth/axiosInstance", () => ({ default: { post } }));
vi.mock("@/constants/urls", () => ({
  ASSESSMENT_SUBMIT: "/submit",
  ASSESSMENT_SUBMIT_MANUAL: "/manual-submit",
}));
vi.mock("@/hooks", () => ({
  useProctoring: () => ({ fullScreen: { trigger: () => undefined } }),
}));
vi.mock("@/lib/back-guard", () => ({ registerBackGuard: () => () => undefined }));
vi.mock("@/components/cbe/commit-registry", () => ({ commitCbeEditors: () => undefined }));
vi.mock("@/utils/study-library/get-list-from-stores/getPackageSessionId", () => ({
  getPackageSessionId: async () => null,
}));
vi.mock(
  "../../study-library/level-material/subject-material/module-material/chapter-material/slide-material/assessment-slide-return",
  () => ({
    readSlideReturnContext: async () => null,
    clearSlideReturnContext: async () => undefined,
    markAssessmentSlideComplete: async () => undefined,
    buildSlideReturnUrl: () => "",
  }),
);
vi.mock("../live-test-ui-context", () => ({ useLiveTestUi: () => ({ submitRequestId: 0 }) }));
vi.mock("@/services/student-report-routing", () => ({ openAttemptReport: vi.fn() }));
vi.mock("./attempt-storage", () => ({
  getServerStartMs: async () => 0,
  readAttemptAssessmentId: async () => "a-1",
}));
vi.mock("./attempt-payload", () => ({ buildAttemptPayload: () => ({}) }));
vi.mock("./instant-result", () => ({
  opensResultOnSubmit: () => false,
  waitForReleasedResult: async () => false,
}));

const { useAssessmentStore } = await import("@/stores/assessment-store");
const { useLiveTestController } = await import("./use-live-test-controller");
type Controller = ReturnType<typeof useLiveTestController>;

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let controller: Controller;
function Probe() {
  controller = useLiveTestController({
    playMode: "EXAM",
    evaluationType: "AUTO",
    instituteId: "inst-1",
  });
  return null;
}

let unmount: () => void = () => undefined;
const mount = () => {
  const root = createRoot(document.createElement("div"));
  act(() => root.render(<Probe />));
  unmount = () => act(() => root.unmount());
};

/** The first send waits until the test answers it, holding a submit in flight. */
const heldSend = () => {
  let answer: (value: unknown) => void = () => undefined;
  const sent = new Promise((resolve) => {
    answer = resolve;
  });
  post.mockResolvedValue({ data: { ok: true } });
  post.mockImplementationOnce(() => sent);
  return () => answer({ data: { ok: true } });
};

const missingAttemptToast = () =>
  toast.error.mock.calls.some(([key]) => key === "navbar.toast.missingAttemptId");

beforeEach(() => {
  vi.spyOn(console, "error").mockImplementation(() => undefined);
  post.mockReset();
  toast.error.mockReset();
  toast.success.mockReset();
  navigate.mockReset();
  useAssessmentStore.getState().resetAssessment();
  // Time on the clock, so the time-up auto-submit stays out of the way.
  useAssessmentStore.setState({
    assessment: { attempt_id: "att-1" } as never,
    entireTestTimer: 600,
  });
  mount();
});

afterEach(() => {
  unmount();
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe("useLiveTestController submit", () => {
  it("sends the paper once when a second submit comes in while the first runs", async () => {
    const answer = heldSend();
    const first = controller.handleSubmit();
    const second = controller.handleSubmit();
    answer();
    await Promise.all([first, second]);
    expect(post).toHaveBeenCalledTimes(1);
    expect(toast.success).toHaveBeenCalledTimes(1);
    expect(missingAttemptToast()).toBe(false);
  });

  it("does nothing on a submit after the paper is in and the store is reset", async () => {
    post.mockResolvedValue({ data: { ok: true } });
    await controller.handleSubmit();
    expect(useAssessmentStore.getState().assessment).toBeNull();

    await expect(controller.handleSubmit()).resolves.toBeUndefined();
    expect(post).toHaveBeenCalledTimes(1);
    expect(missingAttemptToast()).toBe(false);
  });

  it("lets a tab-switch auto-submit that fires after the paper is in stand down", async () => {
    // A background tab holds the queued auto-submit until after the send.
    vi.useFakeTimers({ toFake: ["setTimeout"] });
    const answer = heldSend();
    const manual = controller.handleSubmit();
    act(() => useAssessmentStore.setState({ tabSwitchCount: 3 }));
    answer();
    await manual;
    expect(useAssessmentStore.getState().assessment).toBeNull();

    await vi.advanceTimersByTimeAsync(1);
    expect(post).toHaveBeenCalledTimes(1);
    expect(missingAttemptToast()).toBe(false);
  });

  it("can submit again after every try failed", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout"] });
    post.mockRejectedValue(new Error("offline"));
    const failed = controller.handleSubmit().catch((error: unknown) => error);
    await vi.advanceTimersByTimeAsync(10_000);
    expect(await failed).toEqual(new Error("offline"));
    expect(post).toHaveBeenCalledTimes(3);

    post.mockResolvedValue({ data: { ok: true } });
    await controller.handleSubmit();
    expect(post).toHaveBeenCalledTimes(4);
    expect(toast.success).toHaveBeenCalledTimes(1);
  });
});

describe("useLiveTestController leaving the test", () => {
  let hidden = false;
  let focused = true;

  const settle = (ms: number) => act(() => vi.advanceTimersByTime(ms));
  const blurAway = () => act(() => {
    focused = false;
    window.dispatchEvent(new Event("blur"));
  });
  const hide = () => act(() => {
    hidden = true;
    document.dispatchEvent(new Event("visibilitychange"));
  });
  const tabSwitches = () => useAssessmentStore.getState().tabSwitchCount;

  beforeEach(() => {
    vi.useFakeTimers();
    hidden = false;
    focused = true;
    Object.defineProperty(document, "hidden", { configurable: true, get: () => hidden });
    vi.spyOn(document, "hasFocus").mockImplementation(() => focused);
  });

  afterEach(() => {
    act(() => useAssessmentStore.setState({ proctoringEnabled: false }));
  });

  it("unproctored: still counts only a hidden tab, not focus lost to another window", () => {
    blurAway();
    settle(2000);
    expect(tabSwitches()).toBe(0);
    hide();
    expect(tabSwitches()).toBe(1);
    expect(controller.needsFullscreen).toBe(false);
  });

  it("proctored: counts focus lost to another window, and a tab switch once", () => {
    act(() => useAssessmentStore.setState({ proctoringEnabled: true }));
    settle(2000); // past the start grace

    blurAway();
    settle(1000);
    expect(tabSwitches()).toBe(1);
    expect(controller.showWarningModal).toBe(true);

    act(() => {
      focused = true;
      window.dispatchEvent(new Event("focus"));
    });
    settle(2000);
    hide(); // the old hidden-tab counter must stand down: one departure, one strike
    blurAway();
    settle(1000);
    expect(tabSwitches()).toBe(2);
  });

  it("proctored: nothing counts while the paper is going in", async () => {
    act(() => useAssessmentStore.setState({ proctoringEnabled: true }));
    settle(2000);
    const answer = heldSend();
    const submit = controller.handleSubmit();
    hide();
    blurAway();
    settle(1000);
    expect(tabSwitches()).toBe(0);
    answer();
    await submit;
  });
});
