// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";

/**
 * An institute that set its own privacy policy URL sends /privacy-policy
 * there. On a first visit nothing is stored when the page mounts — domain
 * routing resolves alongside it — so the redirect must still happen once
 * routing has resolved, not only for returning visitors.
 */

const routing = vi.hoisted(() => ({
  state: { isLoading: true, instituteId: null as string | null, instituteName: null, instituteThemeCode: null },
}));
const prefs = vi.hoisted(() => ({ store: new Map<string, string>() }));

vi.mock("@tanstack/react-router", () => ({
  createFileRoute: () => (opts: Record<string, unknown>) => ({ ...opts, useSearch: () => ({}) }),
  useNavigate: () => vi.fn(),
}));
vi.mock("react-i18next", async (orig) => ({
  ...(await orig<typeof import("react-i18next")>()),
  useTranslation: () => ({ t: (k: string) => k, i18n: { language: "en" } }),
}));
vi.mock("@/components/core/dashboard-loader", () => ({ DashboardLoader: () => null }));
vi.mock("@capacitor/preferences", () => ({
  Preferences: { get: async ({ key }: { key: string }) => ({ value: prefs.store.get(key) ?? null }) },
}));
vi.mock("@/hooks/use-domain-routing", () => ({ useDomainRouting: () => routing.state }));
vi.mock("@/services/domain-routing", () => ({
  peekDomainRouting: async () => null,
  getCachedRootCatalogueTag: () => null,
}));
vi.mock("@/utils/app-identity", async (orig) => ({
  ...(await orig<typeof import("@/utils/app-identity")>()),
  resolveCurrentAppIdentity: async () => ({ appName: null, appIds: [], host: "elevate.example" }),
}));

import { Route } from "./index";

const POLICY = "https://site.example/privacy";

describe("/privacy-policy redirect to the institute's own policy", () => {
  let root: Root | null = null;
  const assign = vi.fn();
  const Page = (Route as unknown as { component: React.FC }).component;

  const render = async () => {
    await act(async () => root!.render(React.createElement(Page)));
    await act(async () => {
      await new Promise((r) => setTimeout(r, 0));
    });
  };

  beforeEach(() => {
    assign.mockReset();
    prefs.store.clear();
    routing.state = { isLoading: true, instituteId: null, instituteName: null, instituteThemeCode: null };
    Object.defineProperty(window, "location", {
      configurable: true,
      value: { ...window.location, assign, href: "https://site.example/privacy-policy", pathname: "/privacy-policy", host: "site.example" },
    });
    const host = document.createElement("div");
    document.body.appendChild(host);
    root = createRoot(host);
  });

  afterEach(() => {
    act(() => root?.unmount());
    root = null;
    document.body.innerHTML = "";
  });

  it("redirects a first-time visitor once domain routing has resolved", async () => {
    await render();
    expect(assign).not.toHaveBeenCalled();

    // Routing resolves: it saves the institute's settings, then publishes the id.
    prefs.store.set("LEARNER_inst-1", JSON.stringify({ privacyPolicyUrl: POLICY }));
    routing.state = { ...routing.state, isLoading: false, instituteId: "inst-1" };
    await render();

    expect(assign).toHaveBeenCalledWith(POLICY);
  });

  it("still redirects a returning visitor straight from what is stored", async () => {
    prefs.store.set("InstituteId", "inst-1");
    prefs.store.set("LEARNER_inst-1", JSON.stringify({ privacyPolicyUrl: POLICY }));
    await render();
    expect(assign).toHaveBeenCalledWith(POLICY);
  });

  it("uses the visited site's policy, not the signed-in learner's own institute's", async () => {
    prefs.store.set("InstituteId", "learner-home");
    prefs.store.set("LEARNER_learner-home", JSON.stringify({ privacyPolicyUrl: "https://home.example/privacy" }));
    prefs.store.set("LEARNER_inst-1", JSON.stringify({ privacyPolicyUrl: POLICY }));
    routing.state = { ...routing.state, isLoading: false, instituteId: "inst-1" };
    await render();
    expect(assign).toHaveBeenLastCalledWith(POLICY);
    expect(assign).not.toHaveBeenCalledWith("https://home.example/privacy");
  });

  it("stays on the generic page when the configured URL is this page", async () => {
    prefs.store.set("LEARNER_inst-1", JSON.stringify({ privacyPolicyUrl: "https://site.example/privacy-policy" }));
    routing.state = { ...routing.state, isLoading: false, instituteId: "inst-1" };
    await render();
    expect(assign).not.toHaveBeenCalled();
  });
});
