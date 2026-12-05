import { useTranslation } from "react-i18next";
import { LinkBreak, SpinnerGap } from "@phosphor-icons/react";

/** In place of a placed item the learner cannot load. Quiet: the rest of the board is unaffected. */
export function UnavailableCard({ title }: { title?: string }) {
  const { t } = useTranslation("classBoard");
  return (
    <div className="flex size-full flex-col items-center justify-center gap-2 border border-neutral-200 bg-neutral-100 p-4 text-center text-neutral-500">
      <LinkBreak size={28} />
      <p className="text-body font-medium text-neutral-600">{t("embed.unavailable")}</p>
      {title ? <p className="max-w-full truncate text-caption">{title}</p> : null}
    </div>
  );
}

export function EmbedLoading() {
  const { t } = useTranslation("classBoard");
  return (
    <div
      className="flex size-full items-center justify-center bg-neutral-900 text-neutral-400"
      role="status"
      aria-label={t("embed.loading")}
    >
      <SpinnerGap size={28} className="animate-spin" />
    </div>
  );
}
