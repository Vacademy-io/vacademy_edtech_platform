// @vitest-environment jsdom
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { DashboardDefaultHero } from "./DashboardDefaultHero";

const mount = (markup: string) => {
  const host = document.createElement("div");
  host.innerHTML = markup;
  return host;
};

describe("DashboardDefaultHero", () => {
  it("shows the greeting as the page heading, with the fact and the date", () => {
    const host = mount(
      renderToStaticMarkup(
        <DashboardDefaultHero
          initials="NT"
          greeting="Good morning, Naman"
          fact="3 of 7 live sessions this week"
          dateText="Friday, December 25"
        />,
      ),
    );
    const headings = host.querySelectorAll("h1");
    expect(headings).toHaveLength(1);
    expect(headings[0].textContent).toBe("Good morning, Naman");
    expect(host.textContent).toContain("3 of 7 live sessions this week");
    expect(host.textContent).toContain("Friday, December 25");
  });

  it("is one of the default look's cards", () => {
    const host = mount(
      renderToStaticMarkup(<DashboardDefaultHero initials="N" greeting="Hello" dateText="Today" />),
    );
    expect(host.firstElementChild?.tagName).toBe("SECTION");
    expect(host.firstElementChild?.hasAttribute("data-dflt-card")).toBe(true);
  });

  it("keeps its decoration and the initials tile away from screen readers", () => {
    const host = mount(
      renderToStaticMarkup(<DashboardDefaultHero initials="NT" greeting="Hello" dateText="Today" />),
    );
    // Every decorative shape (the band's own spans) and every icon is hidden.
    const shapes = Array.from(host.querySelectorAll("section > span"));
    const icons = Array.from(host.querySelectorAll("svg"));
    expect(shapes.length).toBeGreaterThan(0);
    expect(icons.length).toBeGreaterThan(0);
    for (const node of [...shapes, ...icons]) {
      expect(node.getAttribute("aria-hidden")).toBe("true");
    }
    // So is the initials tile: the greeting beside it already names the learner.
    const tile = Array.from(host.querySelectorAll("[aria-hidden]")).find((node) => node.textContent === "NT");
    expect(tile).toBeDefined();
    // The tile is filled with the brand colour and takes the theme's own ink
    // for it, so a pale brand never leaves a pale letter on white.
    expect(tile?.className).toContain("bg-primary");
    expect(tile?.className).toContain("text-primary-foreground");
  });

  it("writes the fact line in ink, not in the muted grey", () => {
    // The band is a wash of the brand colour; the muted grey is too faint on
    // it for small text with almost every brand.
    const host = mount(
      renderToStaticMarkup(
        <DashboardDefaultHero initials="N" greeting="Hello" fact="2 classes today" dateText="Today" />,
      ),
    );
    const fact = Array.from(host.querySelectorAll("p")).find((node) => node.textContent === "2 classes today");
    expect(fact).toBeDefined();
    expect(fact?.className).toContain("text-foreground");
    expect(fact?.className).not.toContain("text-muted-foreground");
  });

  it("leaves out the fact line and the rows when there are none", () => {
    const host = mount(
      renderToStaticMarkup(<DashboardDefaultHero initials="N" greeting="Hello" dateText="Today" />),
    );
    // The date is the only paragraph.
    expect(host.querySelectorAll("p")).toHaveLength(1);
    expect(host.querySelector("section > div:last-child")?.className).not.toContain("empty:hidden");
  });

  it("carries the day's review rows inside the band", () => {
    const host = mount(
      renderToStaticMarkup(
        <DashboardDefaultHero initials="N" greeting="Hello" dateText="Today">
          <a href="/review-queue">Today&apos;s review: 15 questions</a>
        </DashboardDefaultHero>,
      ),
    );
    const rows = host.querySelector("section > div:last-child");
    // A wrapper whose rows all render nothing collapses instead of leaving a gap.
    expect(rows?.className).toContain("empty:hidden");
    expect(rows?.querySelector("a")?.textContent).toBe("Today's review: 15 questions");
  });
});
