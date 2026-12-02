// @vitest-environment jsdom
/**
 * megaMenuStyle "sidebar": streams listed down the left (title + subtitle), the
 * selected stream's categories as cards (each following its own link_url), and
 * a help box built from eyebrow (title), footnote (text) and helpLabel/helpRoute.
 */
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { afterEach, describe, expect, it, vi } from "vitest";

const mocks = vi.hoisted(() => ({
  location: { pathname: "/new/about", searchStr: "", search: {}, href: "/new/about", hash: "" },
  fetchTree: vi.fn(),
}));

vi.mock("@tanstack/react-router", () => ({
  useNavigate: () => () => Promise.resolve(),
  useLocation: () => mocks.location,
  useRouter: () => ({ history: { push: vi.fn(), replace: vi.fn() } }),
}));
vi.mock("react-i18next", () => ({
  useTranslation: () => ({
    t: (key: string, a?: unknown, b?: unknown) => {
      const opts = (typeof a === "object" && a) || (typeof b === "object" && b) || {};
      const o = opts as Record<string, unknown>;
      const text = typeof a === "string" ? a : typeof o.defaultValue === "string" ? o.defaultValue : key;
      return text.replace(/\{\{(\w+)\}\}/g, (_: string, k: string) => String(o[k] ?? ""));
    },
  }),
}));
vi.mock("@/constants/urls", () => ({ BASE_URL: "https://api.test", urlCourseDetails: "https://api.test/v2/search" }));
vi.mock("@/hooks/use-domain-routing", () => ({
  useDomainRouting: () => ({
    instituteId: "inst-1",
    instituteName: "Test Institute",
    instituteLogoFileId: null,
    homeIconClickRoute: null,
  }),
}));
vi.mock("@/services/upload_file", () => ({ getPublicUrlWithoutLogin: vi.fn(async () => null) }));
vi.mock("@/services/domain-routing", () => ({ getCachedRootCatalogueTag: () => null }));
vi.mock("../../-stores/cart-store", () => ({
  useCartStore: () => ({ getItemCountByMode: async () => 0, items: [], syncCart: async () => {} }),
}));
vi.mock("@/hooks/useIsIOS", () => ({ isIOSPlatform: () => false }));
vi.mock("@capacitor/core", () => ({ Capacitor: { getPlatform: () => "web" } }));
vi.mock("@/lib/auth/sessionUtility", () => ({ getAccessToken: async () => null, isTokenExpired: () => true }));
vi.mock("@/components/announcements", () => ({ SystemAlertsBar: () => null }));
vi.mock("@/components/common/layout-container/sidebar/logoutSidebar", () => ({ LogoutSidebar: () => null }));
vi.mock("@/components/common/layout-container/sidebar/useSidebar", () => ({
  default: () => ({ setSidebarOpen: vi.fn() }),
}));
vi.mock("@/components/common/auth/modal/AuthModal", () => ({ AuthModal: () => null }));
vi.mock("@/services/student-display-settings", () => ({
  getStudentDisplaySettings: async () => ({ signup: { enabled: true, presentation: "page" } }),
}));
vi.mock(
  "../../-services/folder-library-service",
  async (importOriginal: () => Promise<Record<string, unknown>>) => ({
    ...(await importOriginal()),
    fetchPublicFolderTree: mocks.fetchTree,
  }),
);
vi.mock("../site-cart/use-site-cart", () => ({ useSiteCart: () => ({ items: [], hydrated: true }) }));
vi.mock("../site-cart/SiteCartDrawer", () => ({ SiteCartDrawer: () => null }));
vi.mock("../site-cart/pending-purchases", () => ({ reconcilePendingPurchases: async () => {} }));
vi.mock("../site-cart/payment-status", () => ({ fetchPaymentOutcome: async () => null }));

import { HeaderComponent } from "../components/HeaderComponent";

const h = React.createElement;
(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const HEADER_PROPS = {
  logo: "https://cdn.test/logo.png",
  title: "Test Institute",
  megaMenuStyle: "sidebar",
  navigation: [
    {
      label: "Programs",
      route: "/programs",
      type: "megaMenu" as const,
      megaMenu: {
        libraryId: "lib-1",
        eyebrow: "Not sure which program fits?",
        footnote: "Start with a psychometric career assessment.",
        helpLabel: "Find my right path",
        helpRoute: "https://example.org/career-counselling",
      },
    },
  ],
  authLinks: [{ label: "Login", route: "login", style: "text" }],
};

const TREE = {
  library: { id: "lib-1", name: "Programs menu" },
  roots: [
    {
      id: "school",
      node_type: "FOLDER",
      title: "School Excellence",
      subtitle: "Classes 6–10, Classes 11 & 12",
      children: [
        { id: "c610", node_type: "FOLDER", title: "Classes 6–10", subtitle: "Foundation Programs", link_url: "/edumall-courses?folder=a", children: [] },
        { id: "c1112", node_type: "FOLDER", title: "Classes 11 & 12", subtitle: "Board Preparation", link_url: "https://learn.example.org/board", children: [] },
      ],
    },
    {
      id: "govt",
      node_type: "FOLDER",
      title: "Government Careers",
      subtitle: "UPSC & GPSC, PSI & Constable",
      children: [{ id: "upsc", node_type: "FOLDER", title: "UPSC & GPSC", subtitle: "Civil Services", link_url: "/edumall-courses?folder=u", children: [] }],
    },
  ],
};

let container: HTMLDivElement;
let root: Root;

const flush = async (times = 5) => {
  for (let i = 0; i < times; i++) {
    await act(async () => {
      await new Promise((r) => setTimeout(r, 0));
    });
  }
};

afterEach(async () => {
  await act(async () => root.unmount());
  container.remove();
});

const renderHeader = async () => {
  mocks.fetchTree.mockResolvedValue(TREE);
  const settings = {
    courseCatalogeType: { enabled: false, value: "Course" },
    layout: { header: { id: "h", type: "header", enabled: true, props: HEADER_PROPS } },
  };
  const catalogue = { globalSettings: settings, pages: [{ id: "home", route: "", title: "Home", components: [] }] };
  container = document.createElement("div");
  document.body.appendChild(container);
  root = createRoot(container);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  await act(async () => {
    root.render(
      h(
        QueryClientProvider,
        { client },
        h(HeaderComponent as unknown as React.FC<Record<string, unknown>>, {
          tagName: "new",
          instituteId: "inst-1",
          catalogueData: catalogue,
          globalSettings: settings,
          ...HEADER_PROPS,
        }),
      ),
    );
  });
  await flush();
  const trigger = container.querySelector("nav [aria-controls]") as HTMLElement;
  await act(async () => trigger.click());
  await flush();
  return { trigger, panel: () => container.querySelector('[role="region"]') as HTMLElement | null };
};

describe("sidebar mega menu panel (megaMenuStyle: sidebar)", () => {
  it("lists the streams on the left and the selected stream's categories as linked cards", async () => {
    const { panel } = await renderHeader();
    const p = panel()!;
    expect(p).not.toBeNull();
    expect(p.className).toContain("rounded-b-3xl");
    const streams = Array.from(p.querySelectorAll("ul")[0].querySelectorAll("li"));
    expect(streams.map((li) => li.textContent)).toEqual([
      "School ExcellenceClasses 6–10, Classes 11 & 12",
      "Government CareersUPSC & GPSC, PSI & Constable",
    ]);
    const cards = Array.from(p.querySelectorAll("ul")[1].querySelectorAll("a"));
    expect(cards.map((a) => a.textContent)).toEqual(["Classes 6–10Foundation Programs", "Classes 11 & 12Board Preparation"]);
    expect(cards[1].getAttribute("href")).toBe("https://learn.example.org/board");
    expect(cards[1].getAttribute("target")).toBe("_blank");
    // no image: a line icon on a cream disc, not a letter
    expect(cards[0].querySelector("span.bg-palette-cream svg")).not.toBeNull();
  });

  it("switches the cards to the stream that gets focus", async () => {
    const { panel } = await renderHeader();
    const govt = panel()!.querySelectorAll("ul")[0].querySelectorAll("li")[1].firstElementChild as HTMLElement;
    await act(async () => govt.focus());
    await flush(2);
    const cards = Array.from(panel()!.querySelectorAll("ul")[1].querySelectorAll("a"));
    expect(cards.map((a) => a.textContent)).toEqual(["UPSC & GPSCCivil Services"]);
  });

  it("shows the help box from eyebrow, footnote and the help link", async () => {
    const { panel } = await renderHeader();
    const text = panel()!.textContent || "";
    expect(text).toContain("Not sure which program fits?");
    expect(text).toContain("Start with a psychometric career assessment.");
    const help = Array.from(panel()!.querySelectorAll("a")).find((a) => a.textContent?.includes("Find my right path"))!;
    expect(help.getAttribute("href")).toBe("https://example.org/career-counselling");
  });

  it("stays open when the trigger is clicked again (hover already opened it)", async () => {
    const { trigger, panel } = await renderHeader();
    await act(async () => trigger.click());
    await flush(2);
    expect(panel()).not.toBeNull();
  });
});
