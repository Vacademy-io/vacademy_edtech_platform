/**
 * Real addresses for the route links of a pasted HTML page.
 *
 * `<a data-vacademy="route" data-route="ipm">` navigates through a click
 * handler (bindHtmlActions) and is stored without an href, so a crawler finds
 * no link to follow and the page it points to stays unknown to search engines.
 * After the page has rendered, each such anchor gets the address the click
 * already goes to. The click handler still prevents the browser's own
 * navigation, so a click behaves exactly as before; the href only lets search
 * engines, "open in new tab" and "copy link" see the address.
 *
 * Without an href an anchor is not a link to the browser, so it never got the
 * browser's link colour or underline. A zero-specificity rule keeps it that way
 * for the anchors given an href here; any rule in the page's own CSS still wins.
 */

/** Marks an anchor whose href was added here (and only those get the style below). */
export const AUTO_HREF_ATTR = "data-vacademy-href";

export const AUTO_HREF_STYLE = `:where(a[${AUTO_HREF_ATTR}]){color:inherit;text-decoration:none}`;

/**
 * Gives every route anchor without an href its address. `pagePath` turns a page
 * slug into the site's address (root-mounted or /{tag}/…). An anchor that
 * already has an href, and any non-anchor hook, is left as it is.
 */
export const addRouteLinkHrefs = (
  root: ShadowRoot | DocumentFragment | Element,
  pagePath: (route: string) => string
): number => {
  let added = 0;
  root.querySelectorAll<HTMLAnchorElement>('a[data-vacademy="route"]').forEach((a) => {
    if (a.hasAttribute("href")) return;
    const [path, query] = (a.getAttribute("data-route") || "").split("?");
    a.setAttribute("href", pagePath(path) + (query ? `?${query}` : ""));
    a.setAttribute(AUTO_HREF_ATTR, "");
    added += 1;
  });
  if (added > 0) {
    const style = (root.ownerDocument || document).createElement("style");
    style.setAttribute(AUTO_HREF_ATTR, "");
    style.textContent = AUTO_HREF_STYLE;
    root.insertBefore(style, root.firstChild);
  }
  return added;
};
