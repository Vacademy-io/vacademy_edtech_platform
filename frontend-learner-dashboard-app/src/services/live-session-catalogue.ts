import axios from "axios";
import { BASE_URL } from "@/constants/urls";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";

/**
 * Public live classes / webinars an admin ticked "Publish to Course Catalogue" for.
 * Read from the open endpoint (no login), shared by the course catalogue page and the
 * website builder's `liveSessions` section.
 */

export interface CatalogueLiveSession {
  session_id: string;
  schedule_id: string;
  title: string;
  subject: string | null;
  description_text: string | null;
  starts_at: string;
  ends_at: string;
  timezone: string;
  is_paid: boolean;
  price: number | null;
  currency: string | null;
  registration_url: string | null;
  recorded?: boolean | null;
  image_url?: string | null;
}

const publicAxios = axios.create({ withCredentials: false });

export const listCatalogueLiveSessions = async (
  instituteId: string,
  opts: { days?: number; limit?: number } = {},
): Promise<CatalogueLiveSession[]> => {
  const res = await publicAxios.get<{ data?: CatalogueLiveSession[] }>(
    `${BASE_URL}/admin-core-service/open/v1/live-sessions/catalogue`,
    { params: { instituteId, days: opts.days ?? 90, limit: opts.limit ?? 12 } },
  );
  const sessions = res.data?.data ?? [];
  // iOS app / Mac App Store builds hide every paid surface (ios-iap-compliance), so paid
  // classes are not listed there; free ones still are.
  return shouldHidePaidPurchaseUI() ? sessions.filter((s) => !s.is_paid) : sessions;
};

/** The start time in the session's own timezone, e.g. "Dec 20, 2026, 6:00 PM IST". */
export const formatSessionWhen = (s: Pick<CatalogueLiveSession, "starts_at" | "timezone">): string => {
  try {
    // dateStyle/timeStyle cannot be combined with timeZoneName (that throws and
    // fell back to toLocaleString: "23/12/2026, 18:00:00", no zone), so the
    // parts are spelled out.
    return new Intl.DateTimeFormat(undefined, {
      day: "numeric",
      month: "short",
      year: "numeric",
      hour: "numeric",
      minute: "2-digit",
      timeZone: s.timezone || undefined,
      timeZoneName: "short",
    }).format(new Date(s.starts_at));
  } catch {
    return new Date(s.starts_at).toLocaleString();
  }
};

export const formatSessionPrice = (s: Pick<CatalogueLiveSession, "price" | "currency">): string => {
  try {
    return new Intl.NumberFormat(undefined, {
      style: "currency",
      currency: s.currency || "INR",
      maximumFractionDigits: 0,
    }).format(s.price ?? 0);
  } catch {
    return `${s.currency ?? ""} ${s.price ?? ""}`.trim();
  }
};

/** One published session for its details view (GET .../catalogue/{sessionId}). */
export interface CatalogueLiveSessionDetail extends CatalogueLiveSession {
  /** Already sanitised on the server. */
  description_html: string | null;
  duration_minutes: number | null;
  /** Every upcoming class of this session, soonest first. */
  occurrences: { schedule_id: string; starts_at: string; ends_at: string }[];
}

export const getCatalogueLiveSession = async (
  instituteId: string,
  sessionId: string,
): Promise<CatalogueLiveSessionDetail> => {
  const detail = (
    await publicAxios.get<{ data: CatalogueLiveSessionDetail }>(
      `${BASE_URL}/admin-core-service/open/v1/live-sessions/catalogue/${encodeURIComponent(sessionId)}`,
      { params: { instituteId } },
    )
  ).data.data;
  // Same rule as the list: a paid class is not reachable (e.g. by a pasted link) in those builds.
  if (detail.is_paid && shouldHidePaidPurchaseUI()) throw new Error("paid class hidden in this build");
  return detail;
};

const inZone = (iso: string, timezone: string, opts: Intl.DateTimeFormatOptions): string => {
  try {
    return new Intl.DateTimeFormat(undefined, { ...opts, timeZone: timezone || undefined }).format(new Date(iso));
  } catch {
    return new Date(iso).toLocaleString();
  }
};

/** "Sat, Dec 20, 2026" in the session's timezone. */
export const formatSessionDate = (iso: string, timezone: string) =>
  inZone(iso, timezone, { weekday: "short", year: "numeric", month: "short", day: "numeric" });

/** "6:00 PM IST" in the session's timezone. */
export const formatSessionTime = (iso: string, timezone: string) =>
  inZone(iso, timezone, { hour: "numeric", minute: "2-digit", timeZoneName: "short" });

/** "1 hr 30 min" / "45 min". */
export const formatDuration = (minutes: number | null | undefined): string | null => {
  if (!minutes || minutes <= 0) return null;
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return [h ? `${h} hr` : "", m ? `${m} min` : ""].filter(Boolean).join(" ");
};
