import { useTranslation } from "react-i18next";

import type { RosterPerson } from "@/lib/ai-class/protocol";

import { useNumbers } from "./use-numbers";

const MINUTE_MS = 60_000;
const REASONS = new Set(["screen", "face"]);

/** What an assistant is told of a learner who is quiet or away (and since when), and why. Null = active, or not known. */
export function useActiveness(serverNow: () => number): (person: RosterPerson) => { label: string; why: string } | null {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  return ({ here, act, why, since, n }) => {
    if (!here || (act !== "quiet" && act !== "away")) return null;
    const minutes = since ? Math.floor((serverNow() - since) / MINUTE_MS) : 0;
    return {
      label: act === "away" && minutes > 0 ? t("active.awayFor", { minutes: number(minutes) }) : t(`active.${act}`),
      // A newer server may give a reason this app has no words for.
      why: why === "missed" ? t("active.missed", { count: n ?? 2 }) : why && REASONS.has(why) ? t(`active.${why}`) : "",
    };
  };
}
