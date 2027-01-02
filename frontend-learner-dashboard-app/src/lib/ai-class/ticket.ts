/** Where the early script in index.html puts the ticket of the address it cleaned. */
const HELD = "__aiClassTicket";

function heldTicket(): string {
  const held = (window as unknown as Record<string, unknown>)[HELD] as { search?: unknown; ticket?: unknown } | undefined;
  return held && held.search === window.location.search && typeof held.ticket === "string" ? held.ticket : "";
}

/**
 * The ticket from a class link (`#t=<ticket>`), taken out of the address at
 * once (it is a pass: it should not stay in the address bar or in anything
 * that records addresses) and kept for this tab only, so that loading the page
 * again does not lose the class. As a rule the early script in index.html has
 * already taken it, before any other script ran.
 */
export function takeTicket(kept: string, scheduleId: string): string {
  if (typeof window === "undefined" || !scheduleId) return "";
  const found = /(?:^#|&)t=([^&]+)/.exec(window.location.hash);
  let ticket = "";
  try {
    ticket = found?.[1] ? decodeURIComponent(found[1]) : heldTicket();
    if (ticket) window.sessionStorage.setItem(kept + scheduleId, ticket);
    else ticket = window.sessionStorage.getItem(kept + scheduleId) ?? "";
  } catch {
    /* no storage here: the ticket lives as long as this page does */
  }
  if (found) window.history.replaceState(window.history.state, "", window.location.pathname + window.location.search);
  return ticket;
}

const BROWSER = "ai-class-browser";

/**
 * A name this browser made up for itself, the same each time where it can be
 * kept. Whoever comes into an open meeting only says who they are; this is what
 * keeps their seat, and what is private in it, theirs.
 */
export function browserName(): string {
  try {
    const kept = window.localStorage.getItem(BROWSER);
    if (kept && /^[0-9a-f]{32}$/.test(kept)) return kept;
  } catch {
    /* no storage here: a name for this page */
  }
  const made = Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
  try {
    window.localStorage.setItem(BROWSER, made);
  } catch {
    /* as above */
  }
  return made;
}
