// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { sanitizeHtml } from "./utils";

describe("sanitizeHtml", () => {
  it("cleans what is inside a tag it unwraps", () => {
    const out = sanitizeHtml('<section><article><img src="x" onerror="go()"><p onclick="go()">Hi</p></article></section>');
    expect(out).not.toMatch(/onerror|onclick/);
    expect(out).toContain("Hi");
    expect(sanitizeHtml("<section><script>go()</script>ok</section>")).toBe("ok");
  });

  it("drops script links however they are written", () => {
    for (const href of ["javascript:go()", "java&#9;script:go()", " &#1;javascript:go()", "JaVaScRiPt:go()", "vbscript:go()", "data:text/html,x"]) {
      expect(sanitizeHtml(`<a href="${href}">x</a>`)).toBe("<a>x</a>");
    }
  });

  it("keeps ordinary content", () => {
    const html = '<p style="color:red">A <a href="https://example.org/a?b=1">link</a> <a href="/courses">c</a> <a href="mailto:a@b.c">m</a></p><img src="https://example.org/i.png" alt="i">';
    expect(sanitizeHtml(html)).toBe(html);
  });
});
