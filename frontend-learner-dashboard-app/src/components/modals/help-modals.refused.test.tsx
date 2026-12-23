// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { AxiosError, type AxiosResponse } from "axios";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const send = vi.hoisted(() => vi.fn());
vi.mock("@/services/reattempt-request", () => ({
  createReattemptRequest: send,
  getMyReattemptRequests: async () => [],
}));
vi.mock("@/services/GetDataById", () => ({ fetchDataByIds: async () => [] }));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key: string) => key }),
  initReactI18next: { type: "3rdParty", init: () => undefined },
}));
vi.mock("@capacitor/preferences", () => ({
  Preferences: {
    get: async () => ({ value: null }),
    set: async () => undefined,
  },
}));
vi.mock("@capacitor/storage", () => ({
  Storage: {
    get: async () => ({ value: null }),
    set: async () => undefined,
    remove: async () => undefined,
  },
}));
vi.mock("@sentry/react", () => ({
  addBreadcrumb: () => undefined,
  captureException: () => undefined,
}));
// The instructions tab is not looked at here.
vi.mock("../common/instructionPage/AssessmentInstructions", () => ({
  AssessmentInstructions: () => null,
}));

const { useAssessmentStore } = await import("@/stores/assessment-store");
const { HelpModal } = await import("./help-modals");
type HelpModalType = import("./help-modals").HelpModalType;

(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

/** What axios rejects with when the service answered with this status and body. */
const answered = (status: number, data: unknown) =>
  new AxiosError(
    `Request failed with status code ${status}`,
    AxiosError.ERR_BAD_RESPONSE,
    undefined,
    undefined,
    { status, data } as AxiosResponse,
  );

describe("HelpModal when a request is not accepted", () => {
  let host: HTMLDivElement;
  let root: Root;

  beforeEach(() => {
    host = document.body.appendChild(document.createElement("div"));
    root = createRoot(host);
    send.mockReset();
    useAssessmentStore.setState({
      assessment: {
        assessment_id: "test-1",
        attempt_id: "att-1",
        section_dtos: [],
      },
    } as never);
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    useAssessmentStore.setState({ assessment: null } as never);
  });

  /** Opens the dialog, writes a reason, sends it, and returns the text shown in the error's place. */
  const refusedText = async (type: HelpModalType) => {
    await act(async () =>
      root.render(
        <HelpModal open onOpenChange={() => undefined} type={type} />,
      ),
    );
    const reason = document.querySelector("textarea")!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(
        HTMLTextAreaElement.prototype,
        "value",
      )!.set!.call(reason, "Power cut");
      reason.dispatchEvent(new Event("input", { bubbles: true }));
    });
    const sendLabel =
      type === "report" ? "helpModal.report.send" : "helpModal.submit";
    const button = [...document.querySelectorAll("button")].find(
      (b) => b.textContent === sendLabel,
    )!;
    await act(async () => button.click());
    return document.querySelector(".text-danger-600")?.textContent;
  };

  it.each<HelpModalType>(["reattempt", "time", "report"])(
    "shows the service's own sentence (%s)",
    async (type) => {
      send.mockRejectedValue(
        answered(510, {
          url: "https://learn.example.com/assessment-service/learner/reattempt-request/v1",
          ex: "You are not registered for this assessment",
          responseCode: "510 NOT_EXTENDED",
          date: "2026-12-23T06:00:00Z",
        }),
      );
      expect(await refusedText(type)).toBe(
        "You are not registered for this assessment",
      );
      expect(send).toHaveBeenCalledTimes(1);
      expect(send.mock.calls[0][0]).toMatchObject({
        assessmentId: "test-1",
        attemptId: "att-1",
        reason: "Power cut",
      });
    },
  );

  it.each<[string, unknown, string]>([
    [
      "the message of the service's answer",
      answered(403, { message: "Please log in again." }),
      "Please log in again.",
    ],
    [
      "the error's own text for an answer without a sentence",
      answered(502, "<html></html>"),
      "Request failed with status code 502",
    ],
    [
      "the error's own text when there was no answer",
      new AxiosError("Network Error", AxiosError.ERR_NETWORK),
      "Network Error",
    ],
    [
      "the dialog's text for an error without one",
      {},
      "helpModal.sendRequestFailed",
    ],
  ])("shows %s", async (_what, error, shown) => {
    send.mockRejectedValue(error);
    expect(await refusedText("time")).toBe(shown);
  });

  it("says that it does not know the test, and sends nothing", async () => {
    useAssessmentStore.setState({ assessment: null } as never);
    expect(await refusedText("time")).toBe(
      "helpModal.couldNotIdentifyAssessment",
    );
    expect(send).not.toHaveBeenCalled();
  });
});
