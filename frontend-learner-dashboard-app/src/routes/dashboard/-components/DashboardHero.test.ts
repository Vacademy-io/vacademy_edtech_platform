// @vitest-environment jsdom
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { DashboardHero, type DashboardHeroProps } from "./DashboardHero";

vi.mock("react-i18next", () => ({
  useTranslation: () => ({ t: (key: string) => key }),
}));
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => vi.fn() }));
vi.mock("@/assets/play-illustrations", () => ({
  playIllustrations: new Proxy({}, { get: () => "x.svg" }),
}));
vi.mock("@/components/common/layout-container/sidebar/utils", () => ({
  getTerminology: (_: string, fallback: string) => fallback,
  getTerminologyPlural: (_: string, fallback: string) => `${fallback}s`,
}));

const render = (over: Partial<DashboardHeroProps>) =>
  renderToStaticMarkup(
    createElement(DashboardHero, {
      userName: "A",
      liveSessions: [],
      isLoadingLive: false,
      hasAnyProgress: true,
      resume: null,
      resumeResolving: false,
      coursesBand: false,
      studyLibraryLoaded: true,
      onJoinSession: () => {},
      showGettingStarted: true,
      ...over,
    }),
  );

const RESUME = { slideId: "s", slideTitle: "A lesson", open: () => {} };

describe("DashboardHero", () => {
  it("shows a confirmed lesson even while the rest of the page is out", () => {
    const html = render({ resume: RESUME, studyLibraryLoaded: false, hasAnyProgress: false });
    expect(html).toContain("data-resume-band");
    expect(html).not.toContain('aria-busy="true"');
  });

  it("holds the slot while the answer is out", () => {
    expect(render({ resumeResolving: true })).toContain('aria-busy="true"');
    expect(render({ studyLibraryLoaded: false })).toContain('aria-busy="true"');
  });

  it("swaps the slot for the courses band when no lesson came, even with the first-run question open", () => {
    const html = render({ coursesBand: true, studyLibraryLoaded: false, hasAnyProgress: false });
    expect(html).toContain("data-courses-band");
    expect(html).toContain("hero.goToCourses");
    expect(html).not.toContain('aria-busy="true"');
    expect(html).not.toContain("dashboardHero.getStartedTitle");
  });

  it("does not repeat the Continue Learning title in the courses band", () => {
    // The list right under the hero is titled Continue Learning; the band that
    // held the slot names the courses and nothing else.
    const html = render({ coursesBand: true });
    expect(html).toContain("dashboardHero.coursesBandTitle");
    expect(html).toContain("dashboardHero.coursesBandHint");
    expect(html).not.toContain("continueLearning.title");
  });

  it("gives the lesson, the courses and the loading shapes one text column height", () => {
    // Whatever replaces the loading shapes must not move the page: the three
    // share a minimum height, and what is shorter is centred in it (a column
    // of lines by justify-center, the courses band's icon-and-lines row by
    // items-center).
    const textColumn = (html: string) => {
      const at = html.indexOf("min-h-20");
      expect(at).toBeGreaterThan(-1);
      return html.slice(html.lastIndexOf("<div", at), html.indexOf(">", at));
    };
    const lesson = textColumn(render({ resume: RESUME }));
    const courses = textColumn(render({ coursesBand: true }));
    const loading = textColumn(render({ resumeResolving: true }));
    for (const column of [lesson, courses, loading]) {
      expect(column).toContain("min-h-20");
      expect(column).toContain("flex-1");
    }
    expect(lesson).toContain("flex-col justify-center");
    expect(loading).toContain("flex-col justify-center");
    expect(courses).toContain("flex-row items-center");
  });

  it("shows no first-run copy while the first-run question is open", () => {
    const html = render({ studyLibraryLoaded: false, hasAnyProgress: false });
    expect(html).not.toContain("dashboardHero.getStartedTitle");
  });

  it("gives a learner known to be new the checklist, not the courses band", () => {
    const html = render({ coursesBand: true, hasAnyProgress: false });
    expect(html).toContain("dashboardHero.getStartedTitle");
    expect(html).not.toContain("data-courses-band");
  });

  it("keeps the courses band for a new learner whose institute turned the checklist off", () => {
    const html = render({ coursesBand: true, hasAnyProgress: false, showGettingStarted: false });
    expect(html).toContain("data-courses-band");
  });

  it("prefers the lesson to the courses band", () => {
    const html = render({ coursesBand: true, resume: RESUME });
    expect(html).toContain("data-resume-band");
    expect(html).not.toContain("data-courses-band");
  });

  it("renders nothing for a returning learner with no slot held", () => {
    expect(render({})).toBe("");
  });

  it("marks every band as a card for the default look", () => {
    // The default look's page is a soft canvas: a band with only its quiet tint
    // would have no edge there, so each one is a white card (dflt-card, floated
    // by styles/default-theme.css; the class does nothing under any skin).
    const bands = [
      render({ resume: RESUME }),
      render({ coursesBand: true }),
      render({ resumeResolving: true }),
      render({ hasAnyProgress: false }),
    ];
    for (const html of bands) {
      const section = html.slice(0, html.indexOf(">"));
      expect(section).toContain("<section");
      expect(section).toContain("dflt-card");
      expect(section).toContain("dflt:bg-card");
    }
  });

  it("names the room instead of offering Join for a class held only there", () => {
    const start = new Date(Date.now() - 5 * 60_000);
    const pad = (n: number) => String(n).padStart(2, "0");
    const live = (delivery_mode?: string) =>
      render({
        liveSessions: [
          {
            session_id: "c",
            title: "Physics",
            meeting_date: `${start.getFullYear()}-${pad(start.getMonth() + 1)}-${pad(start.getDate())}`,
            start_time: `${pad(start.getHours())}:${pad(start.getMinutes())}:00`,
            last_entry_time: `${pad((start.getHours() + 1) % 24)}:${pad(start.getMinutes())}:00`,
            delivery_mode,
            place: delivery_mode ? { name: "Room 4" } : undefined,
          } as never,
        ],
      });
    expect(live()).toContain("hero.join");
    expect(live("BOTH")).toContain("hero.join");
    const room = live("IN_PERSON");
    expect(room).toContain("Room 4");
    expect(room).not.toContain("hero.join");
  });
});
