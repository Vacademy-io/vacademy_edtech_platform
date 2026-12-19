// @vitest-environment jsdom
// The phone menu is a sheet whose open state sits in the app-level
// SidebarProvider, so it stays open across a route change unless the tapped
// entry closes it.
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  Outlet,
  RouterProvider,
} from "@tanstack/react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { SidebarProvider, useSidebar } from "@/components/ui/sidebar";
import { MySidebar } from "./mySidebar";

vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key: string) => key, i18n: { language: "en" } }),
  initReactI18next: { type: "3rdParty", init: () => undefined },
}));
vi.mock("@/services/student-display-settings", () => ({
  getStudentDisplaySettings: async () => ({
    sidebar: {
      tabs: [
        { id: "dashboard", route: "/dashboard", visible: true },
        {
          id: "learning-center",
          label: "Learning",
          visible: true,
          subTabs: [
            { id: "live", label: "Live Class", route: "/live", visible: true },
          ],
        },
      ],
    },
  }),
}));
vi.mock("@/services/chat/getChatEnabled", () => ({
  getChatEnabled: async () => false,
}));
vi.mock("@/services/chat/chatApi", () => ({
  CONVERSATIONS_KEY: ["conversations"],
  UNREAD_COUNT_KEY: ["unread"],
  getUnreadCount: async () => 0,
  listConversations: async () => [],
}));
vi.mock("@/constants/helper", () => ({ getInstituteId: async () => "inst" }));
vi.mock("@/routes/my-mentors/-services/my-mentors-service", () => ({
  handleGetMyMentors: () => ({ queryKey: ["mentors"], queryFn: async () => [] }),
  handleGetMentorDirectory: () => ({
    queryKey: ["directory"],
    queryFn: async () => [],
  }),
}));
vi.mock(
  "@/routes/syllabus-progress/-services/syllabus-progress-service",
  () => ({ hasSyllabus: () => false, useMySyllabus: () => ({}) })
);
vi.mock("@/components/survey/use-my-surveys", () => ({
  useMySurveys: () => ({ data: [] }),
}));
vi.mock("./utils", () => ({
  getHamBurgerSidebarItemsData: () => [],
  stripOfflineEntries: (items: unknown[]) => items,
  filterHamburgerMenuItemsWithPermissions: async () => [],
  getTerminology: () => "Learner",
  getTerminologyPlural: () => "Live Classes",
  readEngagementPlanFlag: () => false,
  ENGAGEMENT_PLAN_FLAG_EVENT: "engagement-plan",
}));
vi.mock("./useSidebar", () => ({ default: () => ({ instituteName: "Demo" }) }));
vi.mock("@/hooks/offline/use-offline-availability", () => ({
  useOfflineAvailable: () => true,
}));
vi.mock("@/hooks/use-student-permissions", () => ({
  useStudentPermissions: () => ({ permissions: null }),
}));
vi.mock("@/hooks/useIsIOS", () => ({
  useIsIOS: () => false,
  isIOSPlatform: () => false,
}));
vi.mock("@/hooks/use-fun-theme", () => ({ useFunTheme: () => false }));
vi.mock("@/components/fees/use-fees", () => ({
  useFeeDues: () => ({ show: false }),
}));
vi.mock("@capacitor/preferences", () => ({
  Preferences: {
    get: async () => ({ value: JSON.stringify({ full_name: "Asha Rao" }) }),
  },
}));

const OpenMenu = () => {
  const { setOpenMobile } = useSidebar();
  return (
    <button data-testid="open" onClick={() => setOpenMobile(true)}>
      open
    </button>
  );
};

// Like LayoutContainer, every page mounts its own sidebar under one provider.
const Page = () => (
  <>
    <OpenMenu />
    <MySidebar />
  </>
);

let root: Root;
let host: HTMLDivElement;

const flush = () =>
  act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 20));
  });

const menu = () => document.querySelector('[data-mobile="true"]');
const isOpen = () => menu()?.getAttribute("data-state") === "open";

const click = async (element: Element | null | undefined) => {
  expect(element).toBeTruthy();
  await act(async () => {
    (element as HTMLElement).click();
  });
  await flush();
};

const inMenu = (selector: string, text?: string) =>
  Array.from(menu()?.querySelectorAll(selector) ?? []).find(
    (node) => !text || node.textContent?.includes(text)
  );

const openMenu = async () => {
  await click(host.querySelector('[data-testid="open"]'));
  expect(isOpen()).toBe(true);
};

let router: ReturnType<typeof buildRouter>;

const buildRouter = () => {
  const rootRoute = createRootRoute({ component: Outlet });
  const paths = ["/dashboard", "/live", "/user-profile", "/logout"];
  return createRouter({
    routeTree: rootRoute.addChildren(
      paths.map((path) =>
        createRoute({
          getParentRoute: () => rootRoute,
          path,
          component: Page,
        })
      )
    ),
    history: createMemoryHistory({ initialEntries: ["/dashboard"] }),
  });
};

beforeEach(async () => {
  (globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;
  window.innerWidth = 390;
  window.matchMedia = ((query: string) => ({
    matches: true,
    media: query,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
  })) as unknown as typeof window.matchMedia;
  window.scrollTo = () => undefined;
  router = buildRouter();
  host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
  await router.load();
  await act(async () => {
    root.render(
      <QueryClientProvider client={new QueryClient()}>
        <SidebarProvider>
          <RouterProvider router={router as never} />
        </SidebarProvider>
      </QueryClientProvider>
    );
  });
  await flush();
});

afterEach(async () => {
  await act(async () => root.unmount());
  document.body.innerHTML = "";
});

describe("MySidebar on a phone", () => {
  it("closes after tapping an entry that opens another page", async () => {
    await openMenu();
    await click(inMenu("button", "Learning"));
    expect(isOpen()).toBe(true); // expanding a group keeps the menu open
    await click(inMenu("a", "Live Class"));
    expect(router.state.location.pathname).toBe("/live");
    expect(isOpen()).toBe(false);
  });

  it("closes after tapping the entry for the page already open", async () => {
    await openMenu();
    await click(inMenu("a", "sidebar.tabs.dashboard"));
    expect(router.state.location.pathname).toBe("/dashboard");
    expect(isOpen()).toBe(false);
  });

  it("closes after tapping the profile row", async () => {
    await openMenu();
    await click(inMenu("button", "Asha Rao"));
    expect(router.state.location.pathname).toBe("/user-profile");
    expect(isOpen()).toBe(false);
  });

  it("closes after tapping log out", async () => {
    await openMenu();
    await click(inMenu('button[aria-label="common.logOut"]'));
    expect(router.state.location.pathname).toBe("/logout");
    expect(isOpen()).toBe(false);
  });
});
