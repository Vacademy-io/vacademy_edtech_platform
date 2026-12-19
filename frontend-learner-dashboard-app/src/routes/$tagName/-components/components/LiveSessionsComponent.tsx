import React, { useEffect } from "react";
import { useQuery } from "@tanstack/react-query";
import { useLocation, useRouter } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { FitImage } from "@/components/common/fit-image/FitImage";
import { cn } from "@/lib/utils";
import { LiveSessionDetailDialog } from "@/components/common/live-session-detail/LiveSessionDetailDialog";
import {
  formatSessionPrice,
  formatSessionWhen,
  listCatalogueLiveSessions,
  type CatalogueLiveSession,
} from "@/services/live-session-catalogue";

/**
 * Catalogue section `liveSessions`: the institute's upcoming public live classes and
 * webinars that an admin ticked "Publish to Course Catalogue" for, as cards. Read live
 * from the open catalogue endpoint. The section's `openMode` decides what a card opens: a
 * details popup (the default), or the session's own full page, the public registration page
 * (the template the institute chose for public classes, including one built in this builder)
 * on the site's own domain. Visitors never see an empty section; the builder preview
 * explains it.
 */

const WEBINAR_PARAM = "webinar";

/** The session's full page on this site's own domain (the API link may name another). */
const sessionPagePath = (s: Pick<CatalogueLiveSession, "session_id" | "registration_url">): string => {
  if (s.registration_url) {
    try {
      const url = new URL(s.registration_url);
      return `${url.pathname}${url.search}`;
    } catch {
      // fall through to the standard route
    }
  }
  return `/register/live-class?sessionId=${encodeURIComponent(s.session_id)}`;
};

const COLUMN_CLASSES: Record<number, string> = {
  2: "lg:grid-cols-2",
  3: "lg:grid-cols-3",
  4: "lg:grid-cols-4",
};

const CARD_CLASS =
  "catalogue-card-elevated group flex h-full w-full flex-col overflow-hidden text-start";

export interface LiveSessionsProps {
  title?: string;
  subtitle?: string;
  columns?: number;
  /** Most cards shown (1-24). */
  limit?: number;
  /** Look-ahead window in days (1-90). */
  days?: number;
  /** What a card opens. Sections saved before this setting have none: popup. */
  openMode?: "popup" | "page";
  /** Full page only: open it in a new tab. */
  openInNewTab?: boolean;
  /** Link text on the card; empty uses the translated "View details". */
  cardLabel?: string;
  /** Popup only: the text of its register button. */
  registerLabel?: string;
  showPrice?: boolean;
  backgroundColor?: string;
  instituteId?: string;
  isPreviewMode?: boolean;
}

const clamp = (n: unknown, min: number, max: number, fallback: number) =>
  Math.min(max, Math.max(min, Number(n) || fallback));

export const LiveSessionsComponent: React.FC<LiveSessionsProps> = ({
  title,
  subtitle,
  columns = 3,
  limit = 6,
  days = 90,
  openMode = "popup",
  openInNewTab = false,
  cardLabel,
  registerLabel,
  showPrice = true,
  backgroundColor,
  instituteId,
  isPreviewMode,
}) => {
  const { t } = useTranslation("coursePlayerB");
  const cols = clamp(columns, 2, 4, 3);
  const max = clamp(limit, 1, 24, 6);
  const lookAhead = clamp(days, 1, 90, 90);

  const { data: sessions = [], isLoading } = useQuery({
    queryKey: ["LIVE_SESSIONS_CATALOGUE", instituteId, max, lookAhead],
    queryFn: () => listCatalogueLiveSessions(instituteId!, { limit: max, days: lookAhead }),
    enabled: !!instituteId,
    staleTime: 60_000,
    retry: false,
  });

  // Deep link ?webinar=<session id>: opens that session the way this section opens a card.
  const opensPage = openMode === "page";
  const location = useLocation();
  const router = useRouter();
  const webinarId = new URLSearchParams(location.searchStr || "").get(WEBINAR_PARAM);
  const setOpen = (id: string | null) => {
    const params = new URLSearchParams(location.searchStr || "");
    if (id) params.set(WEBINAR_PARAM, id);
    else params.delete(WEBINAR_PARAM);
    const qs = params.toString();
    router.history.push(`${location.pathname}${qs ? `?${qs}` : ""}`);
  };
  useEffect(() => {
    if (!opensPage || !webinarId || isPreviewMode) return;
    window.location.replace(sessionPagePath({ session_id: webinarId, registration_url: null }));
  }, [opensPage, webinarId, isPreviewMode]);

  if (!instituteId) return null;
  if (!isLoading && sessions.length === 0) {
    return isPreviewMode ? (
      <section className="catalogue-section bg-catalogue-bg">
        <div className="catalogue-shell">
          <div className="catalogue-card border-dashed p-8 text-center text-sm text-catalogue-text-muted">
            {t(
              "liveSessions.emptyPreview",
              "No upcoming live classes are published yet. Tick “Publish to Course Catalogue” on a public live class; this section stays hidden until one is.",
            )}
          </div>
        </div>
      </section>
    ) : null;
  }

  return (
    <section
      className="catalogue-section bg-catalogue-bg"
      style={backgroundColor ? { backgroundColor } : undefined}
    >
      <div className="catalogue-shell">
        {(title || subtitle) && (
          <div className="catalogue-section-header">
            {title && <h2 className="catalogue-h2">{title}</h2>}
            {subtitle && <p className="catalogue-lead catalogue-measure-start">{subtitle}</p>}
          </div>
        )}
        <div className={cn("grid gap-4 md:gap-6", "grid-cols-2 sm:grid-cols-3", COLUMN_CLASSES[cols])}>
          {isLoading
            ? Array.from({ length: cols }).map((_, i) => (
                <div key={i} className="catalogue-card overflow-hidden">
                  <div className="catalogue-skeleton catalogue-aspect-video w-full" />
                  <div className="p-4">
                    <div className="catalogue-skeleton catalogue-skeleton-title w-2/3" />
                  </div>
                </div>
              ))
            : sessions.map((s: CatalogueLiveSession) => {
                const body = (
                  <>
                    <div className="relative aspect-[16/8] w-full overflow-hidden bg-catalogue-bg-muted">
                      {s.image_url ? (
                        <FitImage src={s.image_url} alt="" loading="lazy" className="absolute inset-0 size-full" />
                      ) : (
                        <div className="absolute inset-0 flex items-center justify-center text-2xl text-catalogue-text-muted">
                          📡
                        </div>
                      )}
                      <span className="absolute left-2 top-2 inline-flex items-center gap-1 rounded-full bg-red-600 px-2 py-0.5 text-[10px] font-bold uppercase tracking-wide text-white">
                        <span className="size-1.5 rounded-full bg-white" />
                        {t("liveSessions.liveBadge", "Live class")}
                      </span>
                    </div>
                    <div className="flex flex-1 flex-col gap-1 p-3">
                      <h3 className="line-clamp-2 text-sm font-semibold leading-snug text-catalogue-text-primary">
                        {s.title}
                      </h3>
                      <p className="text-xs text-catalogue-text-muted">{formatSessionWhen(s)}</p>
                      <div className="mt-auto flex items-center justify-between pt-1.5">
                        {showPrice ? (
                          <span className="text-sm font-semibold text-catalogue-brand-ink">
                            {s.is_paid ? formatSessionPrice(s) : t("liveSessions.free", "Free")}
                          </span>
                        ) : (
                          <span />
                        )}
                        <span className="text-xs font-medium text-catalogue-brand-ink group-hover:underline">
                          {cardLabel?.trim() || t("liveSessions.viewDetails", "View details")}
                        </span>
                      </div>
                    </div>
                  </>
                );
                return opensPage ? (
                  <a
                    key={s.schedule_id}
                    href={isPreviewMode ? undefined : sessionPagePath(s)}
                    target={openInNewTab ? "_blank" : undefined}
                    rel={openInNewTab ? "noopener noreferrer" : undefined}
                    className={CARD_CLASS}
                  >
                    {body}
                  </a>
                ) : (
                  <button
                    key={s.schedule_id}
                    type="button"
                    onClick={() => setOpen(s.session_id)}
                    className={CARD_CLASS}
                  >
                    {body}
                  </button>
                );
              })}
        </div>
      </div>
      {!opensPage && (
        <LiveSessionDetailDialog
          instituteId={instituteId}
          sessionId={webinarId}
          onClose={() => setOpen(null)}
          variant="site"
          registerLabel={registerLabel}
          isPreviewMode={isPreviewMode}
        />
      )}
    </section>
  );
};

export default LiveSessionsComponent;
