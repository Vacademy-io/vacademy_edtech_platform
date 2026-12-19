/**
 * Head fixes for catalogue pages in a visitor's browser (CatalogueSeoHead).
 * Crawlers get the same tags from the edge middleware; these only keep the
 * browser's own head from contradicting them.
 */
import { useEffect } from "react";
import { LOCALE_PARAM } from "./catalogue-i18n";

/** Marks the canonical link CatalogueSeoHead added (it removes only its own). */
const OWN_CANONICAL_ATTR = "data-catalogue-canonical";

/**
 * index.html ships <meta name="description" content="Learning Platform">.
 * Helmet adds the page's own description as a SECOND tag instead of replacing
 * it, so a tool reading the first one saw the placeholder on every page. While
 * this page sets its own description the static tag is taken out, and put back
 * when it unmounts. (Crawlers already got the page's text in that tag from the
 * edge; Helmet's copy stays either way.)
 */
export const useHideStaticDescription = (description: string) => {
  useEffect(() => {
    if (!description) return;
    const stale = Array.from(
      document.head.querySelectorAll<HTMLMetaElement>('meta[name="description"]:not([data-react-helmet])')
    ).map((el) => ({ el, parent: el.parentNode, next: el.nextSibling }));
    stale.forEach(({ el }) => el.remove());
    return () => {
      stale.forEach(({ el, parent, next }) => {
        if (!parent || el.isConnected) return;
        parent.insertBefore(el, next && next.parentNode === parent ? next : null);
      });
    };
  }, [description]);
};

/**
 * A self-referencing canonical for visitors' browsers. Crawlers get one from
 * the edge, and shop pages write their own: this only fills the gap when, once
 * Helmet has written the head, the page still has none — so it never competes
 * with another canonical. The site language (?lang=) is kept, as the edge does.
 */
export const useSelfCanonical = (pathKey: string) => {
  useEffect(() => {
    let added: HTMLLinkElement | null = null;
    let raf2 = 0;
    const raf1 = requestAnimationFrame(() => {
      raf2 = requestAnimationFrame(() => {
        if (document.head.querySelector('link[rel="canonical"]')) return;
        const { origin, pathname, search } = window.location;
        const lang = new URLSearchParams(search).get(LOCALE_PARAM);
        added = document.createElement("link");
        added.rel = "canonical";
        added.href = `${origin}${pathname}${lang ? `?${LOCALE_PARAM}=${encodeURIComponent(lang)}` : ""}`;
        added.setAttribute(OWN_CANONICAL_ATTR, "");
        document.head.appendChild(added);
      });
    });
    return () => {
      cancelAnimationFrame(raf1);
      cancelAnimationFrame(raf2);
      added?.remove();
    };
  }, [pathKey]);
};
