// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";

vi.mock("@tanstack/react-router", () => ({
  useNavigate: () => () => {},
  useParams: () => ({ tagName: "tag" }),
  useRouter: () => ({ navigate: () => {} }),
  Link: () => null,
}));
import React, { act } from "react";
import { createRoot } from "react-dom/client";
import { JsonRenderer } from "./JsonRenderer";
import {
  SAVE_DELAY_MS,
  SCORM_PAGE_RESPONSE_SAVE_URL,
  applyScormMessage,
  hasAnswers,
  newVisitId,
  utf8Bytes,
  type ScormStore,
} from "./components/scorm-page-responses";

/**
 * A scormViewer section saves a visitor's answers only when the admin turned
 * saveResponses on: the page listens to the player wrapper's vacademy_scorm
 * messages from its own frame and posts the cmi.* values after a commit.
 */
const LAUNCH = "https://cdn.example/scorm/abc/vacademy_player_v4.html";
const msg = (action: string, key = "", value = "") => ({ type: "vacademy_scorm", action, key, value });

describe("scorm page responses: helpers", () => {
  it("keeps cmi values from SetValue and names commit / finish", () => {
    const store: ScormStore = {};
    expect(applyScormMessage(store, msg("SetValue", "cmi.interactions.0.id", "Q1"))).toBe("changed");
    expect(applyScormMessage(store, msg("LMSSetValue", "cmi.core.lesson_status", "completed"))).toBe("changed");
    expect(applyScormMessage(store, msg("SetValue", "cmi.interactions.0.id", "Q1"))).toBeNull(); // same value
    expect(applyScormMessage(store, msg("SetValue", "cmi.suspend_data", "N4Ig"))).toBeNull();
    expect(applyScormMessage(store, msg("SetValue", "adl.nav.request", "continue"))).toBeNull();
    expect(applyScormMessage(store, msg("GetValue", "cmi.interactions._count", "1"))).toBeNull();
    expect(applyScormMessage(store, msg("Commit"))).toBe("commit");
    expect(applyScormMessage(store, msg("LMSCommit"))).toBe("commit");
    expect(applyScormMessage(store, msg("Terminate"))).toBe("finish");
    expect(applyScormMessage(store, msg("LMSFinish"))).toBe("finish");
    expect(applyScormMessage(store, { type: "vacademy_scorm_nav_ready" })).toBeNull();
    expect(applyScormMessage(store, "text")).toBeNull();
    expect(store).toEqual({ "cmi.interactions.0.id": "Q1", "cmi.core.lesson_status": "completed" });
  });

  it("is worth saving once there is an answer or the package is done", () => {
    expect(hasAnswers({})).toBe(false);
    expect(hasAnswers({ "cmi.completion_status": "incomplete", "cmi.location": "3" })).toBe(false);
    expect(hasAnswers({ "cmi.interactions.NaN.id": "Q" })).toBe(false);
    expect(hasAnswers({ "cmi.interactions.0.id": "Q" })).toBe(true);
    expect(hasAnswers({ "cmi.completion_status": "completed" })).toBe(true);
    expect(hasAnswers({ "cmi.core.lesson_status": "passed" })).toBe(true);
  });

  it("counts bytes, not letters, for the keepalive limit", () => {
    expect(utf8Bytes("abc")).toBe(3);
    expect(utf8Bytes("दर्द")).toBe(12);
  });

  it("makes a UUID per visit", () => {
    const re = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
    const a = newVisitId();
    expect(a).toMatch(re);
    expect(newVisitId()).not.toBe(a);
  });
});

describe("scorm page responses: the section", () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  const mount = async (props: Record<string, unknown>, isPreviewMode = false, status = 200) => {
    const fetchMock = vi.fn(async () => new Response("{}", { status }));
    vi.stubGlobal("fetch", fetchMock);
    const el = document.createElement("div");
    document.body.appendChild(el);
    const root = createRoot(el);
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    await act(async () => {
      root.render(React.createElement(JsonRenderer, {
        page: { id: "p", route: "p", title: "p", components: [{ id: "s", type: "scormViewer", enabled: true, props }] },
        globalSettings: {} as never,
        instituteId: "inst-1",
        tagName: "store",
        isPreviewMode,
      } as never));
    });
    const frame = el.querySelector("iframe[data-scorm-frame]") as HTMLIFrameElement;
    const post = (data: unknown, source: MessageEventSource | null = frame.contentWindow) =>
      act(() => {
        window.dispatchEvent(new MessageEvent("message", { data, source }));
      });
    const unmount = () => act(() => root.unmount());
    return { fetchMock, post, unmount };
  };

  it("posts the answers after a commit when saveResponses is on", async () => {
    vi.useFakeTimers();
    const { fetchMock, post, unmount } = await mount({ launchUrl: LAUNCH, saveResponses: true });
    await post(msg("SetValue", "cmi.interactions.0.id", "Q1"));
    await post(msg("SetValue", "cmi.interactions.0.learner_response", "2___Yes"));
    await post(msg("SetValue", "cmi.suspend_data", "N4Ig"));
    await post(msg("Commit"));
    expect(fetchMock).not.toHaveBeenCalled();
    await act(async () => {
      vi.advanceTimersByTime(SAVE_DELAY_MS);
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe(SCORM_PAGE_RESPONSE_SAVE_URL);
    const body = JSON.parse(String(init.body));
    expect(body).toMatchObject({
      institute_id: "inst-1",
      catalogue_tag: "store",
      launch_url: LAUNCH,
      cmi: { "cmi.interactions.0.id": "Q1", "cmi.interactions.0.learner_response": "2___Yes" },
    });
    expect(body.cmi["cmi.suspend_data"]).toBeUndefined();
    expect(body.visit_id).toMatch(/^[0-9a-f-]{36}$/);

    // Nothing new: a second commit sends nothing; a new answer is sent under the same visit.
    await post(msg("Commit"));
    await act(async () => {
      vi.advanceTimersByTime(SAVE_DELAY_MS);
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    await post(msg("SetValue", "cmi.interactions.1.id", "Q2"));
    await post(msg("Terminate"));
    expect(fetchMock).toHaveBeenCalledTimes(2);
    const second = JSON.parse(String((fetchMock.mock.calls[1] as unknown as [string, RequestInit])[1].body));
    expect(second.visit_id).toBe(body.visit_id);
    expect(second.cmi["cmi.interactions.1.id"]).toBe("Q2");
    await unmount();
  });

  it("stops sending a visit the server refused (4xx), retries when it was busy (429)", async () => {
    const refused = await mount({ launchUrl: LAUNCH, saveResponses: true }, false, 404);
    await refused.post(msg("SetValue", "cmi.interactions.0.id", "Q1"));
    await refused.post(msg("Terminate"));
    await act(async () => {});
    await refused.post(msg("SetValue", "cmi.interactions.1.id", "Q2"));
    await refused.post(msg("Terminate"));
    expect(refused.fetchMock).toHaveBeenCalledTimes(1);
    await refused.unmount();
    expect(refused.fetchMock).toHaveBeenCalledTimes(1);

    const busy = await mount({ launchUrl: LAUNCH, saveResponses: true }, false, 429);
    await busy.post(msg("SetValue", "cmi.interactions.0.id", "Q1"));
    await busy.post(msg("Terminate"));
    await act(async () => {});
    await busy.post(msg("Terminate"));
    expect(busy.fetchMock).toHaveBeenCalledTimes(2);
    await busy.unmount();
  });

  it("sends nothing when saveResponses is off (the default)", async () => {
    const { fetchMock, post, unmount } = await mount({ launchUrl: LAUNCH });
    await post(msg("SetValue", "cmi.interactions.0.id", "Q1"));
    await post(msg("Terminate"));
    await unmount();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("sends nothing from the page editor preview", async () => {
    const { fetchMock, post, unmount } = await mount({ launchUrl: LAUNCH, saveResponses: true }, true);
    await post(msg("SetValue", "cmi.interactions.0.id", "Q1"));
    await post(msg("Terminate"));
    await unmount();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("ignores messages that do not come from its own frame", async () => {
    const { fetchMock, post, unmount } = await mount({ launchUrl: LAUNCH, saveResponses: true });
    await post(msg("SetValue", "cmi.interactions.0.id", "Q1"), window);
    await post(msg("Terminate"), window);
    expect(fetchMock).not.toHaveBeenCalled();
    await unmount();
  });

  it("does not send a visit with no answers yet", async () => {
    const { fetchMock, post, unmount } = await mount({ launchUrl: LAUNCH, saveResponses: true });
    await post(msg("SetValue", "cmi.completion_status", "incomplete"));
    await post(msg("Terminate"));
    await unmount();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
