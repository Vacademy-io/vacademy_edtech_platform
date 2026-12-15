import { BUILTIN_TEMPLATES, type BuiltinTemplateId } from "./builtin-templates";
import type { PublicPageConfig } from "./session-template-tokens";

export interface ResolvedTemplate {
  html: string;
  css: string;
}

const STYLE_BLOCK_RE = /<style[^>]*>([\s\S]*?)<\/style>/gi;

/** A pasted page keeps its styles in <style> tags; the sanitiser drops those, so they travel as the css half. */
const splitStyles = (html: string, css: string): ResolvedTemplate => {
  const found: string[] = [];
  const body = html.replace(STYLE_BLOCK_RE, (_m, inner: string) => {
    found.push(inner);
    return "";
  });
  return { html: body, css: [...found, css].filter(Boolean).join("\n") };
};

/** Which template the institute chose, or null for the standard page (also for anything unusable). */
export const resolveTemplate = (
  config: PublicPageConfig | null | undefined,
): ResolvedTemplate | null => {
  if (!config) return null;
  if (config.mode === "builtin") {
    const found = BUILTIN_TEMPLATES[config.templateId as BuiltinTemplateId];
    return found ?? null;
  }
  if (config.mode === "custom" && config.customHtml?.trim()) {
    return splitStyles(config.customHtml, config.customCss ?? "");
  }
  return null;
};

const normaliseRoute = (route: string | undefined): string =>
  (route ?? "").trim().replace(/^\/+|\/+$/g, "").toLowerCase();

interface CataloguePageLike {
  id?: string;
  route?: string;
  components?: { type: string; enabled?: boolean; props?: Record<string, unknown> }[];
}

/**
 * The HTML page of a site (made in Manage Pages or by the website tool) that the institute chose for its public
 * live classes. Null when the site has no such page or the page is not a pasted-HTML page.
 */
export const pickSitePageTemplate = (
  pages: CataloguePageLike[] | undefined,
  pageRoute: string | undefined,
): ResolvedTemplate | null => {
  const want = normaliseRoute(pageRoute);
  if (!want) return null;
  const page = pages?.find(
    (p) => normaliseRoute(p.route) === want || normaliseRoute(p.id) === want,
  );
  const component = page?.components?.find(
    (c) => c.type === "htmlPage" && c.enabled !== false,
  );
  const html = component?.props?.html;
  if (typeof html !== "string" || !html.trim()) return null;
  const css = component?.props?.css;
  return { html, css: typeof css === "string" ? css : "" };
};
