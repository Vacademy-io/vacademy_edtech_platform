import type { CatalogueLiveSession } from "@/services/live-session-catalogue";

/** courseCatalog.liveSessions, resolved. */
export interface CatalogLiveSessionsConfig {
  tags: string;
  days: number;
  limit: number;
}

const DEFAULT_TAGS = "live sessions";

/** null = the section lists courses only. */
export const resolveCatalogLiveSessions = (
  raw: { enabled?: boolean; tags?: string; days?: number; limit?: number } | null | undefined,
): CatalogLiveSessionsConfig | null => {
  if (!raw || raw.enabled !== true) return null;
  const tags = (raw.tags ?? "").trim() || DEFAULT_TAGS;
  const days = Number.isFinite(raw.days) && (raw.days as number) > 0 ? Math.min(raw.days as number, 365) : 90;
  const limit = Number.isFinite(raw.limit) && (raw.limit as number) > 0 ? Math.min(raw.limit as number, 50) : 24;
  return { tags, days, limit };
};

/** A grid row standing for one live class (the fields the catalogue reads off a course). */
export interface LiveSessionCatalogRow {
  id: string;
  package_name: string;
  title: string;
  description: string;
  course_html_description_html: string;
  thumbnail: string;
  bannerImage: string;
  course_preview_image_media_id: string | null;
  price: number;
  min_plan_actual_price: number;
  currency?: string;
  type: string;
  level: string;
  instructor: string;
  duration: string;
  rating: number;
  comma_separeted_tags: string;
  createdAt: string;
  created_at: string;
  /** Where the card goes instead of a course details page. */
  liveSessionRegistrationUrl: string;
}

const PLACEHOLDER = "/api/placeholder/300/200";

const registrationUrlOf = (s: CatalogueLiveSession): string =>
  s.registration_url?.trim() || `/register/live-class?sessionId=${encodeURIComponent(s.session_id)}`;

/**
 * One row per live class (a class with several upcoming dates is listed once,
 * at its soonest date). `when` formats the start time for the card text.
 */
export const liveSessionsToCatalogRows = (
  sessions: CatalogueLiveSession[],
  cfg: Pick<CatalogLiveSessionsConfig, "tags">,
  when: (s: CatalogueLiveSession) => string,
): LiveSessionCatalogRow[] => {
  const seen = new Set<string>();
  const rows: LiveSessionCatalogRow[] = [];
  const sorted = [...sessions].sort((a, b) => Date.parse(a.starts_at) - Date.parse(b.starts_at));
  for (const s of sorted) {
    if (!s?.session_id || seen.has(s.session_id)) continue;
    seen.add(s.session_id);
    const price = s.is_paid && typeof s.price === "number" && s.price > 0 ? s.price : 0;
    const image = s.image_url?.trim() || null;
    const whenText = when(s);
    const about = s.description_text?.trim() || "";
    const description = [whenText, about].filter(Boolean).join(" · ");
    rows.push({
      id: s.session_id,
      package_name: s.title,
      title: s.title,
      description,
      course_html_description_html: description,
      thumbnail: image || PLACEHOLDER,
      bannerImage: image || PLACEHOLDER,
      course_preview_image_media_id: image,
      price,
      min_plan_actual_price: price,
      currency: s.currency || undefined,
      type: "Live class",
      level: "",
      instructor: "",
      duration: "",
      rating: 0,
      comma_separeted_tags: cfg.tags,
      // Upcoming classes sort first under "Newest".
      createdAt: s.starts_at,
      created_at: s.starts_at,
      liveSessionRegistrationUrl: registrationUrlOf(s),
    });
  }
  return rows;
};
