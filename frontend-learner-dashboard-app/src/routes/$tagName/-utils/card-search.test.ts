// @vitest-environment jsdom
import { afterEach, describe, expect, it } from "vitest";
import { renderHtmlSection } from "./catalogue-html";
import { collectCards, matchesCardText, mountCardSearch } from "./card-search";

const card = (name: string, href: string) => `<a class="c" href="${href}"><p>${name}</p></a>`;
const block = (html: string) => ({ type: "htmlBlock", props: { html: `<div class="grid">${html}</div>` } });
const pages = [
  { route: "six", components: [block(card("Class 6 Maths", "/s/1?a=1"))] },
  { route: "jee", components: [block(card("JEE Physics 2026", "/s/2") + card("Class 6 Maths", "/s/1?a=2"))] },
];
const spot = '<div data-vacademy="card-search" data-target="c" data-route="six jee" aria-label="Search"><p>None</p></div>';

const mount = (html: string) => {
  const host = document.createElement("div");
  host.className = "catalogue-html-section";
  document.body.appendChild(host);
  renderHtmlSection(host, html, "");
  const teardown = mountCardSearch(host, pages);
  return { host, root: host.shadowRoot!, teardown };
};
const type = (root: ShadowRoot, value: string) => {
  const input = root.querySelector("input")!;
  input.value = value;
  input.dispatchEvent(new Event("input"));
};
const shown = (root: ShadowRoot) =>
  Array.from(root.querySelectorAll<HTMLElement>(".grid"))
    .filter((g) => g.style.display !== "none")
    .flatMap((g) => Array.from(g.querySelectorAll("p"), (p) => p.textContent));

afterEach(() => document.body.replaceChildren());

describe("card search", () => {
  it("matches every word, and numbers only whole", () => {
    expect(matchesCardText("physics jee", "jee physics 2026")).toBe(true);
    expect(matchesCardText("jee 6", "jee physics 2026")).toBe(false);
    expect(matchesCardText("class 6", "class 6 maths")).toBe(true);
    expect(matchesCardText("maths", "mathematics")).toBe(true);
  });

  it("lists a course once even when two pages link it", () => {
    expect(collectCards(pages, ["six", "jee"], "c")).toHaveLength(2);
  });

  it("searches the named pages and restores the page when cleared", () => {
    const { root } = mount(`${spot}<div class="grid">${card("Own card", "/x")}</div>`);
    type(root, "physics");
    expect(shown(root)).toEqual(["JEE Physics 2026"]);
    type(root, "");
    expect(shown(root)).toEqual(["Own card"]);
  });

  it("shows the author's message when nothing matches", () => {
    const { root } = mount(`${spot}<div class="grid">${card("Own card", "/x")}</div>`);
    type(root, "zzz");
    const message = Array.from(root.querySelectorAll<HTMLElement>("p")).find((p) => p.textContent === "None")!;
    expect(message.style.display).toBe("block");
    expect(shown(root)).toEqual([]);
  });

  it("hides the rest of a split list while searching, and gives it back", () => {
    const rest = mount(`<div class="grid">${card("More", "/y")}</div>`);
    const first = mount(`${spot}<div class="grid">${card("Own card", "/x")}</div>`);
    type(first.root, "maths");
    expect(rest.host.style.display).toBe("none");
    first.teardown();
    expect(rest.host.style.display).toBe("");
  });

  it("finds and shows cards by a name prepareCard puts in", () => {
    const host = document.createElement("div");
    host.className = "catalogue-html-section";
    document.body.appendChild(host);
    renderHtmlSection(host, `${spot}<div class="grid">${card("Own card", "/x")}</div>`, "");
    let renamed = false;
    mountCardSearch(host, pages, (c) => {
      const p = c.querySelector("p");
      if (renamed && p?.textContent === "JEE Physics 2026") p.textContent = "JEE Physics Crash Course";
    });
    const root = host.shadowRoot!;
    type(root, "crash");
    expect(shown(root)).toEqual([]);
    renamed = true; // the names arrive after the first search
    type(root, "crash course");
    expect(shown(root)).toEqual(["JEE Physics Crash Course"]);
  });

  it("leaves a block without the marker alone", () => {
    const { root } = mount(`<div class="grid">${card("Own card", "/x")}</div>`);
    expect(root.querySelector("input")).toBeNull();
  });
});
