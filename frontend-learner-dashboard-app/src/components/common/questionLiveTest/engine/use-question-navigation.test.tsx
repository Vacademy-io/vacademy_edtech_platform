// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";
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
const toastInfo = vi.fn();
vi.mock("sonner", () => ({ toast: { info: (...args: unknown[]) => toastInfo(...args) } }));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({
    t: (key: string, options?: { section?: string }) => `${key}|${options?.section ?? ""}`,
  }),
}));

const { useAssessmentStore } = await import("@/stores/assessment-store");
const { useQuestionNavigation } = await import("./use-question-navigation");
type Navigation = ReturnType<typeof useQuestionNavigation>;

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const question = (id: string) => ({ question_id: id, question_type: "MCQS", question_duration: 0 });
const quant = [question("qa1"), question("qa2")];
const reasoning = [question("lr1"), question("lr2")];

// Two section-timed sections without switching (Quant 35 min, then Reasoning 25).
const paper = (canSwitchSection: boolean) =>
  ({
    attempt_id: "att-1",
    duration: 60,
    can_switch_section: canSwitchSection,
    distribution_duration: "SECTION",
    preview_total_time: 0,
    assessment_user_registration_id: "reg-1",
    exam_interface: null,
    section_dtos: [
      { id: "s1", name: "Quantitative Ability", duration: 35, question_preview_dto_list: quant },
      { id: "s2", name: "Logical Reasoning", duration: 25, question_preview_dto_list: reasoning },
    ],
  }) as never;

let navigation: Navigation | null = null;
let probePlayMode = "EXAM";
function Probe() {
  navigation = useQuestionNavigation({ playMode: probePlayMode });
  return null;
}

const store = () => useAssessmentStore.getState();

const openLastQuantQuestion = (canSwitchSection: boolean) => {
  store().resetAssessment();
  store().setAssessment(paper(canSwitchSection));
  store().setCurrentQuestion(quant[1] as never);
  const root = createRoot(document.createElement("div"));
  act(() => root.render(<Probe />));
  return () => act(() => root.unmount());
};

describe("useQuestionNavigation goNext across sections", () => {
  beforeEach(() => {
    toastInfo.mockReset();
    navigation = null;
    probePlayMode = "EXAM";
  });

  it("stays on the last question while the earlier section's clock runs, and says when the next opens", () => {
    const unmount = openLastQuantQuestion(false);

    act(() => navigation!.goNext());

    expect(store().currentSection).toBe(0);
    expect(store().currentQuestion?.question_id).toBe("qa2");
    expect(toastInfo).toHaveBeenCalledWith("footer.nav.sectionOpensLater|Logical Reasoning");
    unmount();
  });

  it("once the earlier section's time is up, the next section opens and Next moves through it", () => {
    const unmount = openLastQuantQuestion(false);
    // Time-up moves the learner to the next section's first question.
    act(() => store().updateSectionTimer(0, 0));
    expect(store().currentSection).toBe(1);
    expect(store().currentQuestion?.question_id).toBe("lr1");

    act(() => navigation!.goNext());

    expect(store().currentSection).toBe(1);
    expect(store().currentQuestion?.question_id).toBe("lr2");
    expect(toastInfo).not.toHaveBeenCalled();
    unmount();
  });

  it("moves straight on when the paper allows switching sections", () => {
    const unmount = openLastQuantQuestion(true);

    act(() => navigation!.goNext());

    expect(store().currentSection).toBe(1);
    expect(store().currentQuestion?.question_id).toBe("lr1");
    expect(toastInfo).not.toHaveBeenCalled();
    unmount();
  });

  // No section clock runs on these papers, so the next section would never
  // "open later": Next keeps its old behaviour and shows no wait message.
  it("keeps the old Next on a practice paper, whose section clocks never run", () => {
    probePlayMode = "PRACTICE";
    const unmount = openLastQuantQuestion(false);

    act(() => navigation!.goNext());

    expect(store().currentQuestion?.question_id).toBe("lr1");
    expect(toastInfo).not.toHaveBeenCalled();
    unmount();
  });

  it("keeps the old Next on a resumed paper (no timing mode, timers keyed by section id)", () => {
    const unmount = openLastQuantQuestion(false);
    // What restartAssessment leaves: distribution_duration unset and the
    // restored timers keyed by section id, not by position.
    act(() =>
      useAssessmentStore.setState((state) => ({
        assessment: { ...state.assessment!, distribution_duration: undefined } as never,
        sectionTimers: { s1: { timeLeft: 900 }, s2: { timeLeft: 1500 } } as never,
      })),
    );

    act(() => navigation!.goNext());

    expect(store().currentQuestion?.question_id).toBe("lr1");
    expect(toastInfo).not.toHaveBeenCalled();
    unmount();
  });
});
