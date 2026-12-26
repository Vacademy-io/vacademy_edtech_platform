import { sanitizeCustomHtml } from "./catalogue-html";

/**
 * A search box for card lists written as custom HTML (htmlBlock), where scripts
 * and form inputs are stripped. The author marks the spot:
 *
 *   <div data-vacademy="card-search" data-target="my-card"
 *        data-route="page-one page-two" aria-label="Search courses">
 *     <p>No courses found.</p>
 *   </div>
 *
 * data-target is the class every card carries, data-route the pages whose cards
 * are searched (include this page to search its own list). While there is a
 * query, matching cards replace the page's card grid; clearing it restores the
 * page. The author styles the input and keeps the spot hidden in CSS, so a site
 * build without this feature shows nothing.
 */

export interface SearchablePage {
  route?: string;
  components?: Array<{ type?: string; enabled?: boolean; props?: Record<string, unknown> } | null | undefined>;
}

const HOOK = '[data-vacademy="card-search"]';
const BLOCK_HOST = ".catalogue-html-section";
const MIN_CHARS = 2;

const normalize = (value: string | null | undefined): string => (value || "").toLowerCase().replace(/\s+/g, " ").trim();

const hasWord = (text: string, word: string): boolean => {
  // A number only matches whole: "6" is not in "2026".
  if (/^\d+$/.test(word)) return new RegExp(`(?<!\\d)${word}(?!\\d)`).test(text);
  // A trailing "s" is optional, so "maths" finds Mathematics.
  return text.includes(word) || (word.length > 3 && word.endsWith("s") && text.includes(word.slice(0, -1)));
};

/** Every word of the query must appear. */
export const matchesCardText = (query: string, text: string): boolean =>
  normalize(query)
    .split(" ")
    .filter(Boolean)
    .every((word) => hasWord(text, word));

const cardText = (card: Element): string => {
  const lines = Array.from(card.querySelectorAll("p"), (p) => p.textContent);
  return normalize(lines.length ? lines.join(" ") : card.textContent);
};

/** The cards of the named pages, once each: a course listed on two pages is one result. */
export const collectCards = (pages: SearchablePage[], routes: string[], cardClass: string): Element[] => {
  const seen = new Set<string>();
  const cards: Element[] = [];
  for (const route of routes) {
    for (const component of pages.find((p) => p.route === route)?.components || []) {
      if (component?.type !== "htmlBlock" || component.enabled === false) continue;
      const parsed = document.createElement("template");
      parsed.innerHTML = sanitizeCustomHtml(String(component.props?.html || ""));
      parsed.content.querySelectorAll(`.${cardClass}`).forEach((card) => {
        const href = card.getAttribute("href") || card.querySelector("a[href]")?.getAttribute("href") || "";
        // The same course may be linked with different query strings on this site.
        const key = (href.startsWith("/") ? href.split("?")[0] : href) || cardText(card);
        if (seen.has(key)) return;
        seen.add(key);
        cards.push(card);
      });
    }
  }
  return cards;
};

/**
 * Adds the search box to a rendered htmlBlock. Returns a teardown.
 * prepareCard runs on every listed card before each search (e.g. to put in the
 * courses' current names), so results and matching follow it.
 */
export const mountCardSearch = (
  host: HTMLElement,
  pages: SearchablePage[],
  prepareCard?: (card: Element) => void,
): (() => void) => {
  const nothing = () => {};
  const root = host.shadowRoot;
  const spot = root?.querySelector<HTMLElement>(HOOK);
  if (!root || !spot) return nothing;
  const cardClass = spot.getAttribute("data-target") || "";
  const routes = (spot.getAttribute("data-route") || "").split(/\s+/).filter(Boolean);
  if (!/^[\w-]+$/.test(cardClass) || !routes.length || !pages.length) return nothing;
  const grid = root.querySelector(`.${cardClass}`)?.parentElement;
  if (!grid) return nothing;

  const empty = spot.querySelector<HTMLElement>("p");
  const input = document.createElement("input");
  input.type = "search";
  input.placeholder = spot.getAttribute("aria-label") || "";
  input.setAttribute("aria-label", input.placeholder);
  const results = grid.cloneNode(false) as HTMLElement;
  results.setAttribute("aria-live", "polite");
  results.style.display = "none";
  grid.after(results);
  if (empty) {
    empty.style.display = "none";
    results.after(empty);
  }
  spot.appendChild(input);
  spot.style.display = "block";

  // A long list is split over several blocks; the others step aside during a search.
  let hidden: HTMLElement[] = [];
  const restoreOthers = () => {
    hidden.forEach((el) => (el.style.display = ""));
    hidden = [];
  };
  let cards: Element[] | null = null;

  const onInput = () => {
    const query = normalize(input.value);
    const active = query.length >= MIN_CHARS;
    restoreOthers();
    let found = 0;
    if (active) {
      cards ??= collectCards(pages, routes, cardClass);
      const matches = cards.filter((card) => {
        prepareCard?.(card);
        return matchesCardText(query, cardText(card));
      });
      found = matches.length;
      results.replaceChildren(...matches.map((card) => card.cloneNode(true)));
      hidden = Array.from(document.querySelectorAll<HTMLElement>(BLOCK_HOST)).filter(
        (el) => el !== host && el.shadowRoot?.querySelector(`.${cardClass}`),
      );
      hidden.forEach((el) => (el.style.display = "none"));
    }
    grid.style.display = active ? "none" : "";
    results.style.display = active && found ? "" : "none";
    if (empty) empty.style.display = active && !found ? "block" : "none";
  };

  input.addEventListener("input", onInput);
  return () => {
    input.removeEventListener("input", onInput);
    restoreOthers();
  };
};
