import { useEffect } from "react";
import { useTranslation } from "react-i18next";
import { Cards } from "@phosphor-icons/react";
import type { CardEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";

/**
 * A slide the board has no player for (an assignment, a test, a code slide…):
 * a card with its title, so the learner knows what the teacher pointed at.
 * No link: the board does not know where that slide sits in the learner's
 * own course, or whether they may open it.
 */
export function CardEmbed({ id, data, runtime }: { id: string; data: CardEmbedData; runtime: BoardRuntime }) {
  const { t } = useTranslation("classBoard");
  useEffect(() => {
    runtime.publish(id, { ready: true, failed: false });
  }, [id, runtime]);
  return (
    <div className="flex size-full items-center gap-4 overflow-hidden rounded-lg border border-neutral-300 bg-neutral-50 p-4">
      <span className="flex size-14 shrink-0 items-center justify-center rounded-lg bg-primary-100 text-primary-500">
        <Cards size={32} aria-hidden />
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-1">
        <span className="text-caption font-semibold uppercase text-neutral-500">{t("sections.kind.card")}</span>
        <span className="line-clamp-2 break-words text-subtitle font-semibold text-neutral-700">
          {data.title || t("sections.kind.card")}
        </span>
        <span className="text-caption text-neutral-500">{t("embed.cardHint")}</span>
      </span>
    </div>
  );
}
