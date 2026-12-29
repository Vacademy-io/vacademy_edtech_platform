import { Check, ChalkboardTeacher, Question, X } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { Switch } from "@/components/ui/switch";
import type { AiClassController } from "@/lib/ai-class/controller";
import type { Suggestion } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

/** There is something to show: this device can listen, or suggestions are here already. */
export const hasSuggestions = ({ assist, state }: AiClassController): boolean =>
  state.phase !== "lobby" && state.phase !== "ended" && (assist.suggest.available || assist.suggest.problem !== null || state.suggestions.length > 0);

const Quiz: React.FC<{ item: Extract<Suggestion, { kind: "quiz" }> }> = ({ item }) => {
  const { t } = useTranslation("aiClass");
  return (
    <>
      <p className="break-words text-body font-semibold text-foreground">{item.prompt}</p>
      <ul className="flex flex-col gap-1">
        {item.options.map((option, place) => {
          const right = place === item.correct;
          return (
            <li key={option} className={cn("flex items-start gap-2 text-body text-foreground", right && "font-semibold")}>
              <span className="w-4 shrink-0 pt-0.5">{right && <Check size={16} weight="bold" role="img" aria-label={t("assist.suggest.right")} className="text-success-600" />}</span>
              <span className="min-w-0 break-words">{option}</span>
            </li>
          );
        })}
      </ul>
    </>
  );
};

const Card: React.FC<{ controller: AiClassController; item: Suggestion }> = ({ controller, item }) => {
  const { t } = useTranslation("aiClass");
  const { assist, state } = controller;
  const quiz = item.kind === "quiz";
  // Only a class a person leads can call her for one thing, and one at a time.
  const busy = (assist.floor === "none" && state.speaker !== null) || (!quiz && (!state.led || state.call !== null));
  return (
    <li className="flex flex-col gap-2 rounded-xl border border-border bg-card p-3">
      <div className="flex items-center gap-2">
        <p className="flex min-w-0 flex-1 items-center gap-2 text-caption text-muted-foreground">
          {quiz ? <Question size={16} className="shrink-0" aria-hidden="true" /> : <ChalkboardTeacher size={16} className="shrink-0" aria-hidden="true" />}
          {t(quiz ? "assist.suggest.quiz" : item.kind === "say" ? "assist.suggest.say" : "assist.suggest.step")}
        </p>
        <MyButton
          type="button" buttonType="text" scale="small" aria-label={t("assist.suggest.drop")}
          onClick={() => assist.dropSuggestion(item.id)} className="min-h-11 min-w-11 shrink-0 px-0"
        >
          <X size={16} />
        </MyButton>
      </div>
      {item.kind === "quiz" ? <Quiz item={item} /> : <p className="break-words text-body font-semibold text-foreground">{item.title}</p>}
      {item.kind === "say" && <p className="break-words text-body text-foreground">{item.say}</p>}
      {item.kind === "say" && item.board.length > 0 && (
        <div className="rounded-lg bg-muted px-3 py-2">
          <p className="text-caption text-muted-foreground">{t("assist.suggest.board")}</p>
          <ul className="break-words text-body text-foreground">
            {item.board.map((row, place) => (
              <li key={place}>{row}</li>
            ))}
          </ul>
        </div>
      )}
      <MyButton type="button" buttonType="secondary" disable={busy} onClick={() => assist.pickSuggestion(item.id)} className="min-h-11 w-full gap-2">
        {t(quiz ? "assist.suggest.ask" : "assist.suggest.explain")}
      </MyButton>
    </li>
  );
};

/**
 * What the class could be given next, from what this person has been saying.
 * Seen by them alone; a suggestion reaches the class only when they pick it.
 */
export const Suggestions: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { assist, state } = controller;
  const { suggest } = assist;
  const { meeting } = controller;
  // In a meeting she listens to the microphone that is on there.
  const hears = meeting ? meeting.mic && (state.led || assist.floor === "mine") : assist.floor === "mine";
  return (
    <div className="flex flex-col gap-2">
      {suggest.available && (
        <label className="flex min-h-11 items-center justify-between gap-3 text-body text-foreground">
          {t("assist.suggest.switch")}
          <Switch checked={suggest.on} onCheckedChange={assist.setSuggest} />
        </label>
      )}
      {suggest.problem ? (
        <p role="alert" className="text-caption text-foreground">{t(suggest.problem === "failing" ? "assist.suggest.failing" : "assist.suggest.unavailable")}</p>
      ) : (
        <p role="status" className="text-caption text-muted-foreground">
          {t(!suggest.on ? (meeting ? "meet.listenHint" : "assist.suggest.hint") : hears ? "assist.suggest.listening" : meeting ? "meet.listenWaits" : "assist.suggest.waiting")}
        </p>
      )}
      {state.suggestions.length > 0 && (
        <ul className="flex flex-col gap-2">
          {state.suggestions.map((item) => (
            <Card key={item.id} controller={controller} item={item} />
          ))}
        </ul>
      )}
    </div>
  );
};
