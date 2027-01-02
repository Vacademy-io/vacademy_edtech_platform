import { useTranslation } from "react-i18next";

import type { AiClassController } from "@/lib/ai-class/controller";

import { HURRY_MS } from "./CountdownRing";
import { stageMoment } from "./moment";
import { useNumbers } from "./use-numbers";
import { useServerClock } from "./use-server-clock";

/** The moments of a question, said politely to a screen reader: opened, almost over, locked in, the result. */
export const ClassAnnouncer: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { state, serverNow } = controller;
  const { question, reveal, you } = state;
  const now = useServerClock(serverNow, 500, question !== null);
  const moment = stageMoment(state);
  let text = "";
  if (moment === "question" && question) {
    const { round, answer, closed } = question;
    if (answer.status === "locked") text = t("question.locked");
    else if (closed) text = t("question.timeUp");
    else if (round.closes_at_ms - now <= HURRY_MS) text = t("announce.hurry");
    else text = t("announce.question", { prompt: round.prompt, count: round.seconds });
  } else if (moment === "thanks") {
    text = t("thanks");
  } else if (moment === "reveal" && reveal) {
    const { result, body } = reveal;
    text = [
      result && (!result.answered ? t("reveal.none") : result.correct ? t("reveal.right") : result.correct === false ? t("reveal.wrong") : t("reveal.noted")),
      result && result.gained > 0 && t("reveal.gained", { points: number(result.gained) }),
      body.correct_text && `${t("reveal.correct")}: ${body.correct_text}`,
      result?.hint,
    ].filter(Boolean).join(". ");
  } else if (moment === "leaderboard" && you && you.rank !== null) {
    text = t("scores.yourRank", { rank: number(you.rank), of: number(you.of) });
  } else if (moment === "my_turn") {
    text = t("floor.mine");
  }
  return (
    <p aria-live="polite" className="sr-only">
      {text}
    </p>
  );
};
