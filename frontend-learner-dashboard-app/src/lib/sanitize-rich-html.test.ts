// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { isAllowedEmbedSrc, sanitizeRichHtml } from "./sanitize-rich-html";

describe("sanitizeRichHtml", () => {
  it("keeps ordinary formatting, styles, classes and links", () => {
    const out = sanitizeRichHtml(
      '<h2 style="color:red" class="c">T</h2><ul><li><strong>b</strong></li></ul><a href="https://a.com" target="_blank">l</a>',
    );
    expect(out).toContain('style="color:red"');
    expect(out).toContain('class="c"');
    expect(out).toContain("<strong>b</strong>");
    expect(out).toContain('target="_blank"');
    expect(out).toContain('rel="noopener noreferrer"');
  });

  it("removes scripts, handler attributes and script URLs", () => {
    const out = sanitizeRichHtml(
      '<p>hi<script>x()</script></p><img src="a.png" onerror="x()"><a href="javascript:x()">l</a>',
    );
    expect(out).not.toContain("script");
    expect(out).not.toContain("onerror");
    expect(out).toContain("<img");
  });

  it("keeps video embeds from allowed hosts with their attributes", () => {
    const out = sanitizeRichHtml(
      '<iframe src="https://www.youtube.com/embed/abc" allow="autoplay" allowfullscreen frameborder="0" style="width:100%"></iframe>',
    );
    expect(out).toContain("<iframe");
    expect(out).toContain('allow="autoplay"');
    expect(out).toContain("allowfullscreen");
    expect(out).toContain('frameborder="0"');
    expect(out).toContain('style="width:100%"');
  });

  it("drops other frames", () => {
    expect(sanitizeRichHtml('<iframe src="https://example.com/x"></iframe><p>ok</p>')).toBe("<p>ok</p>");
    expect(sanitizeRichHtml('<iframe src="http://www.youtube.com/embed/a"></iframe>')).toBe("");
    expect(sanitizeRichHtml("<iframe></iframe>")).toBe("");
    expect(sanitizeRichHtml('<iframe src="https://www.youtube.com/embed/a" srcdoc="<p>x</p>"></iframe>')).not.toContain(
      "srcdoc",
    );
  });

  it("returns an empty string for empty input", () => {
    expect(sanitizeRichHtml(null)).toBe("");
    expect(sanitizeRichHtml(undefined)).toBe("");
  });
});

describe("isAllowedEmbedSrc", () => {
  it("accepts the listed hosts and vacademy.io hosts over https", () => {
    for (const src of [
      "https://youtube.com/embed/a",
      "https://www.youtube-nocookie.com/embed/a",
      "https://player.vimeo.com/video/1",
      "https://media.vacademy.io/x",
    ]) {
      expect(isAllowedEmbedSrc(src)).toBe(true);
    }
  });

  it("rejects other hosts and look-alikes", () => {
    for (const src of [
      "https://evilvacademy.io/x",
      "https://vacademy.io.example.com/x",
      "https://vimeo.com/1",
      "http://www.youtube.com/embed/a",
      "not a url",
      "",
    ]) {
      expect(isAllowedEmbedSrc(src)).toBe(false);
    }
  });
});
