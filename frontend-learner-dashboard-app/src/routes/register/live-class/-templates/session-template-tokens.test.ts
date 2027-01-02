import { describe, expect, it } from "vitest";
import {
  applySessionTokens,
  buildSessionTokens,
  mergeLabels,
  TEMPLATE_LABEL_KEYS,
  type SessionTokenInput,
} from "./session-template-tokens";
import { BUILTIN_TEMPLATES, BUILTIN_TEMPLATE_IDS } from "./builtin-templates";

const labels = Object.fromEntries(
  TEMPLATE_LABEL_KEYS.map((k) => [k, `L-${k}`]),
) as SessionTokenInput["labels"];

const input = (over: Partial<SessionTokenInput> = {}): SessionTokenInput => ({
  title: "Strategy <b>Masterclass</b>",
  subject: "Maths",
  startIso: "2026-12-19T13:30:00.000Z",
  descriptionHtml: "<p>Hello</p>",
  coverUrl: "https://example.test/cover.jpg",
  thumbnailUrl: null,
  labels,
  freeLabel: "Free",
  format: {
    date: () => "Saturday, 19 Dec 2026",
    dateShort: () => "19 Dec",
    month: () => "DEC",
    dayNum: () => "19",
    weekday: () => "Saturday",
    time: () => "07:00 PM",
    timezone: () => "IST",
  },
  ...over,
});

describe("applySessionTokens", () => {
  it("escapes text tokens but keeps the description's own markup", () => {
    const t = buildSessionTokens(input());
    const out = applySessionTokens(
      "<h1>{{session.title}}</h1>{{session.description_html}}",
      t,
    );
    expect(out).toContain("Strategy &lt;b&gt;Masterclass&lt;/b&gt;");
    expect(out).toContain('<div class="vx-rich"><p>Hello</p></div>');
  });

  it("keeps a block only when its value is present, and the inverse only when it is empty", () => {
    const t = buildSessionTokens(input({ thumbnailUrl: null }));
    const tpl =
      "{{#session.thumbnail}}[thumb]{{/session.thumbnail}}{{^session.thumbnail}}[none]{{/session.thumbnail}}" +
      "{{#session.cover}}[cover]{{/session.cover}}";
    expect(applySessionTokens(tpl, t)).toBe("[none][cover]");
  });

  it("handles an inverse block that wraps a positive one", () => {
    const tpl =
      "{{^session.cover}}{{#session.thumbnail}}[t]{{/session.thumbnail}}{{/session.cover}}";
    const noCover = buildSessionTokens(
      input({ coverUrl: null, thumbnailUrl: "https://example.test/t.jpg" }),
    );
    expect(applySessionTokens(tpl, noCover)).toBe("[t]");
    expect(applySessionTokens(tpl, buildSessionTokens(input()))).toBe("");
  });

  it("renders an unknown placeholder as empty", () => {
    expect(applySessionTokens("a{{session.nope}}b", {})).toBe("ab");
  });
});

describe("buildSessionTokens", () => {
  it("uses the thumbnail as background, falling back to the cover", () => {
    expect(
      buildSessionTokens(input({ thumbnailUrl: "https://example.test/t.jpg" }))[
        "session.background"
      ],
    ).toBe("https://example.test/t.jpg");
    expect(buildSessionTokens(input())["session.background"]).toBe(
      "https://example.test/cover.jpg",
    );
  });

  it("shows the price as the entry for a paid class and the free label otherwise", () => {
    expect(buildSessionTokens(input())["session.entry"]).toBe("Free");
    expect(buildSessionTokens(input({ price: "₹499" }))["session.entry"]).toBe(
      "₹499",
    );
  });

  it("drops the stored \"NONE\" subject placeholder, keeping a real subject", () => {
    expect(buildSessionTokens(input({ subject: "NONE" }))["session.subject"]).toBe("");
    expect(buildSessionTokens(input({ subject: " none " }))["session.subject"]).toBe("");
    expect(buildSessionTokens(input())["session.subject"]).toBe("Maths");
  });

  it("leaves the date fields empty when the class has no start time", () => {
    const t = buildSessionTokens(input({ startIso: null }));
    expect(t["session.date"]).toBe("");
    expect(t["session.timezone"]).toBe("");
  });

  it("carries the venue only for an in-person class", () => {
    expect(buildSessionTokens(input())["session.location"]).toBe("");
    expect(
      buildSessionTokens(input({ location: "Room 4, Floor 2" }))[
        "session.location"
      ],
    ).toBe("Room 4, Floor 2");
  });
});

describe("mergeLabels", () => {
  it("lets an institute override a known label and ignores blanks and unknown keys", () => {
    const merged = mergeLabels(labels as never, {
      register_heading: "  Join us  ",
      about: "   ",
      surprise: "x",
    });
    expect(merged.register_heading).toBe("Join us");
    expect(merged.about).toBe("L-about");
    expect("surprise" in merged).toBe(false);
  });
});

describe("built-in templates", () => {
  it("every template has a registration form spot and only uses known placeholders", () => {
    const known = new Set([
      ...[
        "title",
        "subject",
        "date",
        "date_short",
        "month",
        "day_num",
        "weekday",
        "time",
        "timezone",
        "location",
        "map_url",
        "price",
        "entry",
        "cover",
        "thumbnail",
        "background",
        "music",
        "description_html",
      ].map((k) => `session.${k}`),
      "institute.name",
      "institute.logo",
      ...TEMPLATE_LABEL_KEYS.map((k) => `label.${k}`),
    ]);
    for (const id of BUILTIN_TEMPLATE_IDS) {
      const { html, css } = BUILTIN_TEMPLATES[id];
      expect(html).toContain('data-vacademy="registration-form"');
      expect(css.length).toBeGreaterThan(100);
      for (const m of `${html}\n${css}`.matchAll(/\{\{[#^/]?\s*([\w.]+)\s*\}\}/g)) {
        expect(known.has(m[1]), `${id}: unknown placeholder ${m[1]}`).toBe(true);
      }
    }
  });

  it("no template ships a hard-coded image or a music control", () => {
    for (const id of BUILTIN_TEMPLATE_IDS) {
      const { html, css } = BUILTIN_TEMPLATES[id];
      expect(`${html}${css}`).not.toMatch(/https?:\/\/|data:image/);
      expect(html).not.toContain('data-vacademy="music"');
    }
  });
});
