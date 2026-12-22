/**
 * The provider sign-in opens in a popup and hands its result back to the page that opened it.
 * Both pages are ours and share one address, so a result is sent to, and taken from, that
 * address only.
 */

/** True when a window message was sent by a page of this same site. */
export function isFromThisSite(event: Pick<MessageEvent, "origin">): boolean {
  return event.origin === window.location.origin;
}

/**
 * Where to go after sign-in. A web address or a path on this site is followed as it is;
 * anything else goes to the fallback.
 */
export function pageToOpen(target: unknown, fallback = "/dashboard"): string {
  if (typeof target !== "string" || !target.trim()) return fallback;
  try {
    const { protocol } = new URL(target, window.location.href);
    return protocol === "https:" || protocol === "http:" ? target : fallback;
  } catch {
    return fallback;
  }
}
