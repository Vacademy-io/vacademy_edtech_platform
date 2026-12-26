// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import axios, { AxiosError, type AxiosResponse } from "axios";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SessionLoginForm } from "@/routes/study-library/live-class/$username/components/SessionLoginForm";

const lookup = vi.hoisted(() => vi.fn());
vi.mock("axios", async (original) => {
  const real = await original<typeof import("axios")>();
  return { ...real, default: Object.assign(lookup, real.default, { post: vi.fn() }) };
});
vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => vi.fn() }));
vi.mock("@/components/common/layout-container/sidebar/utils", () => ({ getTerminology: () => "Live Session" }));
vi.mock("@/lib/analytics", () => ({ identifyUser: vi.fn() }));
vi.mock("@/lib/auth/sessionUtility", () => ({
  setTokenInStorage: vi.fn(async () => {}),
  getTokenDecodedData: () => ({ user: "u-1", authorities: { "i-1": {} } }),
}));
vi.mock("@/services/fetchAndStoreInstituteDetails", () => ({ fetchAndStoreInstituteDetails: vi.fn(async () => {}) }));
vi.mock("@/services/studentDetails", () => ({ fetchAndStoreStudentDetails: vi.fn(async () => {}) }));
vi.mock("@/services/student-display-settings", () => ({ getStudentDisplaySettings: vi.fn() }));

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

describe("SessionLoginForm", () => {
  let host: HTMLDivElement;
  let root: Root;
  const onLoginSuccess = vi.fn();
  const post = vi.mocked(axios.post);

  const open = async () => {
    await act(async () =>
      root.render(
        <QueryClientProvider client={new QueryClient()}>
          <SessionLoginForm username="asha" instituteId="i-1" onLoginSuccess={onLoginSuccess} onNavigate={() => {}} />
        </QueryClientProvider>,
      ),
    );
    await act(async () => void (await new Promise((done) => setTimeout(done, 20))));
  };

  beforeEach(() => {
    vi.spyOn(console, "error").mockImplementation(() => {});
    host = document.body.appendChild(document.createElement("div"));
    root = createRoot(host);
    lookup.mockReset();
    post.mockReset();
    onLoginSuccess.mockClear();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
  });

  it("signs in when the lookup answers with nothing but the username", async () => {
    lookup.mockResolvedValue({ data: { username: "asha" } });
    post.mockResolvedValue({ data: { accessToken: "a", refreshToken: "r" } });
    await open();
    expect(post).toHaveBeenCalledTimes(1);
    expect(post.mock.calls[0][1]).toEqual({ username: "asha", institute_id: "i-1", route: "LIVE_CLASS" });
    expect(onLoginSuccess).toHaveBeenCalledTimes(1);
  });

  const answer = (status: number) =>
    new AxiosError("refused", undefined, undefined, undefined, { status } as AxiosResponse);

  it.each([401, 404])("offers an emailed code when the link alone is answered %i", async (status) => {
    lookup.mockResolvedValue({ data: { username: "asha" } });
    post.mockRejectedValue(answer(status));
    await open();
    expect(host.textContent).toContain("linkSignIn.sendCode");
    expect(host.querySelector("a")!.textContent).toContain("linkSignIn.otherWay");
    expect(onLoginSuccess).not.toHaveBeenCalled();
  });

  it("offers the same when the lookup does not find the username", async () => {
    lookup.mockRejectedValue(answer(404));
    await open();
    expect(post).not.toHaveBeenCalled();
    expect(host.textContent).toContain("linkSignIn.sendCode");
    expect(host.querySelector("a")!.textContent).toContain("linkSignIn.otherWay");
  });

  it("keeps the form for another try when the lookup itself fails", async () => {
    lookup.mockRejectedValue(new Error("network"));
    await open();
    expect(post).not.toHaveBeenCalled();
    expect(host.querySelector("input")).not.toBeNull();
  });
});
