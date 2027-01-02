/**
 * Websites an institute built itself and asked us to serve as plain files.
 *
 * The files live in their own Cloudflare Pages project. On the institute's domain the edge
 * (functions/_middleware.ts) answers the addresses below from that project; every other
 * address stays with this app and its website builder. The app reads the same list, so a
 * link from a builder page (/blog) to one of these addresses loads the file, not the
 * builder page of the same name.
 *
 * No imports: used by the edge and by the app. A host that is not listed is never affected.
 */
export interface StaticSite {
  /** The Pages project that holds the files. It is always hidden from search engines. */
  origin: string;
  /** Off: the files can only be seen on `origin`, and the domain answers as before. */
  live: boolean;
  /** Pages, as visitors and search engines address them. They are also listed in the sitemap. */
  pages: readonly string[];
  /** Everything one level below these folders is a page too (a new guide needs no release). */
  pageFolders: readonly string[];
  /** Folders of images, scripts and videos. */
  assetFolders: readonly string[];
}

const ELEVATE_GUIDES = [
  "ailet",
  "ca-foundation-exam",
  "class-12-accountancy-board",
  "clat-cutoff",
  "clat-exam-pattern",
  "cuet-subjects-for-du",
  "iim-bangalore-ug",
  "ipmat-cutoff",
  "ipmat-practice-questions",
  "jipmat",
];

export const STATIC_SITES: Readonly<Record<string, StaticSite>> = {
  "elevateeducation.in": {
    origin: "https://elevate-site-9ke.pages.dev",
    // Turn on when Elevate has approved the files. Before that: publish files without the
    // noindex tags, and remove the /cuet -> /commerce redirect from the domain.
    live: false,
    pages: [
      "/", "/ipm", "/law", "/ca", "/commerce", "/cuet", "/guides/",
      ...ELEVATE_GUIDES.map((slug) => `/guides/${slug}`),
    ],
    pageFolders: ["/guides/"],
    assetFolders: ["/site-assets/"],
  },
};

/** Builder sites that are only drafts of another site: open to visitors, not to search engines. */
const HIDDEN_FROM_SEARCH: Readonly<Record<string, readonly string[]>> = {
  "elevateeducation.in": ["/elevate-v3"],
  "student.elevateeducation.in": ["/elevate-v3"],
};

/** With one of these the address is a sign-in return or the page editor's preview: the app's business. */
const APP_PARAMS = ["preview", "lc", "sso", "sso_code", "accessToken", "refreshToken"];

const hostKey = (hostname: string) => hostname.toLowerCase().replace(/^www\./, "");
const withoutSlash = (path: string) => path.replace(/\/+$/, "") || "/";

export function staticSiteOf(
  hostname: string,
  sites: Readonly<Record<string, StaticSite>> = STATIC_SITES
): StaticSite | null {
  const key = hostKey(hostname);
  const site = Object.prototype.hasOwnProperty.call(sites, key) ? sites[key] : undefined;
  return site?.live ? site : null;
}

export interface StaticTarget {
  kind: "page" | "asset";
  /** Where the file is. Pages are folders there, so their address ends in a slash. */
  url: string;
}

/** The file behind this address, or null when the address belongs to the app. */
export function staticTarget(
  url: { hostname: string; pathname: string; search: string },
  sites?: Readonly<Record<string, StaticSite>>
): StaticTarget | null {
  const site = staticSiteOf(url.hostname, sites);
  if (!site) return null;
  if (site.assetFolders.some((folder) => url.pathname.startsWith(folder))) {
    return { kind: "asset", url: site.origin + url.pathname };
  }
  const path = withoutSlash(url.pathname.toLowerCase());
  const isPage =
    site.pages.some((page) => withoutSlash(page) === path) ||
    site.pageFolders.some((folder) => path.startsWith(folder) && /^[a-z0-9-]+$/.test(path.slice(folder.length)));
  if (!isPage) return null;
  const params = new URLSearchParams(url.search);
  if (APP_PARAMS.some((name) => params.has(name))) return null;
  return { kind: "page", url: site.origin + (path === "/" ? "/" : `${path}/`) };
}

export function isHiddenFromSearch(hostname: string, pathname: string): boolean {
  const key = hostKey(hostname);
  if (!Object.prototype.hasOwnProperty.call(HIDDEN_FROM_SEARCH, key)) return false;
  const path = pathname.toLowerCase();
  return HIDDEN_FROM_SEARCH[key].some((root) => path === root || path.startsWith(`${root}/`));
}

interface AppHistory {
  push: (path: string, ...rest: never[]) => void;
  replace: (path: string, ...rest: never[]) => void;
}

/**
 * Links inside the app to one of the files: the browser loads it, and the app's own address
 * change never happens. It must not: once the app has put the address in the bar, Back from
 * the file would only change the address and leave the file on the screen.
 *
 * An address the browser is already on is left alone. The edge has decided that one, and
 * asking again would loop while the files are down.
 */
export function installStaticPageLinks(history: AppHistory): void {
  if (typeof window === "undefined" || !staticSiteOf(window.location.hostname)) return;
  for (const move of ["push", "replace"] as const) {
    const inApp = history[move];
    history[move] = (path, ...rest) => {
      const { hostname, href, pathname } = window.location;
      const next = new URL(path, href);
      const elsewhere = withoutSlash(next.pathname) !== withoutSlash(pathname);
      if (elsewhere && next.hostname === hostname && staticTarget(next)) {
        window.location[move === "push" ? "assign" : "replace"](next.href);
      } else {
        inApp(path, ...rest);
      }
    };
  }
}
