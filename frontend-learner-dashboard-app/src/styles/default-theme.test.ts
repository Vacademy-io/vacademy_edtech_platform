import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { skinClasses } from "@/routes/dashboard/-components/engagement/engagement-tone";

/**
 * styles/default-theme.css restyles the signed-in screens of every institute
 * that picked no skin. These checks read the sheet as text and hold the three
 * promises it makes: it never reaches a skinned page, it never reaches a page
 * outside the signed-in shell, and it leaves the side menu alone for an
 * institute that authored its own menu colours or page background.
 */
const here = dirname(fileURLToPath(import.meta.url));
const sheet = readFileSync(resolve(here, "default-theme.css"), "utf8");
const source = (path: string) => readFileSync(resolve(here, "..", path), "utf8");

/** What marks the learner's own navigation menu (mySidebar.tsx). */
const MENU_MARKERS = [".nav-on-canvas", "[data-nav-main]", "[data-nav-user]"];

const SKIN_CLASSES = [".ui-vibrant", ".ui-play", ".ui-corporate", ".ui-fun", ".ui-skin-held"];

/** Every selector in the sheet, one per entry, with its declarations. */
function rules(css: string): { selector: string; body: string }[] {
  const bare = css.replace(/\/\*[\s\S]*?\*\//g, "");
  const out: { selector: string; body: string }[] = [];
  // Rule blocks hold no nested braces once the at-rule wrappers are opened up.
  const flat = bare.replace(/@media[^{]*\{([\s\S]*?\})\s*\}/g, "$1");
  for (const match of flat.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const body = match[2].trim();
    for (const selector of splitSelectorList(match[1])) {
      out.push({ selector, body });
    }
  }
  return out;
}

/** Splits `a, b` at the top level only, so `:not(.x, .y)` stays whole. */
function splitSelectorList(list: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let current = "";
  for (const char of list) {
    if (char === "(") depth += 1;
    if (char === ")") depth -= 1;
    if (char === "," && depth === 0) {
      parts.push(current);
      current = "";
    } else {
      current += char;
    }
  }
  parts.push(current);
  return parts.map((part) => part.replace(/\s+/g, " ").trim()).filter(Boolean);
}

/** The compound selector on <html>: everything up to the first descendant space. */
function htmlCompound(selector: string): string {
  let depth = 0;
  for (let i = 0; i < selector.length; i += 1) {
    const char = selector[i];
    if (char === "(" || char === "[") depth += 1;
    if (char === ")" || char === "]") depth -= 1;
    if (char === " " && depth === 0) return selector.slice(0, i);
  }
  return selector;
}

const all = rules(sheet);

describe("default-theme.css", () => {
  it("is read with its rules", () => {
    expect(all.length).toBeGreaterThan(20);
  });

  it("keys every rule on the absence of every skin", () => {
    for (const { selector } of all) {
      const html = htmlCompound(selector);
      // Guarded directly, or inside :where() where the guard must add no weight.
      expect(/^html(:where\()?:not\(/.test(html), selector).toBe(true);
      for (const skin of SKIN_CLASSES) {
        // Inside a :not(), in either spelling: :not(.a, .b) or :not(.a):not(.b).
        const excluded = new RegExp(`:not\\([^)]*${skin.replace(".", "\\.")}(?![\\w-])[^)]*\\)`).test(html);
        expect(excluded, `${selector} does not stand down for ${skin}`).toBe(true);
      }
    }
  });

  it("styles nothing outside the signed-in shell and the learner's own side menu", () => {
    for (const { selector, body } of all) {
      const html = htmlCompound(selector);
      const rest = selector.slice(html.length).trim();
      // A rule on <html> itself may only declare the sheet's own values.
      if (rest === "") {
        const properties = body
          .split(";")
          .map((line) => line.split(":")[0].trim())
          .filter(Boolean);
        expect(properties.length, selector).toBeGreaterThan(0);
        for (const property of properties) {
          expect(property.startsWith("--dflt-"), `${selector} sets ${property} on <html>`).toBe(true);
        }
        continue;
      }
      // The shared <Sidebar> ([data-sidebar="sidebar"]) is not a scope: the
      // parent portal is built on it too. A menu rule has to name one of the
      // markers only the learner's navigation menu carries.
      const scoped = rest.includes("[data-app-shell]") || MENU_MARKERS.some((marker) => rest.includes(marker));
      expect(scoped, `${selector} is not scoped to the shell or the learner's side menu`).toBe(true);
    }
  });

  const menuRules = all.filter(
    ({ selector }) =>
      selector.includes("[data-sidebar") || selector.includes(".nav-on-canvas") || selector.includes("[data-nav-"),
  );

  it("leaves the side menu to an institute that set its own menu colours or page background", () => {
    expect(menuRules.length).toBeGreaterThan(5);
    for (const { selector } of menuRules) {
      const html = htmlCompound(selector);
      expect(html.includes(":not([data-ui-nav])"), selector).toBe(true);
      expect(html.includes(":not([data-ui-page-bg])"), selector).toBe(true);
    }
  });

  it("keeps the keyboard focus ring on a menu row", () => {
    // A menu row shows focus with Tailwind's ring, which is a box-shadow. A
    // bare box-shadow on the row (or `none`) would take the ring off it.
    const rows = menuRules.filter(({ selector }) => /\[data-sidebar="menu-(sub-)?button"\]/.test(selector));
    expect(rows.length).toBeGreaterThan(1);
    const shadowed = rows.filter(({ body }) => /(^|;|\s)box-shadow\s*:/.test(body));
    expect(shadowed.length).toBeGreaterThan(0);
    for (const { selector, body } of shadowed) {
      expect(body, selector).toContain(
        "box-shadow: var(--tw-ring-offset-shadow, 0 0 #0000), var(--tw-ring-shadow, 0 0 #0000), var(--tw-shadow)",
      );
    }
  });

  it("selects only on markers the app really sets", () => {
    // The sheet stands down, or opts in, on attributes and classes written by
    // the app. If one is renamed there, the rules that read it stop matching
    // (or stop standing down) with every other check still green.
    const theme = source("providers/theme/theme-provider.tsx");
    expect(theme).toContain('setAttribute("data-ui-nav"');
    expect(theme).toContain('removeAttribute("data-ui-nav"');

    const menu = ["mySidebar.tsx", "non-collapsible-item.tsx", "collapsible-item.tsx"]
      .map((file) => source(`components/common/layout-container/sidebar/${file}`))
      .join("\n");
    expect(menu).toContain('"nav-on-canvas"');
    const markers = new Set(sheet.replace(/\/\*[\s\S]*?\*\//g, "").match(/\[data-nav-[a-z-]+\]/g));
    expect(markers.size).toBeGreaterThan(2);
    for (const marker of markers) {
      expect(menu, marker).toContain(`${marker.slice(1, -1)}=`);
    }

    expect(source("components/common/layout-container/layout-container.tsx")).toContain('data-app-shell=""');
    expect(source("components/ui/card.tsx")).toContain('data-card=""');
    expect(sheet).toContain("[data-inline-loader]");
    expect(source("components/core/dashboard-loader/index.tsx")).toContain("data-inline-loader=");
  });

  it("keeps the page tint off an institute's own page background", () => {
    const canvasRules = all.filter(({ body }) => /(^|;|\s)--canvas\s*:/.test(body));
    expect(canvasRules.length).toBeGreaterThan(0);
    for (const { selector } of canvasRules) {
      expect(htmlCompound(selector).includes(":not([data-ui-page-bg])"), selector).toBe(true);
    }
  });

  it("keeps secondary text readable on the page tint and on a muted chip", () => {
    // WCAG AA for small text is 4.5:1. The stock grey clears it on white only.
    // Every declaration of the name in the sheet (the shell's and the menu's).
    const triplets = (name: string) => {
      const found = [...sheet.matchAll(new RegExp(`${name}\\s*:\\s*([\\d.]+)\\s+([\\d.]+)%\\s+([\\d.]+)%`, "g"))];
      expect(found.length, name).toBeGreaterThan(0);
      return found.map((match) => match.slice(1, 4).map(Number) as [number, number, number]);
    };
    const triplet = (name: string) => triplets(name)[0];
    const luminance = ([h, s, l]: [number, number, number]) => {
      const sat = s / 100;
      const light = l / 100;
      const chroma = (1 - Math.abs(2 * light - 1)) * sat;
      const x = chroma * (1 - Math.abs(((h / 60) % 2) - 1));
      const m = light - chroma / 2;
      const sector = Math.floor(h / 60) % 6;
      const rgb = [
        [chroma, x, 0],
        [x, chroma, 0],
        [0, chroma, x],
        [0, x, chroma],
        [x, 0, chroma],
        [chroma, 0, x],
      ][sector].map((channel) => {
        const value = channel + m;
        return value <= 0.03928 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
      });
      return 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2];
    };
    const contrast = (a: number, b: number) => (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    const greys = triplets("--muted-foreground");
    // The shell's, and one for each of the two menu rules (desktop panel, phone sheet).
    expect(greys.length).toBe(3);
    for (const grey of greys) {
      const text = luminance(grey);
      expect(contrast(text, 1)).toBeGreaterThanOrEqual(4.5);
      expect(contrast(text, luminance(triplet("--dflt-canvas")))).toBeGreaterThanOrEqual(4.5);
      expect(contrast(text, luminance(triplet("--muted")))).toBeGreaterThanOrEqual(4.5);
    }
  });

  it("gives a card its shadow and corner wherever it takes the outline away", () => {
    // The card rules use the chained :not() spelling; the values they read must
    // be declared under the same spelling, or a browser that understands one
    // and not the other would draw cards with no edge at all.
    const declares = (name: string) =>
      all.filter(({ body }) => new RegExp(`(^|;|\\s)${name}\\s*:`).test(body)).map(({ selector }) => selector);
    const chained = "html:not(.ui-vibrant):not(.ui-play):not(.ui-corporate):not(.ui-fun):not(.ui-skin-held)";
    for (const name of ["--dflt-card-shadow", "--dflt-card-shadow-hover", "--dflt-card-radius", "--dflt-card-radius-inner"]) {
      expect(declares(name), name).toEqual([chained]);
    }
    const floating = all.filter(({ body }) => body.includes("var(--dflt-card-shadow)"));
    expect(floating.length).toBeGreaterThan(0);
    for (const { selector } of floating) {
      expect(selector.startsWith(chained), selector).toBe(true);
    }
  });

  it("leaves a card the edge colour it asked for", () => {
    // Taking a card's outline away is a default. Written at full weight it
    // would also wipe a colour the card carries as a signal (overdue fees,
    // an unread alert). So outside the one !important answer to index.css,
    // every rule that sets a card's border colour sits in :where().
    const cardEdges = all.filter(
      ({ selector, body }) =>
        selector.includes("[data-card]") && /(^|;|\s)border-color\s*:/.test(body) && !body.includes("!important"),
    );
    expect(cardEdges.length).toBe(2);
    for (const { selector } of cardEdges) {
      const html = htmlCompound(selector);
      expect(html.startsWith("html:where("), selector).toBe(true);
      // Everything after <html> that is not inside :where() or :is().
      const weighted = selector
        .slice(html.length)
        .replace(/:where\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)/g, "")
        .trim();
      // ...is nothing, or one :is() of class-name matches: a single class of weight.
      expect(weighted === "" || /^:is\((\[class[~^*]="[ \w:/-]+"\](, )?)+\)$/.test(weighted), selector).toBe(true);
      // A panel inside another card keeps its hairline.
      expect(selector).toContain(":not(:is([data-card], [data-dflt-card], .dflt-card) *)");
    }
  });

  it("draws a card's own ring in front of its lift", () => {
    // A bare box-shadow would overwrite Tailwind's ring (it is a box-shadow
    // too) and take the selection or focus ring off a card.
    const lifts = all.filter(({ selector, body }) => selector.includes("[data-card]") && /(^|;|\s)box-shadow\s*:/.test(body));
    expect(lifts.length).toBe(1);
    expect(lifts[0].body).toContain("var(--tw-ring-offset-shadow, 0 0 #0000), var(--tw-ring-shadow, 0 0 #0000), var(--tw-shadow)");
    const shadows = all.filter(({ selector, body }) => selector.includes("[data-card]") && body.includes("var(--dflt-card-shadow"));
    for (const { body } of shadows) {
      expect(body).toMatch(/--tw-shadow\s*:\s*var\(--dflt-card-shadow(-hover)?\)/);
    }
  });

  it("floats the shared class-string card the daily-tasks screens use", () => {
    // skinClasses("card") is a class string, so it is marked with a class
    // (dflt-card) where JSX shells use the data-dflt-card attribute.
    expect(skinClasses("card").split(" ")).toContain("dflt-card");
    expect(sheet).toContain(":is([data-card], [data-dflt-card], .dflt-card)");
  });
});
