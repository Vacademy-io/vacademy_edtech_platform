// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { push, loc } = vi.hoisted(() => ({
  push: vi.fn(),
  loc: { pathname: "/site/homepage", searchStr: "" },
}));

vi.mock("@tanstack/react-router", () => ({
  useLocation: () => loc,
  useRouter: () => ({ history: { push } }),
}));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (_key: string, fallback: string) => fallback }),
}));
vi.mock("@/components/common/fit-image/FitImage", () => ({ FitImage: () => null }));
vi.mock("@/components/common/live-session-detail/LiveSessionDetailDialog", () => ({
  LiveSessionDetailDialog: (p: { sessionId: string | null; registerLabel?: string }) => (
    <div data-testid="popup" data-session={p.sessionId ?? ""} data-register={p.registerLabel ?? ""} />
  ),
}));
vi.mock("@/services/live-session-catalogue", () => ({
  formatSessionPrice: () => "₹100",
  formatSessionWhen: () => "20 Dec",
  listCatalogueLiveSessions: async () => [
    {
      session_id: "s1",
      schedule_id: "sc1",
      title: "Algebra live",
      starts_at: "2026-12-20T10:00:00Z",
      timezone: "Asia/Kolkata",
      is_paid: false,
      registration_url: "https://other.example.com/register/live-class?sessionId=s1",
    },
  ],
}));

import { LiveSessionsComponent, type LiveSessionsProps } from "./LiveSessionsComponent";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let root: Root | undefined;
let host: HTMLElement;

const show = async (props: Partial<LiveSessionsProps> = {}) => {
  host = document.body.appendChild(document.createElement("div"));
  root = createRoot(host);
  await act(async () => {
    root!.render(
      <QueryClientProvider client={new QueryClient()}>
        <LiveSessionsComponent instituteId="i1" {...props} />
      </QueryClientProvider>,
    );
  });
  await vi.waitFor(async () => {
    await act(async () => {});
    if (!host.textContent?.includes("Algebra live")) throw new Error("cards not shown yet");
  });
};
const popup = () => host.querySelector<HTMLElement>("[data-testid=popup]");

describe("LiveSessionsComponent card click", () => {
  beforeEach(() => {
    push.mockClear();
    loc.searchStr = "";
  });
  afterEach(() => {
    act(() => root?.unmount());
    host.remove();
  });

  it("opens the popup when the section has no openMode", async () => {
    await show({ registerLabel: "Join" });
    expect(host.querySelector("a")).toBeNull();
    act(() => host.querySelector("button")!.click());
    expect(push).toHaveBeenCalledWith("/site/homepage?webinar=s1");
    expect(popup()?.dataset.register).toBe("Join");
  });

  it("shows the deep-linked session in the popup", async () => {
    loc.searchStr = "?webinar=s1";
    await show({ openMode: "popup" });
    expect(popup()?.dataset.session).toBe("s1");
  });

  it("links to the full page on this domain in page mode, without a popup", async () => {
    await show({ openMode: "page" });
    const card = host.querySelector("a")!;
    expect(card.getAttribute("href")).toBe("/register/live-class?sessionId=s1");
    expect(card.getAttribute("target")).toBeNull();
    expect(popup()).toBeNull();
  });

  it("opens the full page in a new tab when asked", async () => {
    await show({ openMode: "page", openInNewTab: true });
    const card = host.querySelector("a")!;
    expect(card.getAttribute("target")).toBe("_blank");
    expect(card.getAttribute("rel")).toContain("noopener");
  });

  it("does not navigate from the builder preview", async () => {
    await show({ openMode: "page", isPreviewMode: true });
    expect(host.querySelector("a")!.hasAttribute("href")).toBe(false);
  });

  it("uses the section's card text", async () => {
    await show({ cardLabel: "Know more" });
    expect(host.textContent).toContain("Know more");
    expect(host.textContent).not.toContain("View details");
  });

  it("falls back to the default card text when it is blank", async () => {
    await show({ cardLabel: "  " });
    expect(host.textContent).toContain("View details");
  });
});
