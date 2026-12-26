import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Broadcast, CalendarBlank } from "@phosphor-icons/react";
import { getInstituteId } from "@/constants/helper";
import { LiveSessionDetailDialog } from "@/components/common/live-session-detail/LiveSessionDetailDialog";
import {
  formatSessionPrice,
  formatSessionWhen,
  listCatalogueLiveSessions,
  type CatalogueLiveSession,
} from "@/services/live-session-catalogue";

const SessionCard = ({ session, onOpen }: { session: CatalogueLiveSession; onOpen: () => void }) => {
  const { t } = useTranslation("study");
  return (
    <button
      type="button"
      onClick={onOpen}
      data-dflt-card=""
      data-lift=""
      className="group flex w-full flex-col overflow-hidden rounded-xl border border-border bg-card text-start shadow-sm transition-shadow hover:shadow-md"
    >
      <div className="relative aspect-[16/8] w-full bg-muted">
        {session.image_url ? (
          <img src={session.image_url} alt="" loading="lazy" className="h-full w-full object-cover" />
        ) : (
          <span className="flex h-full w-full items-center justify-center text-muted-foreground">
            <Broadcast size={32} weight="duotone" />
          </span>
        )}
        <span className="absolute left-2 top-2 inline-flex items-center gap-1 rounded-full bg-red-600 px-2 py-0.5 text-3xs font-bold uppercase leading-normal tracking-wide text-white">
          <span className="size-1.5 rounded-full bg-white" />
          {t("catalog.liveSessions.badge", { defaultValue: "Live class" })}
        </span>
      </div>
      <div className="flex flex-1 flex-col gap-1 p-3">
        <h3 className="line-clamp-2 text-sm font-semibold leading-snug text-foreground">{session.title}</h3>
        <p className="flex items-center gap-1 text-xs text-muted-foreground">
          <CalendarBlank size={12} />
          {formatSessionWhen(session)}
        </p>
        <div className="mt-auto flex items-center justify-between pt-1.5">
          <span className="text-sm font-semibold text-foreground">
            {session.is_paid
              ? formatSessionPrice(session)
              : t("catalog.liveSessions.free", { defaultValue: "Free" })}
          </span>
          <span className="text-xs font-medium text-primary group-hover:underline">
            {t("catalog.liveSessions.viewDetails", { defaultValue: "View details" })}
          </span>
        </div>
      </div>
    </button>
  );
};

/**
 * Public live classes / webinars the admin ticked "Publish to Course Catalogue" for: small
 * cards; one opens its details (like a course's). Renders nothing while loading, on error,
 * or when there are none, so a catalogue without published sessions looks exactly as before.
 */
export const CatalogueLiveSessions = () => {
  const { t } = useTranslation("study");
  const [openId, setOpenId] = useState<string | null>(null);
  const { data: instituteId } = useQuery({ queryKey: ["catalogue-institute-id"], queryFn: getInstituteId, staleTime: Infinity });
  const { data } = useQuery({
    queryKey: ["catalogue-live-sessions", instituteId],
    queryFn: () => listCatalogueLiveSessions(instituteId!, { limit: 12 }),
    enabled: !!instituteId,
    staleTime: 60_000,
    retry: false,
  });

  if (!data || data.length === 0) return null;

  return (
    <section className="px-4 pb-2 pt-6 sm:px-6">
      <h2 className="mb-3 text-title font-semibold text-foreground">
        {t("catalog.liveSessions.title", { defaultValue: "Live classes & webinars" })}
      </h2>
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4">
        {data.map((s) => (
          <SessionCard key={s.schedule_id} session={s} onOpen={() => setOpenId(s.session_id)} />
        ))}
      </div>
      <LiveSessionDetailDialog
        instituteId={instituteId ?? undefined}
        sessionId={openId}
        onClose={() => setOpenId(null)}
        variant="app"
      />
    </section>
  );
};
