/**
 * The "sidebar" streams mega menu (header megaMenuStyle "sidebar"): streams in a
 * column on the left (title + subtitle, the selected one tinted with an arrow),
 * the selected stream's categories as cards on the right, and a help box under
 * them. Only MegaMenuNavItem reads these, and only when the header opts in.
 *
 * In this style the authored texts are reused, so the editor needs no new fields:
 *   eyebrow  → the help box title ("Not sure which program fits?")
 *   footnote → the help box text
 *   helpLabel + helpRoute → the help box link ("Find my right path")
 */

/** Full width under the bar, white, rounded bottom corners, soft shadow. */
export const SIDEBAR_PANEL =
  "absolute start-0 end-0 top-full z-catalogue-dropdown max-h-screen-80 overflow-y-auto overscroll-contain rounded-b-3xl border-t border-catalogue-border bg-catalogue-bg-elevated shadow-xl animate-in fade-in-0 slide-in-from-top-1 duration-200 motion-reduce:animate-none";
export const SIDEBAR_PANEL_INNER = "mx-auto w-full max-w-7xl px-4 py-3 sm:px-6 lg:px-8 lg:py-4";

/** Two columns from lg: the stream list, a hairline, then the cards + help box. */
export const SIDEBAR_LAYOUT = "grid gap-4 lg:grid-cols-[minmax(0,18rem)_minmax(0,1fr)] lg:gap-0"; // design-lint-ignore: fixed-width stream column beside the card area
export const SIDEBAR_LIST = "flex flex-col gap-0.5 lg:border-e lg:border-catalogue-border lg:pe-4";
export const sidebarStreamClass = (selected: boolean): string =>
  `group flex w-full items-center gap-3 rounded-xl px-3 py-2 text-start transition-colors duration-200 ${
    selected ? "bg-palette-cream" : "hover:bg-palette-cream/60"
  }`;
/** Title row: the "Coming soon" tag sits beside the title, not on a line of its own. */
export const SIDEBAR_STREAM_HEAD = "flex flex-wrap items-center gap-x-2 gap-y-1";
export const SIDEBAR_STREAM_TITLE = "block text-base font-semibold leading-5 text-catalogue-text-primary";
export const SIDEBAR_STREAM_SUB = "mt-0.5 block truncate text-xs leading-4 text-catalogue-text-muted";
export const sidebarStreamArrow = (selected: boolean): string =>
  `size-4 shrink-0 text-palette-primary transition-opacity duration-200 rtl:rotate-180 ${selected ? "opacity-100" : "opacity-0 group-hover:opacity-60"}`;

export const SIDEBAR_RIGHT = "flex min-w-0 flex-col gap-3 lg:ps-4";
export const SIDEBAR_CARDS = "grid gap-2 sm:grid-cols-2 xl:grid-cols-3";
export const sidebarCardClass = (interactive: boolean): string =>
  `group flex h-full w-full items-center gap-3 rounded-xl border border-catalogue-border bg-catalogue-bg-elevated px-3 py-2 text-start transition-colors duration-200${
    interactive ? " hover:border-palette-border-strong hover:bg-palette-cream/50 focus-visible:border-palette-border-strong focus-visible:outline-none" : ""
  }`;
export const SIDEBAR_CARD_ICON = "size-9";
/** A card with no image: a line icon on a cream disc (the site's own mega menu look). */
export const SIDEBAR_CARD_ICON_PLAIN =
  "flex size-9 shrink-0 items-center justify-center rounded-full bg-palette-cream text-palette-primary";
export const SIDEBAR_CARD_GLYPH = "size-5";
export const SIDEBAR_CARD_TITLE = "line-clamp-2 text-sm font-semibold leading-5 text-catalogue-text-primary";
export const SIDEBAR_CARD_SUB = "block truncate text-xs leading-4 text-catalogue-text-muted";

/** "Not sure which program fits?" — cream box under the cards. */
export const SIDEBAR_HELP =
  "mt-auto flex flex-col gap-2 rounded-xl border border-palette-border bg-palette-cream px-4 py-3 sm:flex-row sm:items-center sm:justify-between";
export const SIDEBAR_HELP_TITLE = "text-sm font-semibold leading-5 text-catalogue-text-primary";
export const SIDEBAR_HELP_TEXT = "text-xs leading-4 text-catalogue-text-secondary";
export const SIDEBAR_HELP_LINK =
  "inline-flex shrink-0 items-center gap-2 text-sm font-semibold text-palette-primary hover:underline underline-offset-4";
export const SIDEBAR_HELP_LINK_ICON =
  "flex size-7 items-center justify-center rounded-full border border-palette-border text-palette-primary";
