// Cloudflare Pages middleware that injects Open Graph meta tags
// for social media crawlers (WhatsApp, Facebook, Twitter, etc.)
// by fetching institute branding from the domain-routing API.

// Site languages (?lang=hi): the same pure helpers the app uses for its own
// <title>, so crawlers and visitors read one set of rules. Both files are
// dependency-free (no React, no DOM); a site without languages never reaches
// any of this.
import { LOCALE_PARAM, translateText, type CatalogueI18nSettings } from "../src/routes/$tagName/-utils/catalogue-i18n";
import {
  hreflangAlternates,
  localizedPageUrl,
  seoLocaleContext,
  withHtmlLang,
} from "../src/routes/$tagName/-utils/catalogue-seo";
// The shop: pure helpers, no React and no DOM. A site without
// globalSettings.commerce never reaches any of them.
import {
  collectionHead,
  edgeLocale,
  edgeShopOf,
  edgeTargetOf,
  findCategory,
  firstGalleryImage,
  injectHead,
  leadImageUrl,
  looksLikeCommercePath,
  preloadImageTag,
  productHead,
  redirectDecision,
  redirectLookupPath,
  seedTag,
  type EdgeHead,
  type EdgeShop,
} from "../src/routes/$tagName/-components/commerce/edge/commerce-edge";
import {
  embedFonts,
  firstScreenSource,
  googleFontsCssUrl,
  injectFirstScreen,
  lettersOf,
  pickFontFaces,
  renderFirstScreen,
} from "../src/routes/$tagName/-utils/catalogue-first-screen";
import {
  COPY_LIFETIME_SECONDS,
  copyKey,
  readCopy,
  shouldReplace,
  toCopy,
  type FirstScreenParts,
} from "../src/routes/$tagName/-utils/edge-first-screen-copy";
import { isMissingPage, type Lookup, type SitePage } from "../src/routes/$tagName/-utils/edge-missing-page";
import { IMAGE_SIZES } from "../src/routes/$tagName/-components/commerce/logic/media";
import { isCommerceReservedSegment } from "../src/routes/$tagName/-components/commerce/routes";
import { isHiddenFromSearch, staticSiteOf, staticTarget, type StaticTarget } from "../src/lib/static-site";
import { composePrint, printedPageUrl, readPrint, type PrintedPage } from "../src/lib/site-print";
import type { Category, ProductDetail, ProductList } from "../src/routes/$tagName/-components/commerce/api/types";

// Search Console's URL-inspection and site-verification fetchers do not call
// themselves Googlebot; without them here a verification meta tag we inject
// is never seen and "Test live URL" shows the bare SPA shell.
// AI search and answer engines (OpenAI, Perplexity, Anthropic) run no
// JavaScript either; without them here they read every page as the bare shell.
const CRAWLER_UA_REGEX =
  /WhatsApp|facebookexternalhit|Facebot|Twitterbot|LinkedInBot|Slackbot|Discordbot|TelegramBot|Googlebot|Google-InspectionTool|Google-Site-Verification|Storebot-Google|bingbot|BingPreview|Applebot|DuckDuckBot|YandexBot|Baiduspider|PetalBot|Pinterest|Viber|Skype|GPTBot|OAI-SearchBot|ChatGPT-User|PerplexityBot|Perplexity-User|ClaudeBot|Claude-SearchBot|Claude-User/i;

// Domain-specific backend mappings (same as src/config/baseUrl.ts)
const DOMAIN_BACKEND_MAP: Record<string, string> = {
  "letstalkvet.com": "https://api.letstalkvet.com",
};

const DEFAULT_BACKEND_BASE = "https://backend-stage.vacademy.io";

function getBackendBase(hostname: string): string {
  for (const [domain, backendUrl] of Object.entries(DOMAIN_BACKEND_MAP)) {
    if (hostname === domain || hostname.endsWith(`.${domain}`)) {
      return backendUrl;
    }
  }
  return DEFAULT_BACKEND_BASE;
}

function getMediaPublicUrl(backendBase: string): string {
  return `${backendBase}/media-service/public/get-public-url`;
}

function getDomainRoutingUrl(backendBase: string): string {
  return `${backendBase}/admin-core-service/public/domain-routing/v1/resolve`;
}

interface DomainRoutingResponse {
  instituteId: string;
  instituteName: string;
  instituteLogoFileId: string;
  instituteThemeCode: string;
  tabText?: string | null;
  tabIconFileId?: string | null;
  playStoreAppLink?: string | null;
  appStoreAppLink?: string | null;
  // Set when the host serves a catalogue at "/" (pages at /{route}, no tag prefix).
  rootCatalogueTag?: string | null;
}

async function resolveLogoUrl(fileId: string, backendBase: string): Promise<string> {
  try {
    const url = `${getMediaPublicUrl(backendBase)}?fileId=${encodeURIComponent(fileId)}&expiryDays=7`;
    const res = await fetch(url);
    if (res.ok) {
      const text = await res.text();
      // The API may return a plain URL string or JSON-wrapped string
      const cleaned = text.replace(/^"|"$/g, "").trim();
      if (cleaned.startsWith("http")) return cleaned;
    }
  } catch {
    // fall through
  }
  return "";
}

async function fetchBrandingOnce(
  domain: string,
  subdomain: string,
  backendBase: string,
  signal?: AbortSignal
): Promise<DomainRoutingResponse | null> {
  try {
    const url = `${getDomainRoutingUrl(backendBase)}?domain=${encodeURIComponent(domain)}&subdomain=${encodeURIComponent(subdomain)}`;
    const res = await fetch(url, {
      headers: { accept: "application/json" },
      // Only the shop branch passes a signal (a deadline); every other caller is unchanged.
      ...(signal ? { signal } : {}),
      // Edge-cache the resolve: crawlers arrive in bursts and every manifest
      // request now goes through here too. Branding changes rarely.
      cf: { cacheTtl: 300, cacheEverything: true },
    } as RequestInit);
    if (res.ok) {
      return (await res.json()) as DomainRoutingResponse;
    }
  } catch {
    // fall through
  }
  return null;
}

async function fetchBranding(
  domain: string,
  subdomain: string,
  backendBase: string,
  signal?: AbortSignal
): Promise<DomainRoutingResponse | null> {
  const direct = await fetchBrandingOnce(domain, subdomain, backendBase, signal);
  if (direct) return direct;
  // Apex domains (no subdomain) are stored with the wildcard subdomain "*" —
  // that is what the app itself sends (see getCurrentDomainInfo). Without this
  // retry, every two-part white-label host resolved to nothing and fell back to
  // Vacademy branding.
  if (!subdomain) {
    return await fetchBrandingOnce(domain, "*", backendBase, signal);
  }
  return null;
}

interface PageSeo {
  title?: string;
  description?: string;
  ogImage?: string;
  /** A ready-to-use image URL (already the right type and size): skips the branding-image proxy. */
  ogImageDirect?: string;
}

interface CataloguePage {
  id?: string;
  route?: string;
  title?: string;
  enabled?: boolean;
  seo?: { metaTitle?: string; metaDescription?: string; ogImage?: string };
  /** True when the page carries an enabled `blog` section, so "<page>/<slug>" addresses a post. */
  hasBlog?: boolean;
}

/** A published blog post, as the public catalogue-blog endpoint returns it. */
interface BlogPost {
  slug: string;
  title: string;
  excerpt?: string | null;
  cover_image_url?: string | null;
  author_name?: string | null;
  published_at?: string | null;
  updated_at?: string | null;
  seo_title?: string | null;
  seo_description?: string | null;
}

/**
 * Site-level SEO the page editor stores under globalSettings.seo. Every key is
 * optional; the crawler branch only emits what is present.
 */
interface CatalogueSeo {
  keywords?: string[] | string;
  googleSiteVerification?: string;
  organization?: {
    name?: string;
    legalName?: string;
    description?: string;
    founder?: string;
    foundingDate?: string;
    /** Absolute URL of a clean logo (Google wants ≥112px on a plain background). */
    logo?: string;
    email?: string;
    telephone?: string;
    address?: string;
    sameAs?: string[];
  };
  /** The site's llms.txt (served as plain text at /llms.txt on the host's main site). */
  llmsTxt?: string;
}

interface CatalogueConfig {
  pages: CataloguePage[];
  seo: CatalogueSeo;
  /** Social profile URLs from the site footer — feed Organization.sameAs. */
  socials: string[];
  /** globalSettings.i18n — the site's languages and translations, when it has any. */
  i18n?: CatalogueI18nSettings;
  /** globalSettings.commerce — set only for a site with a shop (and a publishable key). */
  shop?: EdgeShop;
}

/**
 * Resolve the catalogue JSON for one tag. Edge-cached briefly: crawlers arrive
 * in bursts (WhatsApp fetches per recipient) and the JSON changes rarely.
 */
async function fetchCatalogue(
  backendBase: string,
  instituteId: string,
  tagName: string,
  signal?: AbortSignal
): Promise<CatalogueConfig | null> {
  try {
    const url =
      `${backendBase}/admin-core-service/public/course-catalogue/v1/institute/get/by-tag` +
      `?instituteId=${encodeURIComponent(instituteId)}&tagName=${encodeURIComponent(tagName)}`;
    const res = await fetch(url, {
      headers: { accept: "application/json" },
      // Only the shop branch passes a signal (a deadline); every other caller is unchanged.
      ...(signal ? { signal } : {}),
      cf: { cacheTtl: 300, cacheEverything: true },
    } as RequestInit);
    if (!res.ok) return null;
    const data = (await res.json()) as { catalogue_json?: string };
    if (!data?.catalogue_json) return null;
    const cfg = JSON.parse(data.catalogue_json) as {
      pages?: Array<CataloguePage & { components?: Array<{ type?: string; enabled?: boolean }> }>;
      globalSettings?: {
        seo?: CatalogueSeo;
        i18n?: CatalogueI18nSettings;
        layout?: {
          footer?: {
            props?: {
              socials?: Array<{ url?: string }>;
              // The footer template files them under leftSection.
              leftSection?: { socials?: Array<{ url?: string }> };
            };
          };
        };
      };
    };
    const footer = cfg?.globalSettings?.layout?.footer?.props;
    const socials = [...(footer?.socials || []), ...(footer?.leftSection?.socials || [])]
      .map((s) => nonEmpty(s?.url))
      .filter((u) => /^https?:\/\//i.test(u));
    const pages: CataloguePage[] = (cfg?.pages || []).map((p) => ({
      id: p.id,
      route: p.route,
      title: p.title,
      enabled: p.enabled,
      seo: p.seo,
      hasBlog: (p.components || []).some((c) => c?.type === "blog" && c.enabled !== false),
    }));
    const i18n = cfg?.globalSettings?.i18n;
    // null for every site without a shop, so nothing below changes for them.
    const shop = edgeShopOf(cfg?.globalSettings);
    return {
      pages,
      seo: cfg?.globalSettings?.seo || {},
      socials,
      ...(i18n && typeof i18n === "object" ? { i18n } : {}),
      ...(shop ? { shop } : {}),
    };
  } catch {
    return null;
  }
}

/**
 * Published posts of an institute (no bodies), for the sitemap. One page of
 * up to 50; a blog past that size still gets its newest 50 listed.
 */
async function fetchBlogPosts(backendBase: string, instituteId: string): Promise<BlogPost[]> {
  try {
    const url =
      `${backendBase}/admin-core-service/public/catalogue-blog/v1/posts` +
      `?instituteId=${encodeURIComponent(instituteId)}&page=0&size=50`;
    const res = await fetch(url, {
      headers: { accept: "application/json" },
      cf: { cacheTtl: 300, cacheEverything: true },
    } as RequestInit);
    if (!res.ok) return [];
    const data = (await res.json()) as { content?: BlogPost[] };
    return Array.isArray(data?.content) ? data.content : [];
  } catch {
    return [];
  }
}

/** One published post by slug; null when unknown, unpublished or scheduled. */
async function fetchBlogPost(backendBase: string, instituteId: string, slug: string): Promise<BlogPost | null> {
  try {
    const url =
      `${backendBase}/admin-core-service/public/catalogue-blog/v1/post` +
      `?instituteId=${encodeURIComponent(instituteId)}&slug=${encodeURIComponent(slug)}`;
    const res = await fetch(url, {
      headers: { accept: "application/json" },
      cf: { cacheTtl: 300, cacheEverything: true },
    } as RequestInit);
    if (!res.ok) return null;
    const post = (await res.json()) as BlogPost;
    return post && post.slug ? post : null;
  } catch {
    return null;
  }
}

const normRoute = (r?: string) => (r || "").replace(/^\//, "").toLowerCase();

// First path segments the APP owns (src/routes/* — what reserved-app-routes.ts
// registers at runtime). Never a catalogue tag, and on a root-mounted host
// never a catalogue page either: the app's own route wins there, so its SEO
// must not be borrowed from a same-named catalogue page.
const APP_ROUTE_SEGMENTS = new Set([
  "account-deletion", "admission", "ai-settings", "assessment", "assignment", "audience-response",
  "auth-transfer", "booking-manage", "booking-response", "change-password", "chat", "courses",
  "dashboard", "delete-user", "downloads", "enquiry-response", "home-preview", "homework", "institute-selection",
  "kyc-complete", "leaderboard", "learner-invitation-response", "learning-centre", "live-class-guest",
  "login", "logout", "m", "my-files", "my-mentors", "my-reports", "parent", "pay", "payment-result",
  "planning", "privacy-policy", "product-pages", "profile", "referral", "register", "reports",
  "session-terminated", "signup", "site-assistant-embed", "study-library", "sub-org-learners", "sub-org-registration",
  "subscriptions", "terms-and-conditions", "try", "un", "user-profile", "verify",
  "branding-image", "assets", "icons", "images", "svgs", "vendor",
]);

const isHomePage = (p: CataloguePage) =>
  p.id === "home" || ["", "/", "home", "homepage"].includes(normRoute(p.route));

function findPage(pages: CataloguePage[], pageSlug: string | undefined): CataloguePage | undefined {
  return pageSlug
    ? pages.find((p) => normRoute(p.route) === normRoute(pageSlug))
    : pages.find(isHomePage) || pages[0];
}

/**
 * Which catalogue + page does this path address? Two shapes:
 *   /{tag}/{page?}         — the usual mount
 *   /{page?}               — a host whose catalogue is root-mounted
 * The root-mounted shape used to be misread as /{tag}: "/about" was looked up
 * as a catalogue called "about", failed, and every inner page of a root-mounted
 * site was handed the bare institute name as its title.
 */
async function resolveCataloguePage(
  backendBase: string,
  branding: DomainRoutingResponse,
  segs: string[]
): Promise<{ tag: string; rootMounted: boolean; page: CataloguePage; catalogue: CatalogueConfig; post?: BlogPost } | null> {
  const first = (segs[0] || "").toLowerCase();
  if (first && APP_ROUTE_SEGMENTS.has(first)) return null;
  const rootTag = nonEmpty(branding.rootCatalogueTag);
  if (rootTag && segs.length <= 1) {
    const catalogue = await fetchCatalogue(backendBase, branding.instituteId, rootTag);
    const page = catalogue ? findPage(catalogue.pages, segs[0]) : undefined;
    if (catalogue && page) return { tag: rootTag, rootMounted: true, page, catalogue };
  }
  // A blog post: /{blog-page}/{slug} on a root-mounted host. Checked before the
  // tagged reading so "/blog/<slug>" is not first tried as a catalogue named "blog".
  if (rootTag && segs.length === 2) {
    const catalogue = await fetchCatalogue(backendBase, branding.instituteId, rootTag);
    const page = catalogue ? findPage(catalogue.pages, segs[0]) : undefined;
    if (catalogue && page?.hasBlog) {
      const post = await fetchBlogPost(backendBase, branding.instituteId, decodeURIComponent(segs[1]));
      if (post) return { tag: rootTag, rootMounted: true, page, catalogue, post };
    }
  }
  if (segs.length >= 1 && segs.length <= 2) {
    const catalogue = await fetchCatalogue(backendBase, branding.instituteId, segs[0]);
    const page = catalogue ? findPage(catalogue.pages, segs[1]) : undefined;
    if (catalogue && page) return { tag: segs[0], rootMounted: false, page, catalogue };
  }
  // A blog post on a tagged site: /{tag}/{blog-page}/{slug}.
  if (segs.length === 3) {
    const catalogue = await fetchCatalogue(backendBase, branding.instituteId, segs[0]);
    const page = catalogue ? findPage(catalogue.pages, segs[1]) : undefined;
    if (catalogue && page?.hasBlog) {
      const post = await fetchBlogPost(backendBase, branding.instituteId, decodeURIComponent(segs[2]));
      if (post) return { tag: segs[0], rootMounted: false, page, catalogue, post };
    }
  }
  return null;
}

/** Course ids as the site routes them: a uuid, or digits (RootMountedSegment). */
const COURSE_ID_SEGMENT =
  /^(?:\d+|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;

/**
 * `source` resized by Cloudflare Image Transformations to a 1200px JPEG, or "" when the
 * host's zone does not have them on (or does not allow the media origin). Covers are
 * often 1-3 MB PNGs and WhatsApp drops a preview image that large; resized they are
 * ~100-250 KB. Checked with a cached HEAD, so a zone without transformations simply
 * keeps the full-size image.
 */
async function resizedImageUrl(origin: string, source: string): Promise<string> {
  const resized = `${origin}/cdn-cgi/image/width=1200,quality=75,format=jpeg/${source}`;
  try {
    const res = await fetch(resized, {
      method: "HEAD",
      cf: { cacheTtl: 86400, cacheEverything: true },
    } as RequestInit);
    return res.ok && (res.headers.get("content-type") || "").startsWith("image/") ? resized : "";
  } catch {
    return "";
  }
}

/** Plain text of stored HTML, for a description tag. */
const htmlToText = (html: string): string =>
  html
    .replace(/<[^>]*>/g, " ")
    .replace(/&nbsp;/gi, " ")
    .replace(/&amp;/gi, "&")
    .replace(/\s+/g, " ")
    .trim();

/**
 * A course details page: "/{courseId}" on a root-mounted host, "/{tag}/{courseId}"
 * elsewhere. A shared course link then unfurls with the course's own name and
 * cover (the image its page shows first) instead of the institute card.
 */
async function resolveCourseSeo(
  backendBase: string,
  branding: DomainRoutingResponse,
  segs: string[],
  origin: string
): Promise<PageSeo | null> {
  const courseId =
    segs.length === 1 && nonEmpty(branding.rootCatalogueTag)
      ? segs[0]
      : segs.length === 2
        ? segs[1]
        : "";
  if (!courseId || !COURSE_ID_SEGMENT.test(courseId)) return null;
  try {
    const url =
      `${backendBase}/admin-core-service/open/v1/learner-study-library/course-init` +
      `?instituteId=${encodeURIComponent(branding.instituteId)}&courseId=${encodeURIComponent(courseId)}`;
    const res = await fetch(url, {
      headers: { accept: "application/json" },
      cf: { cacheTtl: 300, cacheEverything: true },
    } as RequestInit);
    if (!res.ok) return null;
    const data = (await res.json()) as Array<{
      course?: {
        package_name?: string;
        course_preview_image_media_id?: string;
        thumbnail_file_id?: string;
        course_banner_media_id?: string;
        about_the_course?: string;
        course_html_description?: string;
      };
    }>;
    const course = Array.isArray(data) ? data[0]?.course : undefined;
    const title = nonEmpty(course?.package_name);
    if (!course || !title) return null;
    const coverId =
      nonEmpty(course.course_preview_image_media_id) ||
      nonEmpty(course.thumbnail_file_id) ||
      nonEmpty(course.course_banner_media_id);
    const about = htmlToText(course.about_the_course || course.course_html_description || "");
    const cover = coverId ? await resolveLogoUrl(coverId, backendBase) : "";
    return {
      title,
      description: about ? about.slice(0, 200) : nonEmpty(branding.instituteName),
      ogImage: cover,
      ogImageDirect: cover ? (await resizedImageUrl(origin, cover)) || undefined : undefined,
    };
  } catch {
    return null;
  }
}

/**
 * Per-page SEO. The page editor collects seo.metaTitle / metaDescription /
 * ogImage on every catalogue page — but until now crawlers only ever saw
 * institute-level branding, so every page shared and ranked as the same
 * generic card. Let the page speak for itself; anything missing falls back to
 * branding exactly as before.
 */
function pageSeoOf(page: CataloguePage, post?: BlogPost): PageSeo {
  if (post) {
    return {
      title: nonEmpty(post.seo_title) || post.title,
      description: nonEmpty(post.seo_description) || nonEmpty(post.excerpt) || undefined,
      ogImage: nonEmpty(post.cover_image_url) || page.seo?.ogImage || undefined,
    };
  }
  return {
    title: page.seo?.metaTitle || page.title || undefined,
    description: page.seo?.metaDescription || undefined,
    ogImage: page.seo?.ogImage || undefined,
  };
}

/** Public URL of a catalogue page on this host. */
function pageUrl(origin: string, tag: string, rootMounted: boolean, page: CataloguePage): string {
  const route = isHomePage(page) ? "" : normRoute(page.route);
  const base = rootMounted ? origin : `${origin}/${tag}`;
  return route ? `${base}/${route}` : `${base}${rootMounted ? "/" : ""}`;
}

// Template pages that only make sense with a runtime binding (course details
// is rendered per course) — not sitemap entries in their own right.
const NON_INDEXABLE_ROUTES = new Set(["course-details"]);

/**
 * /sitemap.xml (root-mounted catalogue) and /{tag}/sitemap.xml (any catalogue).
 * One <url> per enabled page. No <lastmod>: the public payload carries no
 * timestamp, and a wrong one is worse than none.
 */
async function serveSitemap(
  context: Parameters<PagesFunction>[0],
  url: URL,
  tagFromPath: string | undefined
): Promise<Response> {
  const hostname = url.hostname;
  const backendBase = getBackendBase(hostname);
  const { domain, subdomain } = parseDomainParts(hostname);
  const branding = await fetchBranding(domain, subdomain, backendBase);
  const xml = (body: string, status = 200) =>
    new Response(body, {
      status,
      headers: {
        "content-type": "application/xml; charset=utf-8",
        "cache-control": "public, max-age=600, must-revalidate",
      },
    });
  const empty = '<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"></urlset>';
  if (!branding) {
    if (isVacademyHost(hostname)) return context.next();
    return xml(empty, 404);
  }
  const rootTag = nonEmpty(branding.rootCatalogueTag);
  const tag = tagFromPath || rootTag;
  if (!tag) return xml(empty, 404);
  const catalogue = await fetchCatalogue(backendBase, branding.instituteId, tag);
  if (!catalogue) return xml(empty, 404);
  const rootMounted = !tagFromPath || tag === rootTag;
  const livePages = catalogue.pages.filter(
    (p) => p.enabled !== false && !NON_INDEXABLE_ROUTES.has(normRoute(p.route))
  );
  const entries: Array<{ loc: string; freq: string; priority: string; lastmod?: string }> = livePages.map((p) => ({
    loc: pageUrl(url.origin, tag, rootMounted, p),
    freq: isHomePage(p) ? "daily" : "weekly",
    priority: isHomePage(p) ? "1.0" : "0.7",
  }));
  // Blog posts live under their page: one <url> per published post, per blog
  // page (a post on the home page is addressed by ?post= and is not listed —
  // the same article has a clean address only on a dedicated page).
  const blogPages = livePages.filter((p) => p.hasBlog && !isHomePage(p));
  if (blogPages.length) {
    const posts = await fetchBlogPosts(backendBase, branding.instituteId);
    for (const p of blogPages) {
      const base = pageUrl(url.origin, tag, rootMounted, p);
      for (const post of posts) {
        const lastmod = nonEmpty(post.updated_at) || nonEmpty(post.published_at);
        entries.push({
          loc: `${base}/${encodeURIComponent(post.slug)}`,
          freq: "monthly",
          priority: "0.6",
          ...(lastmod && !Number.isNaN(Date.parse(lastmod)) ? { lastmod: new Date(lastmod).toISOString() } : {}),
        });
      }
    }
  }
  // A shop's product and collection pages, in every language it offers. Only
  // on the site's own root: the API reports them under the site's address.
  if (catalogue.shop && rootMounted) {
    entries.push(...(await shopSitemapEntries(backendBase, branding.instituteId, catalogue.shop, url.origin)));
  }
  // Pages served as the institute's own files (see src/lib/static-site.ts); the builder may
  // hold a page of the same address, which is then listed once.
  const files = rootMounted ? staticSiteOf(hostname) : null;
  if (files) {
    const same = (loc: string) => loc.replace(/\/+$/, "").toLowerCase();
    const listed = new Set(entries.map((e) => same(e.loc)));
    for (const page of files.pages) {
      const loc = `${url.origin}${page}`;
      if (!listed.has(same(loc))) entries.push({ loc, freq: "weekly", priority: "0.7" });
    }
  }
  const body =
    '<?xml version="1.0" encoding="UTF-8"?>\n' +
    '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' +
    entries
      .map(
        (e) =>
          `  <url><loc>${escapeHtml(e.loc)}</loc>${e.lastmod ? `<lastmod>${e.lastmod}</lastmod>` : ""}<changefreq>${e.freq}</changefreq><priority>${e.priority}</priority></url>`
      )
      .join("\n") +
    "\n</urlset>";
  return xml(body);
}

/**
 * Per-host /robots.txt. The static file could not name a sitemap (it is the
 * same file on every domain), and the app's authenticated routes only ever
 * render a login form to a crawler — keep its budget on the public site.
 */
async function serveRobots(
  context: Parameters<PagesFunction>[0],
  url: URL
): Promise<Response> {
  const hostname = url.hostname;
  if (isVacademyHost(hostname)) return context.next();
  const backendBase = getBackendBase(hostname);
  const { domain, subdomain } = parseDomainParts(hostname);
  const branding = await fetchBranding(domain, subdomain, backendBase);
  // Only the sign-in gates and the logged-in shell. NOT /branding-image: the
  // og:image and the Organization logo are served through it, and Google's
  // image fetcher honours robots — disallowing it would hide the brand mark.
  const lines = [
    "User-agent: *",
    "Allow: /",
    "Disallow: /login",
    "Disallow: /signup",
    "Disallow: /register",
    "Disallow: /dashboard",
    "Disallow: /study-library",
  ];
  if (branding && nonEmpty(branding.rootCatalogueTag)) {
    lines.push("", `Sitemap: ${url.origin}/sitemap.xml`);
  }
  return new Response(lines.join("\n") + "\n", {
    status: 200,
    headers: {
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "public, max-age=600, must-revalidate",
    },
  });
}

/**
 * /llms.txt on a host whose root is an institute site: the text saved under the
 * main site's globalSettings.seo.llmsTxt, as plain text. null whenever there is
 * none (a platform host, no main site, an empty box), and the address then
 * answers 404.
 */
async function serveLlmsTxt(url: URL): Promise<Response | null> {
  const hostname = url.hostname;
  if (isVacademyHost(hostname)) return null;
  const backendBase = getBackendBase(hostname);
  const { domain, subdomain } = parseDomainParts(hostname);
  const branding = await fetchBranding(domain, subdomain, backendBase);
  const rootTag = nonEmpty(branding?.rootCatalogueTag);
  if (!branding || !rootTag) return null;
  const catalogue = await fetchCatalogue(backendBase, branding.instituteId, rootTag);
  const text = catalogue?.seo.llmsTxt;
  if (typeof text !== "string" || !text.trim()) return null;
  return new Response(text.replace(/\r\n?/g, "\n").trim() + "\n", {
    status: 200,
    headers: {
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "public, max-age=600, must-revalidate",
    },
  });
}

/**
 * Organization + WebSite structured data for a catalogue site. This is what
 * lets a search engine tie the brand name, logo and social profiles together
 * (knowledge panel, sitelinks) instead of ranking the page as an anonymous
 * SPA. Built from data the site already carries; globalSettings.seo.organization
 * adds what the JSON cannot infer (founder, contact, legal name).
 */
function buildStructuredData(
  origin: string,
  siteUrl: string,
  pageUrlAbs: string,
  branding: DomainRoutingResponse,
  catalogue: CatalogueConfig,
  logoUrl: string,
  pageTitle: string,
  pageDescription: string,
  hostOrg?: { siteUrl: string; catalogue: CatalogueConfig } | null
): string {
  // A site under a path (/books) on a host whose root is the institute's main
  // site describes the main site's organisation, not one of its own: same @id,
  // same details, so search engines see one organisation per host.
  const orgCatalogue = hostOrg?.catalogue || catalogue;
  const orgUrl = hostOrg?.siteUrl || siteUrl;
  const org = orgCatalogue.seo.organization || {};
  const siteOrg = catalogue.seo.organization || {};
  const name = nonEmpty(org.name) || nonEmpty(branding.instituteName) || nonEmpty(branding.tabText);
  const siteName = nonEmpty(siteOrg.name) || nonEmpty(branding.instituteName) || nonEmpty(branding.tabText);
  const sameAs = Array.from(new Set([...(org.sameAs || []), ...orgCatalogue.socials].map(nonEmpty).filter(Boolean)));
  const orgId = `${orgUrl}#organization`;
  const organization: Record<string, unknown> = {
    "@type": "EducationalOrganization",
    "@id": orgId,
    name,
    url: orgUrl,
    ...(nonEmpty(org.logo) || logoUrl
      ? { logo: { "@type": "ImageObject", url: nonEmpty(org.logo) || logoUrl } }
      : {}),
    ...(nonEmpty(org.legalName) ? { legalName: org.legalName } : {}),
    ...(nonEmpty(org.description) ? { description: org.description } : {}),
    ...(nonEmpty(org.founder) ? { founder: { "@type": "Person", name: org.founder } } : {}),
    ...(nonEmpty(org.foundingDate) ? { foundingDate: org.foundingDate } : {}),
    ...(nonEmpty(org.email) ? { email: org.email } : {}),
    ...(nonEmpty(org.telephone) ? { telephone: org.telephone } : {}),
    ...(nonEmpty(org.address) ? { address: org.address } : {}),
    ...(sameAs.length ? { sameAs } : {}),
  };
  const website = {
    "@type": "WebSite",
    "@id": `${siteUrl}#website`,
    name: siteName,
    url: siteUrl,
    publisher: { "@id": orgId },
  };
  const webpage = {
    "@type": "WebPage",
    "@id": pageUrlAbs,
    url: pageUrlAbs,
    name: pageTitle,
    ...(pageDescription ? { description: pageDescription } : {}),
    isPartOf: { "@id": `${siteUrl}#website` },
    about: { "@id": orgId },
  };
  const graph = { "@context": "https://schema.org", "@graph": [organization, website, webpage] };
  // "</" inside a JSON string would end the script element early.
  return JSON.stringify(graph).replace(/<\//g, "<\\/");
}

/** schema.org BlogPosting for one article, alongside the site graph. */
function buildBlogPostingData(
  pageUrlAbs: string,
  siteUrl: string,
  post: BlogPost,
  imageUrl: string,
  description: string
): string {
  const posting: Record<string, unknown> = {
    "@context": "https://schema.org",
    "@type": "BlogPosting",
    "@id": pageUrlAbs,
    mainEntityOfPage: pageUrlAbs,
    headline: nonEmpty(post.seo_title) || post.title,
    ...(description ? { description } : {}),
    ...(imageUrl ? { image: imageUrl } : {}),
    ...(nonEmpty(post.published_at) ? { datePublished: post.published_at } : {}),
    ...(nonEmpty(post.updated_at) ? { dateModified: post.updated_at } : {}),
    ...(nonEmpty(post.author_name) ? { author: { "@type": "Person", name: post.author_name } } : {}),
    publisher: { "@id": `${siteUrl}#organization` },
    isPartOf: { "@id": `${siteUrl}#website` },
  };
  return JSON.stringify(posting).replace(/<\//g, "<\\/");
}

function parseDomainParts(hostname: string): {
  domain: string;
  subdomain: string;
} {
  // e.g. learner.example.com → domain=example.com, subdomain=learner
  const parts = hostname.split(".");
  if (parts.length >= 3) {
    return {
      subdomain: parts[0],
      domain: parts.slice(1).join("."),
    };
  }
  // Two-part domain like example.com — no subdomain
  return { domain: hostname, subdomain: "" };
}

function escapeHtml(str: string): string {
  return str
    .replace(/&/g, "&amp;")
    .replace(/"/g, "&quot;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;");
}

function isVacademyHost(hostname: string): boolean {
  return (
    /(^|\.)vacademy\.io$/.test(hostname) ||
    hostname === "localhost" ||
    hostname === "127.0.0.1"
  );
}

/** Play Store links carry the package id in ?id=; related_applications wants it. */
function playPackageId(link: string): string {
  try {
    return new URL(link).searchParams.get("id") || "";
  } catch {
    return "";
  }
}

const nonEmpty = (v: string | null | undefined): string =>
  typeof v === "string" && v.trim() ? v.trim() : "";

/**
 * instituteThemeCode is not always a colour — plenty of institutes store a
 * theme *name* ("amber", "blue") that the app maps through theme.json. A
 * manifest theme_color must be a CSS colour, so only pass hex through and let
 * the browser pick its own default otherwise.
 */
const hexColor = (v: string | null | undefined): string => {
  const value = nonEmpty(v);
  return /^#(?:[0-9a-f]{3,4}|[0-9a-f]{6}|[0-9a-f]{8})$/i.test(value) ? value : "";
};

/**
 * Per-institute PWA manifest.
 *
 * The static public/manifest.webmanifest is hardcoded to name "Vacademy" with
 * Vacademy icons, and it was served verbatim on every white-labelled domain —
 * so Chrome's install prompt read "Install Vacademy" with the Vacademy mark on
 * e.g. students.zoeedtech.com. Resolve the institute from the hostname and
 * answer with its own name, icon and theme colour instead.
 *
 * When the institute ships a real native app we go further: `related_applications`
 * + `prefer_related_applications` tells Chrome to stop offering the PWA at all,
 * so the only thing a learner is nudged towards is that institute's own store
 * listing (the in-app <GetAppBanner /> does the actual suggesting).
 */
async function serveManifest(
  context: Parameters<PagesFunction>[0],
  url: URL
): Promise<Response> {
  const hostname = url.hostname;
  const backendBase = getBackendBase(hostname);
  const { domain, subdomain } = parseDomainParts(hostname);
  const branding = await fetchBranding(domain, subdomain, backendBase);

  const json = (body: unknown) =>
    new Response(JSON.stringify(body, null, 2), {
      status: 200,
      headers: {
        "content-type": "application/manifest+json; charset=utf-8",
        "cache-control": "public, max-age=300, must-revalidate",
      },
    });

  if (!branding) {
    // Vacademy's own hosts legitimately want the Vacademy manifest.
    if (isVacademyHost(hostname)) return context.next();
    // On an unresolved white-label host, an install prompt is better suppressed
    // than mis-branded: no icons => Chrome treats the app as not installable,
    // so nobody is offered "Install Vacademy" under someone else's domain.
    return json({
      name: hostname,
      short_name: hostname,
      start_url: "/",
      scope: "/",
      display: "standalone",
      background_color: "#ffffff",
    });
  }

  const name = nonEmpty(branding.tabText) || nonEmpty(branding.instituteName) || hostname;

  // Prefer the dedicated tab icon: it is the square-ish mark, whereas the main
  // institute logo is often a wide lockup that would be squashed into the
  // launcher's square icon slot.
  const iconFileId =
    nonEmpty(branding.tabIconFileId) || nonEmpty(branding.instituteLogoFileId);
  const iconSource = iconFileId ? await resolveLogoUrl(iconFileId, backendBase) : "";
  // Same-origin proxy: guarantees an image/* content-type (S3 objects are stored
  // with the wrong one) and keeps the icon on our own cache-control.
  const iconUrl = iconSource
    ? `${url.origin}/branding-image?u=${encodeURIComponent(iconSource)}`
    : "";

  // Declared sizes are what Chrome's installability check reads; it only requires
  // the fetched bitmap to decode. "any" purpose (not "maskable") on purpose — an
  // arbitrary institute logo has no safe zone and would be cropped into a circle.
  const icons = iconUrl
    ? ["96x96", "128x128", "192x192", "256x256", "512x512"].map((sizes) => ({
        src: iconUrl,
        sizes,
        purpose: "any",
      }))
    : [];

  const play = nonEmpty(branding.playStoreAppLink);
  const itunes = nonEmpty(branding.appStoreAppLink);
  const relatedApplications = [
    ...(play
      ? [{ platform: "play", url: play, ...(playPackageId(play) ? { id: playPackageId(play) } : {}) }]
      : []),
    ...(itunes ? [{ platform: "itunes", url: itunes }] : []),
  ];

  return json({
    name,
    short_name: name,
    description: nonEmpty(branding.instituteName) || name,
    start_url: "/",
    scope: "/",
    display: "standalone",
    background_color: "#ffffff",
    ...(hexColor(branding.instituteThemeCode)
      ? { theme_color: hexColor(branding.instituteThemeCode) }
      : {}),
    orientation: "portrait-primary",
    categories: ["education", "productivity"],
    lang: "en-US",
    icons,
    ...(relatedApplications.length
      ? {
          related_applications: relatedApplications,
          // The institute has its own app — don't compete with it.
          prefer_related_applications: true,
        }
      : {}),
  });
}

/**
 * Per-institute /favicon.ico.
 *
 * The crawler branch below rewrites the icon <link> tags in the HTML, but that
 * only helps consumers that (a) send a crawler UA we recognise and (b) read the
 * markup at all. Google's favicon fetcher does neither reliably, and a browser
 * with no icon link requests /favicon.ico by convention. That path used to be
 * excluded from Functions in public/_routes.json, so every white-labelled
 * domain served the static Vacademy "V" — which is what Google indexed and
 * showed next to e.g. readonrent.in.
 *
 * Resolve the institute from the hostname and redirect to its own mark instead.
 * A redirect (rather than proxying the bytes) reuses /branding-image, which
 * already fixes the wrong content-type S3 hands back for branding uploads.
 */
async function serveFavicon(
  context: Parameters<PagesFunction>[0],
  url: URL
): Promise<Response> {
  const hostname = url.hostname;
  const backendBase = getBackendBase(hostname);
  const { domain, subdomain } = parseDomainParts(hostname);
  const branding = await fetchBranding(domain, subdomain, backendBase);

  // Prefer the dedicated tab icon for the same reason the manifest does: the
  // main logo is often a wide lockup, and a favicon slot is square.
  const iconFileId = branding
    ? nonEmpty(branding.tabIconFileId) || nonEmpty(branding.instituteLogoFileId)
    : "";
  const iconSource = iconFileId ? await resolveLogoUrl(iconFileId, backendBase) : "";

  if (iconSource) {
    return new Response(null, {
      status: 302,
      headers: {
        location: `${url.origin}/branding-image?u=${encodeURIComponent(iconSource)}`,
        // Short enough that a branding change propagates the same day. The old
        // immutable year-long rule on *.ico pinned the wrong mark for far longer
        // than any fix could undo.
        "cache-control": "public, max-age=3600, must-revalidate",
      },
    });
  }

  // Vacademy's own hosts legitimately want the Vacademy mark.
  if (isVacademyHost(hostname)) return context.next();

  // Unresolved white-label host: no icon beats someone else's icon. Same
  // reasoning as the cold-cache branch of the inline script in index.html.
  return new Response(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 16 16"></svg>',
    {
      status: 200,
      headers: {
        "content-type": "image/svg+xml",
        "cache-control": "public, max-age=300, must-revalidate",
      },
    }
  );
}

// The public lead form, usually loaded inside an iframe on an institute's own
// site. It has a standalone build (dist/audience-form.html, see
// src/audience-form-entry.tsx) that boots without the rest of the learner app.
const AUDIENCE_FORM_PATH = /^\/audience-response\/?$/;
const AUDIENCE_FORM_MARKER = '<meta name="vacademy-entry" content="audience-form"';

interface AudienceFormAssets {
  fetch: (request: Request | string) => Promise<Response>;
}

// Serves the standalone form page for /audience-response, keeping the URL.
//
// The full app's response for this request is fetched first and is the
// fallback for anything unexpected — no ASSETS binding, the page missing from
// this deploy (Pages would answer with the SPA's index.html), a fetch error —
// so the visitor then gets exactly what they got before. When the form page is
// used, it is sent with that response's headers, so public/_headers applies to
// it unchanged.
async function serveAudienceFormShell(
  context: Parameters<PagesFunction>[0],
  url: URL
): Promise<Response> {
  // Unconditional, so the fallback is a full 200 with every header (not a 304
  // validated against the app's index.html).
  const unconditional = new Request(context.request);
  unconditional.headers.delete("if-none-match");
  unconditional.headers.delete("if-modified-since");
  const appResponse = await context.next(unconditional);

  try {
    if (appResponse.status !== 200) return appResponse;
    const assets = (context.env as { ASSETS?: AudienceFormAssets }).ASSETS;
    if (!assets) return appResponse;
    // Pages drops ".html" from asset URLs (and redirects if you ask for it).
    const res = await assets.fetch(new URL("/audience-form", url.origin).toString());
    if (!res.ok) return appResponse;
    const html = await res.text();
    if (!html.includes(AUDIENCE_FORM_MARKER)) return appResponse;

    const headers = new Headers(appResponse.headers);
    // These described index.html's bytes, not this page's.
    for (const name of ["etag", "last-modified", "content-length", "content-encoding", "content-range"]) {
      headers.delete(name);
    }
    headers.set("content-type", "text/html; charset=utf-8");
    void appResponse.body?.cancel();
    return new Response(html, { status: 200, headers });
  } catch {
    return appResponse;
  }
}

/* ── Shop (commerce) ─────────────────────────────────────────────────── */

const COMMERCE_TIMEOUT_MS = 2500;
/**
 * Learner routes that APP_ROUTE_SEGMENTS does not list. Kept apart from that set, which the
 * crawler branch also reads, so nothing changes there: the shop branch alone skips them.
 */
const COMMERCE_SKIP_SEGMENTS = new Set(["go", "companion", "engagement", "notebook"]);
/**
 * The most a visitor's page load waits for the two lookups that only establish whether the
 * site has a shop (domain routing and the catalogue JSON). Past it the shell is served as if
 * the shop did not exist: a slow backend must never hold up a page.
 */
const COMMERCE_LOOKUP_TIMEOUT_MS = 1500;

/**
 * Hosts the edge treats as shops (product and collection heads, old-site redirects): the Pages
 * variable COMMERCE_SHOP_HOSTS, a comma- or space-separated list ("shop.example.org"). Empty by
 * default, so no host pays a backend lookup for a path that is simply not a shop page. Every
 * entry is an exact host name (no wildcard); a platform host such as "review.vacademy.io" counts
 * only when it is named here.
 */
function commerceShopHosts(env: unknown): Set<string> {
  const raw = (env as { COMMERCE_SHOP_HOSTS?: unknown } | null | undefined)?.COMMERCE_SHOP_HOSTS;
  if (typeof raw !== "string" || !raw.trim()) return new Set();
  const hosts = raw
    .split(/[\s,]+/)
    .map((h) => h.trim().toLowerCase().replace(/^www\./, ""))
    .filter(Boolean);
  warnMalformedShopHosts(raw, hosts);
  return new Set(hosts);
}

/** The variable value already warned about, so each value is logged once per worker instance. */
let shopHostsWarnedFor: string | null = null;

/**
 * An entry that cannot be a host name (a scheme, a port, a path, a wildcard, a trailing dot, a
 * semicolon) matches no request, so that host stays off. Safe, but silent; this says so once.
 */
function warnMalformedShopHosts(raw: string, hosts: string[]): void {
  if (shopHostsWarnedFor === raw) return;
  shopHostsWarnedFor = raw;
  const malformed = hosts.filter((h) => !/^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$/.test(h));
  if (malformed.length) {
    console.warn(
      `COMMERCE_SHOP_HOSTS: ${malformed.length} entr${malformed.length === 1 ? "y is" : "ies are"} not a plain host name ` +
        `and match${malformed.length === 1 ? "es" : ""} nothing: ${malformed.map((h) => JSON.stringify(h)).join(", ")}. ` +
        'Write each host as "shop.example.org", separated by commas or spaces.'
    );
  }
}

/**
 * One GET on the public shop API with the site's publishable key. Server-side
 * (no Origin header), so the key's origin lock does not apply. Edge-cached by
 * URL; the URL carries the institute id because the cache key does not include
 * the key header and every institute shares one backend host.
 */
async function shopApiGet<T>(
  backendBase: string,
  instituteId: string,
  shop: EdgeShop,
  path: string,
  params: Record<string, string>,
  cacheTtl: number
): Promise<{ status: number; body: T | null }> {
  const search = new URLSearchParams({ ...params, _site: instituteId });
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), COMMERCE_TIMEOUT_MS);
  try {
    const res = await fetch(`${backendBase}/admin-core-service/open${path}?${search.toString()}`, {
      headers: { accept: "application/json", "X-API-Key": shop.publishableKey },
      signal: controller.signal,
      cf: {
        cacheEverything: true,
        cacheTtlByStatus: { "200-299": cacheTtl, "404": Math.min(cacheTtl, 30), "500-599": 0 },
      },
    } as RequestInit);
    let body: T | null = null;
    try {
      body = (await res.json()) as T;
    } catch {
      // not JSON
    }
    return { status: res.status, body: res.ok ? body : null };
  } catch {
    return { status: 0, body: null };
  } finally {
    clearTimeout(timer);
  }
}

/** Product and collection URLs for the sitemap, one per language the shop offers. */
async function shopSitemapEntries(
  backendBase: string,
  instituteId: string,
  shop: EdgeShop,
  origin: string
): Promise<Array<{ loc: string; freq: string; priority: string; lastmod?: string }>> {
  const { body } = await shopApiGet<{ data?: Array<{ url?: string; lastmod?: string }> }>(
    backendBase, instituteId, shop, "/catalog/v1/sitemap", {}, 600
  );
  const out: Array<{ loc: string; freq: string; priority: string; lastmod?: string }> = [];
  for (const row of Array.isArray(body?.data) ? body!.data! : []) {
    const loc = nonEmpty(row?.url);
    // Only this site's own shop pages; course rows are already listed as pages.
    if (!loc.startsWith(`${origin}/`) || !/\/(?:p|c)\/[^/?#]+$/.test(loc)) continue;
    const lastmod = nonEmpty(row?.lastmod);
    const stamp = lastmod && !Number.isNaN(Date.parse(lastmod)) ? { lastmod: new Date(lastmod).toISOString() } : {};
    for (const locale of shop.locales) {
      out.push({
        loc: locale === shop.baseLocale ? loc : `${loc}?lang=${encodeURIComponent(locale)}`,
        freq: "daily",
        priority: /\/c\//.test(loc) ? "0.8" : "0.7",
        ...stamp,
      });
    }
  }
  return out;
}

/**
 * The SPA shell with a shop page's head written in. Any failure returns the shell untouched.
 * `noindex` (a listed platform host: a staging copy of a shop) adds `x-robots-tag: noindex`, so
 * search engines keep the shop's own domain as the only copy.
 */
async function withCommerceHead(
  context: Parameters<PagesFunction>[0],
  head: EdgeHead,
  status: number,
  noindex = false
): Promise<Response> {
  const response = await context.next();
  const contentType = response.headers.get("content-type") || "";
  if (!contentType.includes("text/html")) return response;
  let html: string;
  try {
    html = injectHead(await response.clone().text(), head, { noindex: status === 404 });
  } catch {
    return response;
  }
  const headers = new Headers(response.headers);
  // These described index.html's bytes, not this page's. With index.html's ETag a revisit would
  // be answered 304 and the browser would show its old copy: an old price, a product since gone.
  for (const name of ["etag", "last-modified", "content-length", "content-encoding", "content-range"]) {
    headers.delete(name);
  }
  if (noindex) headers.set("x-robots-tag", "noindex");
  return new Response(html, { status, headers });
}

/**
 * The shop's part of a request, before anything else looks at it:
 *
 *  - "/p/<slug>" and "/c/<slug>" (or "/<tag>/p/<slug>"): the SPA shell with title,
 *    description, canonical, hreflang, Open Graph and JSON-LD for EVERY visitor,
 *    not only crawlers, from the product response the page itself reads
 *    (edge-cached for 60 s). A product or collection the API does not know
 *    answers 404 with the same shell.
 *  - any other path on a shop's own domain that is not one of its pages: the
 *    old site's redirects (site_redirect), 301 to the new address or 410 Gone.
 *
 * Only on a host listed in COMMERCE_SHOP_HOSTS. Returns null whenever this is
 * not a shop's business — a host not listed, no shop on the site, an app route,
 * an asset, a lookup that failed — and the request goes on
 * exactly as it did before the shop existed.
 */
async function commerceResponse(
  context: Parameters<PagesFunction>[0],
  url: URL
): Promise<Response | null> {
  // One deadline for the lookups that only tell whether this site has a shop.
  const lookup = new AbortController();
  const lookupTimer = setTimeout(() => lookup.abort(), COMMERCE_LOOKUP_TIMEOUT_MS);
  try {
    const segs = url.pathname.split("/").filter(Boolean);
    if (segs.length === 0 || segs.length > 6) return null;
    const first = segs[0].toLowerCase();
    if (APP_ROUTE_SEGMENTS.has(first) || COMMERCE_SKIP_SEGMENTS.has(first)) return null;
    // An asset (a file extension on the last segment), a dot folder (/.well-known/…) and the
    // iOS association file are never pages.
    if (/\.[a-z0-9]{2,12}$/i.test(segs[segs.length - 1])) return null;
    if (first.startsWith(".") || first === "apple-app-site-association") return null;

    const hostname = url.hostname;
    // Only a host the deployment names (COMMERCE_SHOP_HOSTS) is ever looked up, for product
    // and collection heads and for old-site redirects. Every other host returns here, before
    // any call, exactly as it did before the shop existed. The test is the name alone, so a
    // host under the platform's own domain (a staging copy of a shop) that is listed by name
    // is a shop host too, and every platform host that is not listed is left alone.
    if (!commerceShopHosts(context.env).has(hostname.toLowerCase().replace(/^www\./, ""))) {
      return null;
    }
    const productLike = looksLikeCommercePath(segs);
    // A platform host is listed only as a staging copy of a shop: its pages are not for search.
    const stagingCopy = isVacademyHost(hostname.toLowerCase());

    const backendBase = getBackendBase(hostname);
    const { domain, subdomain } = parseDomainParts(hostname);
    const branding = await fetchBranding(domain, subdomain, backendBase, lookup.signal);
    if (!branding) return null;
    const rootTag = nonEmpty(branding.rootCatalogueTag);

    if (productLike) {
      const target = edgeTargetOf(segs, rootTag);
      if (!target) return null;
      const catalogue = await fetchCatalogue(backendBase, branding.instituteId, target.tag, lookup.signal);
      clearTimeout(lookupTimer);
      const shop = catalogue?.shop;
      if (!shop) return null;
      const locale = edgeLocale(shop, url.searchParams.get(LOCALE_PARAM));
      const page = {
        origin: url.origin,
        pathname: url.pathname.replace(/\/+$/, ""),
        basePath: target.rootMounted ? "" : `/${target.tag}`,
        shop,
        locale,
        siteName: nonEmpty(branding.instituteName) || nonEmpty(branding.tabText),
      };
      const notFound = (): Promise<Response> =>
        withCommerceHead(
          context,
          { title: page.siteName, description: page.siteName, lang: locale, tags: [], resources: [] },
          404,
          stagingCopy
        );
      if (target.route.kind === "product") {
        const { status, body: product } = await shopApiGet<ProductDetail>(
          backendBase, branding.instituteId, shop,
          `/catalog/v1/products/${encodeURIComponent(target.route.slug)}`, { locale }, 60
        );
        if (status === 404) return notFound();
        if (!product || !product.slug) return null;
        const lead = leadImageUrl(product.media, shop.leadTag);
        const ogImage = lead ? (await resizedImageUrl(url.origin, lead)) || lead : "";
        const head = productHead({ ...page, ogImage }, product);
        // The page's largest image starts with the document, and the product the edge
        // already holds is handed to the page so it does not ask for it again.
        const preload = preloadImageTag(
          firstGalleryImage(product, shop.leadTag, url.searchParams.get("v")),
          IMAGE_SIZES.gallery
        );
        head.resources.push(
          ...(preload ? [preload] : []),
          seedTag({ kind: "product", slug: product.slug, locale, data: product })
        );
        return withCommerceHead(context, head, 200, stagingCopy);
      }
      if (target.route.kind === "collection") {
        const slug = target.route.slug;
        const [tree, list] = await Promise.all([
          shopApiGet<{ data?: Category[] }>(backendBase, branding.instituteId, shop, "/catalog/v1/categories", { locale }, 60),
          shopApiGet<ProductList>(
            backendBase, branding.instituteId, shop, "/catalog/v1/products",
            { locale, collection: slug, in_stock: "true", page_size: "24" }, 60
          ),
        ]);
        if (list.status === 404) return notFound();
        const found = findCategory(tree.body?.data, slug);
        if (!found) return null;
        const image = nonEmpty(found.node.image_url);
        const ogImage = image ? (await resizedImageUrl(url.origin, image)) || image : "";
        const head = collectionHead({ ...page, ogImage }, found, list.body?.data || []);
        // The first card's picture, when the address carries no filter or sort of its own
        // (a filtered view may open on another product).
        const plain = Array.from(url.searchParams.keys()).every((key) => key === LOCALE_PARAM || key.startsWith("utm_"));
        const preload = plain ? preloadImageTag(list.body?.data?.[0]?.image, IMAGE_SIZES.card) : null;
        if (preload) head.resources.push(preload);
        return withCommerceHead(context, head, 200, stagingCopy);
      }
      return null;
    }

    // Old-site redirects: only for a shop that has them, on its root-mounted site.
    if (!rootTag) return null;
    const catalogue = await fetchCatalogue(backendBase, branding.instituteId, rootTag, lookup.signal);
    clearTimeout(lookupTimer);
    const shop = catalogue?.shop;
    if (!catalogue || !shop || !shop.redirects) return null;
    // One of the site's own pages (or a path under one, such as a blog post),
    // a course, a shop route or the root tag itself is never looked up.
    if (
      findPage(catalogue.pages, segs[0]) ||
      COURSE_ID_SEGMENT.test(segs[0]) ||
      isCommerceReservedSegment(segs[0]) ||
      normRoute(segs[0]) === normRoute(rootTag)
    ) {
      return null;
    }
    const path = redirectLookupPath(url.pathname, url.search);
    const { body } = await shopApiGet<unknown>(
      backendBase, branding.instituteId, shop, "/commerce/v1/redirects/resolve", { path }, 300
    );
    const decision = redirectDecision(body, url.pathname);
    if (!decision) return null;
    if (decision.status === 301) {
      return new Response(null, {
        status: 301,
        headers: { location: `${url.origin}${decision.location}`, "cache-control": "public, max-age=3600" },
      });
    }
    const hindi = shop.baseLocale.startsWith("hi");
    return new Response(
      `<!doctype html><html lang="${escapeHtml(shop.baseLocale)}"><head><meta charset="utf-8" />` +
        '<meta name="viewport" content="width=device-width, initial-scale=1" /><meta name="robots" content="noindex" />' +
        `<title>${hindi ? "यह पेज अब उपलब्ध नहीं है" : "This page is no longer available"}</title></head><body><p>${
          hindi ? "यह पेज अब उपलब्ध नहीं है।" : "This page is no longer available."
        } <a href="/">${escapeHtml(nonEmpty(branding.instituteName) || (hindi ? "होम" : "Home"))}</a></p></body></html>`,
      {
        status: 410,
        headers: {
          "content-type": "text/html; charset=utf-8",
          "cache-control": "public, max-age=3600",
          "x-robots-tag": "noindex",
        },
      }
    );
  } catch {
    return null;
  } finally {
    clearTimeout(lookupTimer);
  }
}

// ── First screen for visitors ───────────────────────────────────────────────
// Puts the site's header bar and first HTML block into "/" so a phone shows them
// before the app has loaded. Off unless the host is listed in PRERENDER_HOSTS;
// an unlisted host makes no extra call and gets the same response as before.

/** Ad and analytics parameters do not change what the home page shows. Anything else might. */
const HARMLESS_PARAM_RE = /^(utm_[a-z_]+|fbclid|gclid|gbraid|wbraid|msclkid)$/i;
/** Phones say "Mobi" (tablets and desktops do not). */
const PHONE_UA_RE = /Mobi/i;
/** Past this the visitor gets the plain page: a slow backend must not delay it. */
const FIRST_SCREEN_DEADLINE_MS = 800;
/** The part of that a slow read of the ready copy may use. */
const FIRST_SCREEN_COPY_DEADLINE_MS = 500;
/** Work that goes on after the visitor has the page stops here. */
const FIRST_SCREEN_BUILD_TIMEOUT_MS = 10_000;
/** How often one worker instance compares the ready copy with the published page. */
const FIRST_SCREEN_REFRESH_MS = 60_000;
/** Google Fonts answers by user agent; one fixed modern one gives woff2 and one cache entry. */
const FONT_UA =
  "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";

function prerenderHosts(env: unknown): Set<string> {
  const raw = (env as { PRERENDER_HOSTS?: unknown } | null | undefined)?.PRERENDER_HOSTS;
  if (typeof raw !== "string") return new Set();
  return new Set(
    raw
      .split(/[\s,]+/)
      .map((h) => h.trim().toLowerCase().replace(/^www\./, ""))
      .filter(Boolean)
  );
}

const isFirstScreenRequest = (request: Request, url: URL, env: unknown): boolean =>
  request.method === "GET" &&
  url.pathname === "/" &&
  [...url.searchParams.keys()].every((key) => HARMLESS_PARAM_RE.test(key)) &&
  (request.headers.get("accept") || "").includes("text/html") &&
  // Phones only. On a wide screen the block's pictures sit beside the headline, and the
  // copy leaves them blank: it looks broken there and measured no faster.
  PHONE_UA_RE.test(request.headers.get("user-agent") || "") &&
  prerenderHosts(env).has(url.hostname.toLowerCase().replace(/^www\./, ""));

/**
 * What the first screen is made of. null when this home page cannot have one; throws when that
 * is not known (the backend or the font service did not answer), so a ready copy is kept.
 * `fresh` skips the edge's copy of the page, which another location may already have replaced.
 */
async function buildFirstScreen(url: URL, signal: AbortSignal, fresh = false): Promise<FirstScreenParts | null> {
  const backendBase = getBackendBase(url.hostname);
  const { domain, subdomain } = parseDomainParts(url.hostname);
  const branding = await fetchBranding(domain, subdomain, backendBase, signal);
  if (!branding) throw new Error("no answer from domain routing");
  const tag = nonEmpty(branding.rootCatalogueTag);
  if (!tag) return null; // "/" is not this site's catalogue home

  const res = await fetch(
    `${backendBase}/admin-core-service/public/course-catalogue/v1/institute/get/by-tag` +
      `?instituteId=${encodeURIComponent(branding.instituteId)}&tagName=${encodeURIComponent(tag)}`,
    {
      headers: { accept: "application/json" },
      signal,
      // Short cache: after a publish this copy may lag the app's by this long.
      ...(fresh ? {} : { cf: { cacheTtl: 60, cacheEverything: true } }),
    } as RequestInit
  );
  if (!res.ok) throw new Error(`catalogue answered ${res.status}`);
  const data = (await res.json()) as { catalogue_json?: string };
  if (!data?.catalogue_json) return null;
  const source = firstScreenSource(JSON.parse(data.catalogue_json));
  if (!source) return null;

  const families = [
    source.bodyFont,
    source.css.includes("--catalogue-heading-font") ? source.headingFont : null,
  ].filter((f): f is string => !!f);
  const googleFont = (url: string) =>
    fetch(url, {
      headers: { "user-agent": FONT_UA },
      signal,
      cf: { cacheTtl: 86400, cacheEverything: true },
    } as RequestInit);
  const facesFor = async (letters: string) => {
    const sheets = await Promise.all(
      families.map((family) => googleFont(googleFontsCssUrl(family, letters)).then((r) => (r.ok ? r.text() : "")))
    );
    return pickFontFaces(sheets.join(""), source.text);
  };
  // First choice: just the letters this screen uses, small enough to travel in the page.
  const letters = lettersOf(source.text);
  const embedded =
    families.length && letters
      ? await facesFor(letters)
          .then(({ css }) =>
            embedFonts(css, (url) => googleFont(url).then(async (r) => (r.ok ? new Uint8Array(await r.arrayBuffer()) : null)))
          )
          .catch(() => null)
      : null;
  const fonts = embedded ?? (await facesFor(""));
  // Painted in a fallback face, the app's later copy would be the "largest" paint: worse than nothing.
  if (families.length && !fonts.embedded && !fonts.preload.length) throw new Error("no font to paint with");
  return { source, fonts };
}

/** The part of Workers KV used here. Bound as FIRST_SCREEN_KV; without it every visit builds its own. */
interface CopyStore {
  get(key: string, options: { type: "json"; cacheTtl?: number }): Promise<unknown>;
  put(key: string, value: string, options: { expirationTtl: number }): Promise<void>;
  delete(key: string): Promise<void>;
}

const copyStore = (env: unknown): CopyStore | null => {
  const kv = (env as { FIRST_SCREEN_KV?: Partial<CopyStore> } | null | undefined)?.FIRST_SCREEN_KV;
  return typeof kv?.get === "function" && typeof kv.put === "function" ? (kv as CopyStore) : null;
};

/** The promise's value, or null once the time is up. The work itself goes on. */
const within = <T>(work: Promise<T>, ms: number): Promise<T | null> => {
  let timer: ReturnType<typeof setTimeout>;
  const late = new Promise<null>((resolve) => {
    timer = setTimeout(() => resolve(null), Math.max(0, ms));
  });
  return Promise.race([work, late]).finally(() => clearTimeout(timer));
};

/** When this worker instance last compared a host's copy. Cleared with the instance, which is fine. */
const copyCheckedAt = new Map<string, number>();

/** The first screen's parts if they can be had in time: the ready copy, else built now. */
async function firstScreenParts(
  context: Parameters<PagesFunction>[0],
  url: URL
): Promise<FirstScreenParts | null> {
  const startedAt = Date.now();
  const store = copyStore(context.env);
  const key = copyKey(url.hostname);
  const afterwards = (work: Promise<unknown>) => {
    const quiet = work.catch(() => undefined);
    (context as { waitUntil?: (work: Promise<unknown>) => void }).waitUntil?.(quiet);
  };
  const build = (fresh: boolean) => buildFirstScreen(url, AbortSignal.timeout(FIRST_SCREEN_BUILD_TIMEOUT_MS), fresh);

  const kept = store
    ? await within(store.get(key, { type: "json", cacheTtl: 60 }).then(readCopy).catch(() => null), FIRST_SCREEN_COPY_DEADLINE_MS)
    : null;
  const save = async (parts: FirstScreenParts | null) => {
    if (!store) return;
    if (!parts) {
      if (kept) await store.delete(key);
    } else if (shouldReplace(kept, parts, Date.now())) {
      await store.put(key, JSON.stringify(toCopy(parts, Date.now())), { expirationTtl: COPY_LIFETIME_SECONDS });
    }
  };

  if (kept) {
    if (startedAt - (copyCheckedAt.get(key) ?? 0) >= FIRST_SCREEN_REFRESH_MS) {
      copyCheckedAt.set(key, startedAt);
      afterwards(build(true).then(save));
    }
    return kept;
  }
  // Nothing ready. A visitor who cannot wait still leaves a copy for the next one.
  const building = build(false);
  afterwards(building.then(save));
  return within(building.catch(() => null), FIRST_SCREEN_DEADLINE_MS - (Date.now() - startedAt));
}

async function serveWithFirstScreen(context: Parameters<PagesFunction>[0], url: URL): Promise<Response> {
  // The page must arrive whole: a 304 would leave the browser on the copy it already has.
  const headersIn = new Headers(context.request.headers);
  headersIn.delete("if-none-match");
  headersIn.delete("if-modified-since");
  const [response, parts] = await Promise.all([
    context.next(new Request(context.request.url, { headers: headersIn })),
    firstScreenParts(context, url).catch(() => null),
  ]);
  if (!parts || response.status !== 200 || !(response.headers.get("content-type") || "").includes("text/html")) {
    return response;
  }
  const html = injectFirstScreen(await response.text(), renderFirstScreen(parts.source, parts.fonts));
  const headers = new Headers(response.headers);
  // The body changed; and without validators the browser never revalidates into a stale copy.
  for (const name of ["content-length", "content-encoding", "etag", "last-modified"]) headers.delete(name);
  return new Response(html, { status: response.status, statusText: response.statusText, headers });
}

// ── A real "not found" for addresses that lead nowhere ──────────────────────

/** Past this a visitor gets the page as before: a slow backend must not delay it. */
const MISSING_PAGE_DEADLINE_MS = 800;
/** Search engines and link previews can wait longer for the right answer. */
const MISSING_PAGE_CRAWLER_DEADLINE_MS = 3000;
/** App routes APP_ROUTE_SEGMENTS does not list (the crawler branch reads that set too). */
const MORE_APP_SEGMENTS = new Set([
  "apply", "class-feedback", "companion", "didac", "embed", "engagement", "fees", "go", "notebook",
  "review-queue", "studio", "survey-response", "surveys", "syllabus-progress", "year-review",
  "badge-library", "pdfjs", "cdn-cgi", "apple-app-site-association",
]);

/**
 * One backend record. "missing" needs the application's own 404: no body, or its JSON error.
 * A gateway's 404 page while a service restarts is HTML, and says nothing about the record.
 */
async function lookupRecord<T>(
  url: string,
  signal: AbortSignal,
  read: (body: unknown) => T | null
): Promise<Lookup<T>> {
  try {
    const res = await fetch(url, {
      headers: { accept: "application/json" },
      signal,
      // A short memory for "missing", so a page or post published just now is not hidden.
      cf: { cacheEverything: true, cacheTtlByStatus: { "200-299": 300, "404": 30, "500-599": 0 } },
    } as RequestInit);
    const text = await res.text();
    if (res.status === 404) return !text.trim() || text.trim().startsWith("{") ? "missing" : "unknown";
    if (!res.ok) return "unknown";
    const found = read(JSON.parse(text));
    return found ? { found } : "unknown";
  } catch {
    return "unknown";
  }
}

async function addressLeadsNowhere(url: URL, segs: string[], signal: AbortSignal): Promise<boolean> {
  const backendBase = getBackendBase(url.hostname);
  const { domain, subdomain } = parseDomainParts(url.hostname);
  const branding = await fetchBranding(domain, subdomain, backendBase, signal);
  const rootTag = nonEmpty(branding?.rootCatalogueTag);
  // Only a domain that serves a website at "/". A learner portal is left alone.
  if (!branding?.instituteId || !rootTag) return false;
  const base = `${backendBase}/admin-core-service/public`;
  const institute = `?instituteId=${encodeURIComponent(branding.instituteId)}`;
  return isMissingPage(segs, rootTag, {
    site: (tag) =>
      lookupRecord(
        `${base}/course-catalogue/v1/institute/get/by-tag${institute}&tagName=${encodeURIComponent(tag)}`,
        signal,
        (body) => {
          const json = (body as { catalogue_json?: string } | null)?.catalogue_json;
          const pages = json ? (JSON.parse(json) as { pages?: SitePage[] }).pages : undefined;
          return Array.isArray(pages) ? pages : null;
        }
      ),
    post: (slug) =>
      lookupRecord(`${base}/catalogue-blog/v1/post${institute}&slug=${encodeURIComponent(slug)}`, signal, (body) =>
        (body as BlogPost | null)?.slug ? (true as const) : null
      ),
  });
}

/**
 * The path's parts when it could be a website page, or null when it cannot: app screens,
 * a shop's own addresses ("/p/…", "/cart"), files, and the page editor's preview, which
 * shows pages that are not published yet.
 */
function websiteSegments(request: Request, url: URL): string[] | null {
  if (request.method !== "GET" && request.method !== "HEAD") return null;
  const segs = url.pathname.split("/").filter(Boolean);
  const first = (segs[0] || "").toLowerCase();
  if (!first || first.startsWith(".") || APP_ROUTE_SEGMENTS.has(first) || MORE_APP_SEGMENTS.has(first)) return null;
  if (isCommerceReservedSegment(first) || /\.[a-z0-9]{2,12}$/i.test(segs[segs.length - 1])) return null;
  return url.searchParams.get("preview") === "true" ? null : segs;
}

async function leadsNowhere(url: URL, segs: string[], deadlineMs: number): Promise<boolean> {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), deadlineMs);
  try {
    return await addressLeadsNowhere(url, segs, abort.signal);
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

/** The app's shell, which draws "Page Not Found" itself, with status 404 and noindex. */
async function asNotFound(response: Response): Promise<Response> {
  if (response.status !== 200 || !(response.headers.get("content-type") || "").includes("text/html")) return response;
  const html = (await response.text()).replace("</head>", () => `    <meta name="robots" content="noindex" />\n  </head>`);
  const headers = new Headers(response.headers);
  // index.html's validators would let a later visit be answered 304 from this copy.
  for (const name of ["content-length", "content-encoding", "etag", "last-modified"]) headers.delete(name);
  headers.set("cache-control", "no-store");
  return new Response(html, { status: 404, headers });
}

/**
 * For addresses only programs ask for, and only as files. Pages answers a missing file with
 * the app's HTML and status 200, which the program then reads as a broken file.
 */
function fileOrNotFound(response: Response): Response {
  if (!(response.headers.get("content-type") || "").includes("text/html")) return response;
  return new Response("Not found\n", {
    status: 404,
    headers: {
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "public, max-age=600, must-revalidate",
    },
  });
}

// ── Websites served as the institute's own files (src/lib/static-site.ts) ───

/** Past this a page is answered by the app instead. */
const STATIC_FILE_DEADLINE_MS = 5000;

/** The file, or null when the app should answer (the files are down, or have no such page). */
async function serveStaticFile(request: Request, target: StaticTarget): Promise<Response | null> {
  const headersIn = new Headers();
  for (const name of ["accept", "range", "if-none-match", "if-modified-since"]) {
    const value = request.headers.get(name);
    if (value) headersIn.set(name, value);
  }
  // The deadline is for the answer to start: a video may take longer than that to arrive.
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), STATIC_FILE_DEADLINE_MS);
  let file: Response;
  try {
    file = await fetch(target.url, { method: request.method, headers: headersIn, redirect: "manual", signal: abort.signal });
  } catch {
    return target.kind === "asset" ? new Response("Not available\n", { status: 502, headers: { "cache-control": "no-store" } }) : null;
  } finally {
    clearTimeout(timer);
  }
  if (target.kind === "page" && !file.ok && file.status !== 304) return null;
  const headers = new Headers(file.headers);
  // The project's own address is hidden from search engines; the institute's domain is not.
  headers.delete("x-robots-tag");
  return new Response(file.body, { status: file.status, statusText: file.statusText, headers });
}

export const onRequest: PagesFunction = async (context) => {
  const response = await answer(context);
  const { hostname, pathname } = new URL(context.request.url);
  if (!isHiddenFromSearch(hostname, pathname)) return response;
  const hidden = new Response(response.body, response);
  hidden.headers.set("x-robots-tag", "noindex");
  return hidden;
};

// ── Printed pages (src/lib/site-print.ts) ───────────────────────────────────

/** Past this the page is drawn by the app instead. */
const PRINT_DEADLINE_MS = 1500;

async function fetchPrint(url: URL): Promise<PrintedPage | null> {
  const file = printedPageUrl(url);
  if (!file) return null;
  try {
    const res = await fetch(file, {
      signal: AbortSignal.timeout(PRINT_DEADLINE_MS),
      cf: { cacheTtl: 60, cacheEverything: true },
    } as RequestInit);
    return res.ok ? readPrint(await res.json()) : null;
  } catch {
    return null;
  }
}

/** The app's page with the printed one in it, or null when there is none. */
async function withPrint(page: Response, print: PrintedPage | null, forCrawler: boolean): Promise<Response | null> {
  if (!print || page.status !== 200 || !(page.headers.get("content-type") || "").includes("text/html")) return null;
  const html = composePrint(await page.clone().text(), print, forCrawler);
  if (!html) return null;
  const headers = new Headers(page.headers);
  // index.html's validators would let a later visit be answered 304 from this copy.
  for (const name of ["content-length", "content-encoding", "etag", "last-modified"]) headers.delete(name);
  return new Response(html, { status: 200, headers });
}

/** index.html whole: a 304 would leave the browser on the copy it already has. */
function wholePage(request: Request): Request {
  const headers = new Headers(request.headers);
  headers.delete("if-none-match");
  headers.delete("if-modified-since");
  return new Request(request.url, { headers });
}

const answer: PagesFunction = async (context) => {
  // An uncaught fault or a CPU-limit kill in this worker serves the static asset instead of
  // an error page. (Absent in tests and in older runtimes, hence the guard.)
  try {
    (context as { passThroughOnException?: () => void }).passThroughOnException?.();
  } catch {
    // not available: nothing to do
  }
  const { request } = context;
  const ua = request.headers.get("user-agent") || "";
  const url = new URL(request.url);

  // Per-institute PWA manifest. Handled before the crawler check because this
  // one is for real browsers, not bots.
  if (url.pathname === "/manifest.webmanifest") {
    return serveManifest(context, url);
  }

  // Per-institute favicon. Also handled before the crawler check: the whole
  // point is that the callers that ask for it (browsers, Google's favicon
  // fetcher) do not identify as crawlers.
  if (url.pathname === "/favicon.ico") {
    return serveFavicon(context, url);
  }

  // Per-host robots.txt and sitemaps — also for real browsers and search
  // engines' non-crawler fetchers, hence before the UA check.
  if (url.pathname === "/robots.txt") {
    return serveRobots(context, url);
  }
  const sitemapMatch = url.pathname.match(/^\/(?:([^/]+)\/)?sitemap\.xml$/);
  if (sitemapMatch) {
    return serveSitemap(context, url, sitemapMatch[1]);
  }
  // The institute's llms.txt, for AI tools.
  if (url.pathname === "/llms.txt" && request.method === "GET") {
    const llms = await serveLlmsTxt(url);
    if (llms) return llms;
  }
  if (url.pathname === "/llms.txt" || url.pathname.startsWith("/.well-known/")) {
    return fileOrNotFound(await context.next());
  }

  // Before anything of the app's: these addresses are files for every visitor and crawler.
  if (request.method === "GET" || request.method === "HEAD") {
    const target = staticTarget(url);
    const file = target && (await serveStaticFile(request, target));
    if (file) return file;
  }

  // A shop's product and collection pages (head tags for every visitor) and
  // the old site's redirects. null for everything that is not a shop's
  // business, which then continues below untouched.
  if (request.method === "GET") {
    const commerce = await commerceResponse(context, url);
    if (commerce) return commerce;
  }

  const siteSegs = websiteSegments(request, url);
  const print = request.method === "GET" && siteSegs ? await fetchPrint(url) : null;

  // Only intercept for crawlers
  if (!CRAWLER_UA_REGEX.test(ua)) {
    if (print) {
      const page = await context.next(wholePage(request));
      return (await withPrint(page, print, false)) ?? page;
    }
    if (request.method === "GET" && AUDIENCE_FORM_PATH.test(url.pathname)) {
      return serveAudienceFormShell(context, url);
    }
    if (isFirstScreenRequest(request, url, context.env)) {
      return serveWithFirstScreen(context, url);
    }
    // Search engines get a real 404 on every website. A visitor's browser shows the same
    // "Page Not Found" either way, so only the hosts that already opted in to a lookup on
    // visitors' requests pay for one here.
    if (siteSegs && prerenderHosts(context.env).has(url.hostname.toLowerCase().replace(/^www\./, ""))) {
      // Side by side, so a real page waits for the lookup only where that is the slower one.
      const [page, nowhere] = await Promise.all([
        context.next(),
        leadsNowhere(url, siteSegs, MISSING_PAGE_DEADLINE_MS),
      ]);
      return nowhere ? asNotFound(page) : page;
    }
    return context.next();
  }
  if (siteSegs && (await leadsNowhere(url, siteSegs, MISSING_PAGE_CRAWLER_DEADLINE_MS))) {
    return asNotFound(await context.next());
  }

  // Only intercept HTML page requests, not assets
  const ext = url.pathname.split(".").pop()?.toLowerCase();
  if (
    ext &&
    ["js", "css", "png", "jpg", "jpeg", "gif", "svg", "webp", "ico", "woff", "woff2", "ttf", "json", "webmanifest"].includes(ext)
  ) {
    return context.next();
  }

  // Get the original HTML response
  const response = await context.next();
  const contentType = response.headers.get("content-type") || "";
  if (!contentType.includes("text/html")) {
    return response;
  }

  const hostname = url.hostname;
  const backendBase = getBackendBase(hostname);
  const { domain, subdomain } = parseDomainParts(hostname);

  // Fetch branding from domain-routing API
  const branding = await fetchBranding(domain, subdomain, backendBase);
  if (!branding) {
    return response;
  }

  // Try page-level SEO for catalogue routes (/{tag}, /{tag}/{page}, or /{page}
  // on a root-mounted host); every other route — and any failure — keeps the
  // branding fallback.
  const segs = url.pathname.split("/").filter(Boolean);
  // Up to three segments: /{tag}/{blog-page}/{post-slug} is the longest catalogue address.
  const looksLikeCatalogue = segs.length <= 3 && !APP_ROUTE_SEGMENTS.has((segs[0] || "").toLowerCase());
  const resolved = looksLikeCatalogue
    ? await resolveCataloguePage(backendBase, branding, segs)
    : null;
  // Not a page: maybe a course details page, which has no catalogue page entry.
  const courseSeo =
    !resolved && looksLikeCatalogue ? await resolveCourseSeo(backendBase, branding, segs, url.origin) : null;
  const pageSeo = resolved ? pageSeoOf(resolved.page, resolved.post) : courseSeo;
  const post = resolved?.post;

  // The request's site language: ?lang= when the site offers it and has
  // translations for it, else its base language. null for a site without
  // languages — every tag below is then exactly what it was before languages
  // existed.
  const seoLocale = resolved
    ? seoLocaleContext(resolved.catalogue.i18n, url.searchParams.get(LOCALE_PARAM))
    : null;
  // Titles and descriptions through the site dictionary (identity when null
  // or when the string has no translation).
  const localize = (text: string): string => (seoLocale ? translateText(text, seoLocale.dict) : text);

  const title = escapeHtml(
    localize(pageSeo?.title || branding.tabText || branding.instituteName || "")
  );
  const description = escapeHtml(
    localize(pageSeo?.description || `${branding.instituteName}`)
  );

  // The big unfurl thumbnail uses the main institute logo; the favicon /
  // apple-touch-icon prefer the dedicated tab icon. Resolve both (deduped).
  const ogImageFileId =
    branding.instituteLogoFileId || branding.tabIconFileId || "";
  const faviconFileId =
    branding.tabIconFileId || branding.instituteLogoFileId || "";
  const [ogImage, faviconResolved] = await Promise.all([
    ogImageFileId ? resolveLogoUrl(ogImageFileId, backendBase) : Promise.resolve(""),
    faviconFileId === ogImageFileId
      ? Promise.resolve("")
      : faviconFileId
        ? resolveLogoUrl(faviconFileId, backendBase)
        : Promise.resolve(""),
  ]);
  const favicon = faviconResolved || ogImage;

  // The S3 objects are served with a wrong content-type, which makes crawlers
  // refuse to render them. Route og:image through our same-origin proxy, which
  // re-serves the bytes with a correct image/* content-type.
  // Page-level OG image (stored as a full public URL) wins over the logo;
  // both go through the same-origin proxy for the content-type fix.
  const ogImageSource = pageSeo?.ogImage || ogImage;
  const ogImageProxied =
    pageSeo?.ogImageDirect ||
    (ogImageSource ? `${url.origin}/branding-image?u=${encodeURIComponent(ogImageSource)}` : "");

  // Build OG meta tags
  const ogTags = [
    `<meta property="og:title" content="${title}" />`,
    `<meta property="og:description" content="${description}" />`,
    `<meta property="og:type" content="${post ? "article" : "website"}" />`,
    `<meta property="og:url" content="${escapeHtml(request.url)}" />`,
    ogImageProxied ? `<meta property="og:image" content="${escapeHtml(ogImageProxied)}" />` : "",
    post && nonEmpty(post.published_at)
      ? `<meta property="article:published_time" content="${escapeHtml(post.published_at!)}" />`
      : "",
    // Twitter card — a post or a course with a cover gets the large card.
    `<meta name="twitter:card" content="${(post || courseSeo) && ogImageProxied ? "summary_large_image" : "summary"}" />`,
    `<meta name="twitter:title" content="${title}" />`,
    `<meta name="twitter:description" content="${description}" />`,
    ogImageProxied ? `<meta name="twitter:image" content="${escapeHtml(ogImageProxied)}" />` : "",
  ]
    .filter(Boolean)
    .join("\n    ");

  // Canonical: the request URL without query/hash (cache-busters and tracking
  // params must not fork the page into several indexed copies). On the day a
  // site moves to its own apex the canonical follows the host automatically.
  // A non-base site language keeps its ?lang=: the Hindi page is its own page,
  // not a duplicate of the English one.
  const canonical = seoLocale
    ? localizedPageUrl(url.origin, url.pathname, seoLocale.locale, seoLocale.baseLocale)
    : `${url.origin}${url.pathname.replace(/\/+$/, "") || "/"}`;
  const seoTags: string[] = [`<link rel="canonical" href="${escapeHtml(canonical)}" />`];
  if (seoLocale) {
    // Every language version of this page (each language with translations),
    // so search engines pair them; none while only the base has text.
    for (const alternate of hreflangAlternates(url.origin, url.pathname, seoLocale)) {
      seoTags.push(
        `<link rel="alternate" hreflang="${escapeHtml(alternate.hreflang)}" href="${escapeHtml(alternate.href)}" />`
      );
    }
  }
  if (resolved) {
    const siteSeo = resolved.catalogue.seo;
    const keywords = Array.isArray(siteSeo.keywords)
      ? siteSeo.keywords.map(nonEmpty).filter(Boolean).join(", ")
      : nonEmpty(siteSeo.keywords as string | undefined);
    if (keywords) seoTags.push(`<meta name="keywords" content="${escapeHtml(keywords)}" />`);
    if (nonEmpty(siteSeo.googleSiteVerification)) {
      seoTags.push(
        `<meta name="google-site-verification" content="${escapeHtml(siteSeo.googleSiteVerification!)}" />`
      );
    }
    const siteUrl = resolved.rootMounted ? `${url.origin}/` : `${url.origin}/${resolved.tag}`;
    // A path site on a host that has a main (root-mounted) site: the organisation is the main site's.
    const hostRootTag = nonEmpty(branding.rootCatalogueTag);
    const hostRootCatalogue =
      !resolved.rootMounted && hostRootTag && normRoute(hostRootTag) !== normRoute(resolved.tag)
        ? await fetchCatalogue(backendBase, branding.instituteId, hostRootTag)
        : null;
    const ld = buildStructuredData(
      url.origin,
      siteUrl,
      canonical,
      branding,
      resolved.catalogue,
      ogImageProxied,
      localize(pageSeo?.title || branding.instituteName || ""),
      localize(pageSeo?.description || ""),
      hostRootCatalogue ? { siteUrl: `${url.origin}/`, catalogue: hostRootCatalogue } : null
    );
    seoTags.push(`<script type="application/ld+json">${ld}</script>`);
    if (post) {
      seoTags.push(`<script type="application/ld+json">${buildBlogPostingData(canonical, siteUrl, post, ogImageProxied, localize(pageSeo?.description || ""))}</script>`);
    }
  }

  let html = await response.text();

  // Replace the static description with institute-specific one
  html = html.replace(
    /<meta name="description" content="Learning Platform" \/>/,
    `<meta name="description" content="${description}" />`
  );

  // Replace the static title (matches both empty and "Course Catalogue").
  html = html.replace(/<title>[^<]*<\/title>/, `<title>${title}</title>`);

  // Inject OG + SEO tags before </head>
  html = html.replace("</head>", `    ${ogTags}\n    ${seoTags.join("\n    ")}\n  </head>`);

  // Replace existing apple-touch-icon and favicon with the institute icon for crawlers
  if (favicon) {
    const escapedLogo = escapeHtml(favicon);
    // Replace apple-touch-icon href
    html = html.replace(
      /<link\s+rel="apple-touch-icon"[^>]*\/>/,
      `<link rel="apple-touch-icon" href="${escapedLogo}" />`
    );
    // Replace any existing shortcut icon / icon links
    html = html.replace(
      /<link\s+rel="(?:shortcut )?icon"[^>]*\/>/g,
      `<link rel="icon" href="${escapedLogo}" />`
    );
    // Also add a favicon link if none existed.
    //
    // This MUST test for a real <link> tag, not the bare substring `rel="icon"`.
    // index.html has no icon link at all (only apple-touch-icon), but its inline
    // branding script contains the selector string 'link[rel="icon"]' — so a
    // substring check matched the JS source and silently skipped the injection
    // on every white-labelled domain. Crawlers then found no icon link, fell
    // back to /favicon.ico, and Google listed those domains with the Vacademy
    // mark.
    if (!/<link[^>]+rel="(?:shortcut )?icon"/.test(html)) {
      html = html.replace(
        "</head>",
        `    <link rel="icon" href="${escapedLogo}" />\n  </head>`
      );
    }
  }

  // Strip the manifest link for crawlers — it references default Vacademy icons
  html = html.replace(/<link\s+rel="manifest"[^>]*\/?>/, "");

  // The document's language is the page's language (index.html says "en").
  if (seoLocale) {
    html = withHtmlLang(html, seoLocale.locale);
  }

  // Rebuild headers: the body length changed (and reading .text() may have
  // decompressed it), so a stale content-length/content-encoding would
  // truncate or corrupt the response. Let the runtime recompute them.
  const headers = new Headers(response.headers);
  headers.delete("content-length");
  headers.delete("content-encoding");

  const page = new Response(html, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
  // Crawlers run no script: with a printed page they read its text too.
  return (await withPrint(page, print, true)) ?? page;
};
