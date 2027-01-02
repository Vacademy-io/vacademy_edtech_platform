// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { describe, expect, it, vi } from "vitest";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
// recharts' ResponsiveContainer measures itself; jsdom has no ResizeObserver.
(globalThis as { ResizeObserver?: unknown }).ResizeObserver ??= class {
  observe() {}
  unobserve() {}
  disconnect() {}
};

vi.mock("@/lib/auth/axiosInstance", () => ({ default: async () => ({ data: {} }) }));
vi.mock("@capacitor/preferences", () => ({ Preferences: { get: async () => ({ value: "{}" }) } }));
vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock("@/constants/urls", () => ({ EXPORT_AI_REPORT: "/ai-pdf" }));
vi.mock("@/lib/download/save-file", () => ({ saveFile: async () => undefined }));

const { default: AIReportDetailsPage } = await import("./ai-report-details-page");

/**
 * A quiz insight shaped like a real one: two topics (one entirely wrong), a weakness the model
 * scored 0, and areas_of_improvement returned as a list instead of a markdown string.
 */
function quizReport(extra: Record<string, unknown> = {}) {
  return {
    performance_analysis: "You got every cause question right and every time question wrong.",
    strengths: { "Expressing cause": 90 },
    weaknesses: { "Expressing time": 0, "Time words in a story": "30" },
    areas_of_improvement: ["- Use *le lendemain* in a past story", "- Age takes *ans*"],
    improvement_path: "**Step 1** Review time words.",
    flashcards: [],
    topic_analysis: [
      { topic: "Expressing cause", questions_count: 4, correct: 4, accuracy: 100, avg_time_seconds: 5, mastery_level: "Expert" },
      { topic: "Expressing time", questions_count: 4, correct: 0, accuracy: 0, avg_time_seconds: 5, mastery_level: "Beginner" },
    ],
    ...extra,
  };
}

async function render(report: Record<string, unknown>) {
  const host = document.createElement("div");
  document.body.appendChild(host);
  const root = createRoot(host);
  await act(async () => {
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    root.render(<AIReportDetailsPage report={report as any} assessmentName="Quiz" />);
  });
  return { text: host.textContent ?? "", unmount: () => act(() => root.unmount()) };
}

describe("AIReportDetailsPage", () => {
  it("shows the topic table when the AI found only two topics", async () => {
    const { text, unmount } = await render(quizReport());
    expect(text).toContain("aiReportDetails.topicAnalysis.title");
    expect(text).toContain("Expressing time");
    expect(text).toContain("Beginner");
    unmount();
  });

  it("keeps a 0% weakness and reads a percent sent as text", async () => {
    const { text, unmount } = await render(quizReport());
    expect(text).toContain("aiReportDetails.weaknesses.title");
    expect(text).toMatch(/Expressing time0%/);
    expect(text).toMatch(/Time words in a story30%/);
    unmount();
  });

  it("renders a markdown field that arrived as a list instead of throwing", async () => {
    const { text, unmount } = await render(quizReport());
    expect(text).toContain("aiReportDetails.areasOfImprovement.title");
    expect(text).toContain("Age takes");
    unmount();
  });

  it("still hides the topic card when there are no topics", async () => {
    const { text, unmount } = await render(quizReport({ topic_analysis: [] }));
    expect(text).not.toContain("aiReportDetails.topicAnalysis.title");
    unmount();
  });
});
