import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Broadcast, CalendarBlank, Clock, Hourglass, VideoCamera } from "@phosphor-icons/react";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { FitImage } from "@/components/common/fit-image/FitImage";
import { sanitizeBlogHtml } from "@/routes/$tagName/-utils/blog-html";
import {
  formatDuration,
  formatSessionDate,
  formatSessionPrice,
  formatSessionTime,
  getCatalogueLiveSession,
} from "@/services/live-session-catalogue";

/**
 * Details of one published live class / webinar, opened from a catalogue card — the
 * session's counterpart of a course details page: cover, title, when and how long, the
 * full description, every upcoming date, and a Register button into the registration page.
 * `site` styles it with the website's catalogue theme, `app` with the learner app's tokens.
 */
interface Props {
  instituteId?: string;
  sessionId: string | null;
  onClose: () => void;
  variant?: "site" | "app";
  registerLabel?: string;
  isPreviewMode?: boolean;
}

/** A live class saved without a subject stores the placeholder "NONE": never show that. */
const shownSubject = (subject?: string | null): string | null => {
  const v = (subject ?? "").trim();
  return v && !["none", "null", "undefined", "-"].includes(v.toLowerCase()) ? v : null;
};

/** The dialog's close button sits on the cover image: a solid chip, readable on any picture. */
const CLOSE_ON_IMAGE =
  "[&>button:last-child]:z-10 [&>button:last-child]:rounded-full [&>button:last-child]:!bg-white/95 [&>button:last-child]:p-1.5 [&>button:last-child]:!text-slate-900 [&>button:last-child]:opacity-100 [&>button:last-child]:shadow-md";

const MetaTile = ({ icon, label, value }: { icon: React.ReactNode; label: string; value: string }) => (
  <div className="flex items-start gap-3 rounded-xl border border-black/10 bg-black/[0.03] p-3 dark:border-white/10 dark:bg-white/5">
    <span className="mt-0.5 text-lg opacity-70">{icon}</span>
    <div className="min-w-0">
      <p className="text-[11px] font-medium uppercase tracking-wide opacity-60">{label}</p>
      <p className="text-sm font-semibold leading-snug">{value}</p>
    </div>
  </div>
);

export const LiveSessionDetailDialog = ({
  instituteId,
  sessionId,
  onClose,
  variant = "app",
  registerLabel,
  isPreviewMode,
}: Props) => {
  const { t } = useTranslation("coursePlayerB");
  const { data: s, isLoading, isError } = useQuery({
    queryKey: ["LIVE_SESSION_CATALOGUE_DETAIL", instituteId, sessionId],
    queryFn: () => getCatalogueLiveSession(instituteId!, sessionId!),
    enabled: !!instituteId && !!sessionId,
    staleTime: 60_000,
    retry: false,
  });

  const btn =
    variant === "site"
      ? "catalogue-btn catalogue-btn-primary"
      : "inline-flex items-center justify-center rounded-lg bg-primary px-5 py-2.5 text-sm font-semibold text-primary-foreground hover:opacity-90";
  const priceCls = variant === "site" ? "text-catalogue-brand-ink" : "text-foreground";
  const duration = formatDuration(s?.duration_minutes);
  const cta = registerLabel || t("liveSessions.register", "Register");
  const more = (s?.occurrences ?? []).slice(1);

  return (
    <Dialog open={!!sessionId} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className={`max-h-[92vh] max-w-3xl gap-0 overflow-y-auto p-0 ${CLOSE_ON_IMAGE}`}>
        {isLoading ? (
          <div className="p-8 text-sm opacity-70">{t("liveSessions.loading", "Loading…")}</div>
        ) : isError || !s ? (
          <div className="p-8 text-sm opacity-70">
            <DialogTitle className="sr-only">{t("liveSessions.title", "Live class")}</DialogTitle>
            {t("liveSessions.notFound", "This live class is no longer available.")}
          </div>
        ) : (
          <>
            {/* The cover is usually a poster with text all over it: show it whole (a
                blurred copy fills the sides), never cropped or darkened. */}
            <div className="relative aspect-video w-full overflow-hidden bg-gradient-to-br from-slate-800 via-slate-700 to-slate-900">
              {s.image_url ? (
                <FitImage src={s.image_url} alt="" fit="contain" className="absolute inset-0 size-full" />
              ) : (
                <div className="absolute inset-0 flex items-center justify-center text-white/30">
                  <Broadcast size={72} weight="duotone" />
                </div>
              )}
            </div>

            <div className="flex flex-col gap-5 p-5 sm:p-7">
              <div className="flex flex-wrap items-center gap-2">
                <span className="inline-flex items-center gap-1 rounded-full bg-red-600 px-2.5 py-1 text-[11px] font-bold uppercase tracking-wide text-white">
                  <span className="size-1.5 animate-pulse rounded-full bg-white" />
                  {t("liveSessions.liveBadge", "Live class")}
                </span>
                <span className="rounded-full border border-black/10 bg-black/[0.04] px-2.5 py-1 text-[11px] font-semibold dark:border-white/10 dark:bg-white/10">
                  {s.is_paid ? formatSessionPrice(s) : t("liveSessions.free", "Free")}
                </span>
                {s.recorded && (
                  <span className="inline-flex items-center gap-1 rounded-full border border-black/10 bg-black/[0.04] px-2.5 py-1 text-[11px] font-semibold dark:border-white/10 dark:bg-white/10">
                    <VideoCamera size={12} weight="fill" />
                    {t("liveSessions.recorded", "Recorded")}
                  </span>
                )}
              </div>
              <DialogHeader className="-mt-2 space-y-1.5 text-start">
                {shownSubject(s.subject) && (
                  <p className="text-xs font-semibold uppercase tracking-wide opacity-60">{shownSubject(s.subject)}</p>
                )}
                <DialogTitle className="text-2xl font-bold leading-tight">{s.title}</DialogTitle>
                <DialogDescription className="sr-only">{s.title}</DialogDescription>
              </DialogHeader>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <MetaTile
                  icon={<CalendarBlank weight="duotone" />}
                  label={t("liveSessions.date", "Date")}
                  value={formatSessionDate(s.starts_at, s.timezone)}
                />
                <MetaTile
                  icon={<Clock weight="duotone" />}
                  label={t("liveSessions.time", "Time")}
                  value={formatSessionTime(s.starts_at, s.timezone)}
                />
                <MetaTile
                  icon={<Hourglass weight="duotone" />}
                  label={t("liveSessions.duration", "Duration")}
                  value={duration ?? t("liveSessions.durationTbd", "To be announced")}
                />
              </div>

              {s.description_html ? (
                <div className="flex flex-col gap-2">
                  <h3 className="text-base font-semibold">{t("liveSessions.about", "About this session")}</h3>
                  <div
                    className="prose prose-sm max-w-none text-sm leading-relaxed [&_a]:underline [&_ul]:list-disc [&_ul]:pl-5 [&_ol]:list-decimal [&_ol]:pl-5"
                    dangerouslySetInnerHTML={{ __html: sanitizeBlogHtml(s.description_html) }}
                  />
                </div>
              ) : s.description_text ? (
                <p className="whitespace-pre-line text-sm leading-relaxed">{s.description_text}</p>
              ) : null}

              {more.length > 0 && (
                <div className="flex flex-col gap-2">
                  <h3 className="text-base font-semibold">{t("liveSessions.moreDates", "More upcoming dates")}</h3>
                  <ul className="divide-y rounded-xl border">
                    {more.map((o) => (
                      <li key={o.schedule_id} className="flex items-center justify-between px-3 py-2 text-sm">
                        <span>{formatSessionDate(o.starts_at, s.timezone)}</span>
                        <span className="opacity-70">{formatSessionTime(o.starts_at, s.timezone)}</span>
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              <div className="sticky bottom-0 -mx-5 -mb-5 flex items-center justify-between gap-4 border-t bg-background/95 px-5 py-4 backdrop-blur sm:-mx-7 sm:-mb-7 sm:px-7">
                <div className="flex flex-col">
                  <span className="text-xs opacity-60">{t("liveSessions.price", "Price")}</span>
                  <span className={`text-xl font-bold ${priceCls}`}>
                    {s.is_paid ? formatSessionPrice(s) : t("liveSessions.free", "Free")}
                  </span>
                </div>
                {s.registration_url && (
                  <a
                    href={isPreviewMode ? undefined : s.registration_url}
                    onClick={isPreviewMode ? (e) => e.preventDefault() : undefined}
                    className={btn}
                  >
                    {cta}
                  </a>
                )}
              </div>
            </div>
          </>
        )}
      </DialogContent>
    </Dialog>
  );
};
