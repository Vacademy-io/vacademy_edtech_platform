// @vitest-environment jsdom
/**
 * Route links of a pasted HTML page get the address their click goes to,
 * without changing how anything looks or any link the author wrote.
 */
import { describe, expect, it } from "vitest";
import { AUTO_HREF_ATTR, addRouteLinkHrefs } from "./html-route-links";

const shadow = (html: string) => {
  const host = document.createElement("div");
  document.body.appendChild(host);
  const root = host.attachShadow({ mode: "open" });
  root.innerHTML = html;
  return root;
};
const pagePath = (r: string) => (r ? `/${r}` : "/");

describe("addRouteLinkHrefs", () => {
  it("gives route anchors their page address, keeping a query string", () => {
    const root = shadow(
      '<a data-vacademy="route" data-route="ipm">IPM</a>' +
        '<a data-vacademy="route" data-route="">Home</a>' +
        '<a data-vacademy="route" data-route="c-1?enrollInviteId=9">Course</a>'
    );
    expect(addRouteLinkHrefs(root, pagePath)).toBe(3);
    const hrefs = Array.from(root.querySelectorAll("a")).map((a) => a.getAttribute("href"));
    expect(hrefs).toEqual(["/ipm", "/", "/c-1?enrollInviteId=9"]);
    root.querySelectorAll("a").forEach((a) => expect(a.hasAttribute(AUTO_HREF_ATTR)).toBe(true));
  });

  it("leaves an author's own href, other hooks and non-anchors alone", () => {
    const root = shadow(
      '<a data-vacademy="route" data-route="law" href="/custom">Law</a>' +
        '<button data-vacademy="route" data-route="ca">CA</button>' +
        '<a data-vacademy="scroll" data-target="faq">FAQ</a>' +
        '<a href="https://x.example">X</a>'
    );
    expect(addRouteLinkHrefs(root, pagePath)).toBe(0);
    expect(root.querySelector('a[data-route="law"]')!.getAttribute("href")).toBe("/custom");
    expect(root.querySelector("button")!.hasAttribute("href")).toBe(false);
    expect(root.querySelector('a[data-vacademy="scroll"]')!.hasAttribute("href")).toBe(false);
    expect(root.querySelector("style")).toBeNull();
  });

  it("adds one zero-specificity style, first, so the page's own CSS still wins", () => {
    const root = shadow('<style>a{color:red}</style><a data-vacademy="route" data-route="ipm">IPM</a>');
    addRouteLinkHrefs(root, pagePath);
    const first = root.firstElementChild as HTMLStyleElement;
    expect(first.tagName).toBe("STYLE");
    expect(first.textContent).toBe(`:where(a[${AUTO_HREF_ATTR}]){color:inherit;text-decoration:none}`);
    expect(root.querySelectorAll("style")).toHaveLength(2);
  });
});
