import { beforeEach, describe, expect, it } from "vitest";
import {
  reportContentRefusal,
  useContentRefusalStore,
} from "./use-content-refusal-store";

const BASE = "https://backend.example/admin-core-service";

describe("reportContentRefusal", () => {
  beforeEach(() => {
    useContentRefusalStore.setState({ refusal: null, refusedPackageSessionIds: [] });
  });

  it("records the batch of a refused batch lesson list", () => {
    expect(
      reportContentRefusal(`${BASE}/v1/learner-study-library/slides-by-package-session?packageSessionId=ps-1`),
    ).toBe(true);
    const state = useContentRefusalStore.getState();
    expect(state.refusal?.packageSessionId).toBe("ps-1");
    expect(state.refusedPackageSessionIds).toEqual(["ps-1"]);
  });

  it("records the chapter of a refused chapter lesson list", () => {
    reportContentRefusal(`${BASE}/v1/learner-study-library/slides?chapterId=ch-9`);
    expect(useContentRefusalStore.getState().refusal?.chapterId).toBe("ch-9");
    reportContentRefusal(`${BASE}/v1/learner-study-library/get-slides/ch-7`);
    expect(useContentRefusalStore.getState().refusal?.chapterId).toBe("ch-7");
  });

  it("ignores the open outline and other routes", () => {
    expect(reportContentRefusal(`${BASE}/open/v1/learner-study-library/slides?chapterId=x`)).toBe(false);
    expect(reportContentRefusal(`${BASE}/v1/learner-operation/progress`)).toBe(false);
    expect(reportContentRefusal(undefined)).toBe(false);
    expect(useContentRefusalStore.getState().refusal).toBeNull();
  });

  it("dismiss clears the dialog but keeps the batch refused", () => {
    reportContentRefusal(`${BASE}/v1/learner-study-library/slides-by-package-session?packageSessionId=ps-2`);
    useContentRefusalStore.getState().dismiss();
    const state = useContentRefusalStore.getState();
    expect(state.refusal).toBeNull();
    expect(state.refusedPackageSessionIds).toEqual(["ps-2"]);
  });
});
