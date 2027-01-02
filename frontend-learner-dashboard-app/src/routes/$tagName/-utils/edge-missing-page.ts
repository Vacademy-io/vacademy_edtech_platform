/**
 * Does an address on a website's own domain lead nowhere?
 *
 * Cloudflare Pages answers every unknown path with the app and status 200, so a mistyped
 * address told search engines it was a real page. The edge (functions/_middleware.ts)
 * answers 404 instead, but only when this says "missing", which takes the backend's own
 * word for it: the site's page list was read, and the backend said it has no such site or
 * post. A lookup that failed, was slow, or returned anything unexpected is "unknown", and
 * the address then keeps the answer it always had. A real page must never become a 404.
 *
 * Pure apart from the `lookup` passed in: no React, no DOM.
 */

/** What the backend said about one record. */
export type Lookup<T> = { found: T } | "missing" | "unknown";

export interface SitePage {
  id?: string;
  route?: string;
  /** Former addresses, which forward to the page. */
  aliases?: unknown;
  components?: Array<{ type?: string; enabled?: boolean }>;
}

export interface SiteLookups {
  /** The pages of the site stored under a tag. */
  site: (tag: string) => Promise<Lookup<SitePage[]>>;
  /** A published blog post. */
  post: (slug: string) => Promise<Lookup<true>>;
}

/** A course page: a uuid, or digits (the same rule as RootMountedSegment). */
const COURSE_ID = /^(?:\d+|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;

const norm = (value: unknown): string =>
  typeof value === "string" ? value.trim().replace(/^\/+|\/+$/g, "").toLowerCase() : "";

const decode = (segment: string): string => {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
};

const answersTo = (page: SitePage, segment: string): boolean =>
  [page.route, page.id, ...(Array.isArray(page.aliases) ? page.aliases : [])].some((name) => norm(name) === segment);

const shows = (page: SitePage, type: string): boolean =>
  (page.components || []).some((c) => c?.type === type && c.enabled !== false);

/**
 * True only for an address nothing answers to. `segments` are the path's parts after any
 * check for app routes and files; `rootTag` is the site served at "/".
 */
export async function isMissingPage(segments: string[], rootTag: string, lookup: SiteLookups): Promise<boolean> {
  if (segments.length === 0) return false;
  const segs = segments.map(decode);
  const first = norm(segs[0]);
  // "/home" and "/<tag>" are forwarded; a course id is settled by the course page itself.
  if (!first || first === "home" || first === "homepage" || first === norm(rootTag)) return false;
  if (segs.length <= 2 && COURSE_ID.test(segs[segs.length - 1])) return false;

  const root = await lookup.site(rootTag);
  if (typeof root === "string" || root.found.length === 0) return false;

  const page = root.found.find((p) => answersTo(p, first));
  if (page) {
    // "/<blog page>/<post>". A page that lists jobs uses the same shape for a job, and any
    // other page simply ignores what follows its own address.
    if (segs.length !== 2 || !shows(page, "blog") || shows(page, "jobOpenings")) return false;
    return (await lookup.post(segs[1])) === "missing";
  }

  // Not a page of this site: the first part may be another site on the same domain.
  return (await lookup.site(segs[0])) === "missing";
}
