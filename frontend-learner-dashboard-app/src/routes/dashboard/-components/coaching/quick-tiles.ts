import type { StudentSidebarTabConfig } from "@/types/student-display-settings";
import { isExternalNavRoute, normalizeNavRoute } from "@/lib/student-layout";

export type CoachTone = "blue" | "violet" | "coral" | "green" | "amber" | "teal" | "pink" | "slate";

/** One page of the learner's own menu, as the grid draws it. */
export interface MenuPage {
  id: string;
  /** Typed by the institute, or "" for a built-in page (named by the grid). */
  label: string;
  route: string;
  external: boolean;
}

/** Pages the built-in menu entries lead to when the settings name no route. */
const DEFAULT_ROUTES: Record<string, string> = {
  referral: "/referral",
  attendance: "/learning-centre/attendance",
  chat: "/chat",
  "my-mentors": "/my-mentors",
  "daily-tasks": "/engagement",
  "my-syllabus": "/syllabus-progress",
  fees: "/fees",
  surveys: "/surveys",
};

/** Pages the app itself adds to the menu; the grid follows the same answers. */
const DATA_DRIVEN = ["chat", "daily-tasks", "my-syllabus", "fees", "surveys"] as const;
export type DataDrivenPage = (typeof DATA_DRIVEN)[number];

/** Addresses that only send the learner on to another page. */
const LEADS_TO: Record<string, string> = { "/study-library": "/study-library/courses" };

/** The page a route opens, without its search or a closing slash: two entries for one page are one tile. */
export const pageOf = (route: string): string => {
  const path = (route.split(/[?#]/)[0] ?? "").replace(/\/+$/, "") || "/";
  return LEADS_TO[path] ?? path;
};

/** "homework-list" as "Homework list": a menu entry nobody named, as the side menu writes it. */
export const nameFromId = (id: string): string => {
  const words = id.replace(/[-_]+/g, " ").trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
};

/** Tiles in a row, so that none is left alone under a full one: four, or three for 3, 5, 6 and 9 of them. */
export const tileColumns = (count: number): 3 | 4 => ([3, 5, 6, 9].includes(count) ? 3 : 4);

/**
 * Every page the side menu links to, in the menu's order: a group's own pages
 * in place of the group. The home itself is left out, and so is a page the
 * menu would not show this learner.
 */
export function menuPages(
  tabs: readonly StudentSidebarTabConfig[],
  available: Record<DataDrivenPage, boolean>,
): MenuPage[] {
  const pages: MenuPage[] = [];
  const add = (id: string, label: string | undefined, rawRoute: string | undefined) => {
    const typed = rawRoute || DEFAULT_ROUTES[id];
    if (!typed) return;
    const route = normalizeNavRoute(typed);
    const external = isExternalNavRoute(route);
    const page = external ? route : pageOf(route);
    if (page === "/" || page === "/dashboard") return;
    if (pages.some((item) => (item.external ? item.route : pageOf(item.route)) === page)) return;
    pages.push({ id, label: label?.trim() ?? "", route, external });
  };

  for (const tab of tabs) {
    if ((DATA_DRIVEN as readonly string[]).includes(tab.id) && !available[tab.id as DataDrivenPage]) continue;
    if (tab.visible === false) continue;
    const subTabs = (tab.subTabs ?? []).filter((sub) => sub.visible !== false);
    if (subTabs.length > 0) subTabs.forEach((sub) => add(sub.id, sub.label, sub.route));
    else add(tab.id, tab.label, tab.route);
  }
  for (const id of DATA_DRIVEN) {
    if (available[id] && !tabs.some((tab) => tab.id === id)) add(id, "", undefined);
  }
  return pages;
}

/** The hue of a page's tile; a page the institute added takes the next in turn. */
const TONE_BY_ROUTE: Record<string, CoachTone> = {
  "/study-library/courses": "blue",
  "/study-library/live-class": "coral",
  "/assessment/examination": "violet",
  "/assessment/reports": "teal",
  "/learning-centre/attendance": "green",
  "/chat": "pink",
  "/my-mentors": "amber",
  "/engagement": "green",
  "/syllabus-progress": "teal",
  "/fees": "amber",
  "/surveys": "slate",
  "/referral": "pink",
  "/homework/list": "amber",
  "/homework/reports": "slate",
};
const IN_TURN: readonly CoachTone[] = ["slate", "teal", "amber", "violet", "green", "blue"];

export const toneOf = (route: string, index: number): CoachTone =>
  TONE_BY_ROUTE[pageOf(route)] ?? IN_TURN[index % IN_TURN.length]!;
