import { useEffect, useState, type CSSProperties } from "react";
import { getPublicUrl } from "@/services/upload_file";
import type { YearStoryTheme } from "./year-review";

const APP_FONT = "var(--app-font-family), system-ui, sans-serif";
const FONT_NAME = /^[A-Za-z0-9 ]{2,40}$/;

const familyOf = (theme: YearStoryTheme) =>
  theme.font && FONT_NAME.test(theme.font) ? theme.font : null;

/** For the page's CSS. */
export const cssFont = (theme: YearStoryTheme) => {
  const family = familyOf(theme);
  return family ? `"${family}", ${APP_FONT}` : APP_FONT;
};

/** For the canvas, which does not read CSS variables. */
export const canvasFont = (theme: YearStoryTheme) => {
  const family = familyOf(theme);
  return family ? `"${family}", system-ui, sans-serif` : "system-ui, sans-serif";
};

/** The institute's colours as the variables year-review.css reads. They are data, not tokens. */
export const themeVariables = (theme: YearStoryTheme) =>
  ({
    "--yr-bg": theme.bg,
    "--yr-fg": theme.fg,
    "--yr-alt": theme.alt,
    "--yr-alt-fg": theme.alt_fg,
    "--yr-dot": theme.dot,
    "--yr-btn-fg": theme.btn_fg,
  }) as CSSProperties;

/** Loads the institute's story font, once. Without it the app's own font is used. */
export function useStoryFont(theme: YearStoryTheme | undefined) {
  const family = theme && familyOf(theme);
  useEffect(() => {
    if (!family) return;
    const id = `year-review-font-${family.replace(/ /g, "-")}`;
    if (document.getElementById(id)) return;
    const link = document.createElement("link");
    link.id = id;
    link.rel = "stylesheet";
    link.href = `https://fonts.googleapis.com/css2?family=${family.replace(/ /g, "+")}:wght@400;600;700&display=swap`;
    document.head.append(link);
  }, [family]);
}

/** The logo's address; "" until it is known, or when there is none. */
export function useLogoUrl(theme: YearStoryTheme | undefined): string {
  const fileId = theme?.logo_file_id;
  const [url, setUrl] = useState("");
  useEffect(() => {
    let current = true;
    setUrl("");
    if (fileId) {
      getPublicUrl(fileId)
        .then((address) => current && setUrl(address || ""))
        .catch(() => undefined);
    }
    return () => {
      current = false;
    };
  }, [fileId]);
  return url;
}
