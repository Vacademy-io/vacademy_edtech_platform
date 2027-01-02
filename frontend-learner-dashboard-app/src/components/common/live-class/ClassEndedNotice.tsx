import { CalendarX } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";
import { cn } from "@/lib/utils";

/** Public class pages: the link has no class date left to open. */
export function ClassEndedNotice({ className }: { className?: string }) {
  const { t } = useTranslation("liveClassGuest");
  return (
    <div
      role="status"
      className={cn(
        "flex w-full flex-col items-center gap-3 rounded-2xl border border-border bg-card p-6 text-center shadow-sm",
        className
      )}
    >
      <CalendarX size={40} className="text-primary-500" aria-hidden />
      <h2 className="text-subtitle font-semibold text-foreground">
        {t("classEnded.title")}
      </h2>
      <p className="text-body text-muted-foreground">
        {t("classEnded.description")}
      </p>
    </div>
  );
}

/** The same notice filling a page of its own. */
export function ClassEndedPage() {
  return (
    <div className="flex min-h-screen w-screen items-center justify-center bg-primary-50 p-4">
      <ClassEndedNotice className="max-w-reg-420" />
    </div>
  );
}
