// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";

const prefs = new Map<string, string>();
vi.mock("@capacitor/preferences", () => ({
  Preferences: {
    get: async ({ key }: { key: string }) => ({ value: prefs.get(key) ?? null }),
    set: async ({ key, value }: { key: string; value: string }) => {
      prefs.set(key, value);
    },
    remove: async ({ key }: { key: string }) => {
      prefs.delete(key);
    },
  },
}));
vi.mock("@capacitor/storage", () => ({
  Storage: {
    get: async () => ({ value: null }),
    set: async () => undefined,
    remove: async () => undefined,
    keys: async () => ({ keys: [] }),
  },
}));

const { useAssessmentStore } = await import("@/stores/assessment-store");
const { readAttemptAssessmentId } = await import("./attempt-storage");

describe("readAttemptAssessmentId", () => {
  beforeEach(() => {
    prefs.clear();
    // The page opened last (another tab) was a different test.
    prefs.set("InstructionID_and_AboutID", JSON.stringify({ assessment_id: "test-2" }));
  });

  it("sends the test the loaded paper belongs to, not the page opened last", async () => {
    useAssessmentStore.setState({
      assessment: { attempt_id: "att-1", assessment_id: "test-1" },
    } as never);
    expect(await readAttemptAssessmentId()).toBe("test-1");
  });

  it("falls back to the stored id for a paper loaded before the id was stamped on it", async () => {
    useAssessmentStore.setState({ assessment: { attempt_id: "att-1" } } as never);
    expect(await readAttemptAssessmentId()).toBe("test-2");
  });
});
