import { useState } from "react";
import { CaretDown, CaretUp, ChalkboardTeacher, Question } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import type { AiClassController } from "@/lib/ai-class/controller";
import type { OutlineStep } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { lessonTopics } from "./lesson-topics";
import { PanelButton } from "./PanelButton";
import { useNumbers } from "./use-numbers";

type Place = [topic: number, step: number | null];

interface LessonStepsProps {
  controller: AiClassController;
  lobby: boolean;
  /** When given, a step is only chosen here; what happens then is the caller's. */
  onPick?(topic: number, step?: number): void;
}

/**
 * The lesson topic by topic, each with its steps: what is done, and where the
 * AI teacher is or was. Where she leads, any of them can be the next one; where
 * a person leads, she can be called to explain a step or to ask its question.
 */
export const LessonSteps: React.FC<LessonStepsProps> = ({ controller, lobby, onPick }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { assist, state } = controller;
  const topics = lessonTopics(controller);
  const { desk } = state;
  const calls = state.led && !onPick;
  const over = state.phase === "ended";
  const busy = over || state.call !== null || (assist.floor === "none" && state.speaker !== null);
  const sent: Place | null = desk?.going_to_step ?? (typeof desk?.going_to === "number" ? [desk.going_to, null] : null);
  const at: Place | null = lobby || sent ? null : (desk?.at ?? (typeof desk?.topic_index === "number" && !state.led ? [desk.topic_index, null] : null));
  const teaching = state.speaker === null && !state.paused && (!state.led || state.call?.on === true);
  const [opened, setOpened] = useState<Record<number, boolean>>({});
  const openTopic = (sent ?? at)?.[0] ?? 0;
  if (topics.length === 0) return null;

  const here = t(teaching ? "assist.outline.now" : "assist.outline.wasHere");
  const go = (topic: number, step?: number) => (onPick ? onPick(topic, step) : assist.goTo(topic, step));

  const stepRow = (ti: number, step: OutlineStep, place: number) => {
    const chosen = sent?.[0] === ti && sent[1] === step.i;
    const current = at?.[0] === ti && at[1] === step.i;
    const title = step.title || t("assist.outline.step", { number: number(place + 1) });
    const status = chosen ? t("assist.outline.next") : current ? here : step.done ? t("assist.outline.done") : null;
    return (
      <li
        key={step.i}
        aria-current={current ? "step" : undefined}
        className={cn("flex flex-wrap items-center gap-2 rounded-xl p-2", chosen ? "bg-warning-50" : current ? "bg-primary-50" : "bg-muted")}
      >
        <div className="min-w-24 flex-1">
          <p className="break-words text-body text-foreground">{title}</p>
          {status && <p className="text-caption text-muted-foreground">{status}</p>}
        </div>
        {calls ? (
          <div className="flex flex-wrap gap-2">
            <PanelButton
              type="button" buttonType="secondary" scale="small" disable={busy || lobby}
              aria-label={t("assist.outline.explainName", { title })}
              onClick={() => assist.call("step", ti, step.i)} className="min-h-11 min-w-0 gap-1"
            >
              <ChalkboardTeacher size={16} />
              {t("assist.outline.explain")}
            </PanelButton>
            {step.quiz && (
              <PanelButton
                type="button" buttonType="secondary" scale="small" disable={busy || lobby}
                aria-label={t("assist.outline.quizName", { title })}
                onClick={() => assist.call("quiz", ti, step.i)} className="min-h-11 min-w-0 gap-1"
              >
                <Question size={16} />
                {t("assist.outline.quiz")}
              </PanelButton>
            )}
          </div>
        ) : (
          (!chosen || onPick) && (
            <PanelButton
              type="button" buttonType="secondary" scale="small" disable={over}
              aria-label={t("assist.outline.fromHereName", { title })}
              onClick={() => go(ti, step.i)} className="min-h-11 shrink-0"
            >
              {t("assist.outline.fromHere")}
            </PanelButton>
          )
        )}
      </li>
    );
  };

  return (
    <div className="flex flex-col gap-2">
      <p className="text-caption text-muted-foreground">
        {t(onPick ? "assist.outline.pickHint" : calls ? "assist.outline.callHint" : "assist.outline.hint")}
      </p>
      <ol className="flex flex-col gap-1">
        {topics.map((topic, i) => {
          const stepped = topic.steps.length > 0;
          const given = topic.steps.filter((s) => s.done).length;
          const chosen = sent?.[0] === i && (!stepped || sent[1] === null);
          const current = at?.[0] === i;
          const done = stepped ? given === topic.steps.length : at !== null && i < at[0];
          const status = chosen
            ? t("assist.outline.next")
            : current
              ? here
              : done
                ? t("assist.outline.done")
                : given > 0
                  ? t("assist.outline.someDone", { done: number(given), total: number(topic.steps.length) })
                  : null;
          const open = stepped && (opened[i] ?? i === openTopic);
          const title = topic.title || t("assist.outline.untitled", { number: number(i + 1) });
          return (
            // A lesson's topics have no ids here and never move: their place is their key.
            <li key={i} className={cn("flex flex-col gap-2 rounded-xl border border-border p-2", chosen ? "bg-warning-50" : current && !stepped ? "bg-primary-50" : "bg-card")}>
              <div className="flex items-center gap-2">
                <span className="w-5 shrink-0 text-center text-caption text-muted-foreground">{number(i + 1)}</span>
                <div className="min-w-0 flex-1">
                  <p className="break-words text-body text-foreground">{title}</p>
                  {status && <p className="text-caption text-muted-foreground">{status}</p>}
                </div>
                {!stepped && !chosen && (
                  <PanelButton
                    type="button" buttonType="secondary" scale="small" disable={over} onClick={() => go(i)} className="min-h-11 shrink-0"
                  >
                    {t(current ? "assist.outline.again" : "assist.outline.go")}
                  </PanelButton>
                )}
                {stepped && (
                  <PanelButton
                    type="button" buttonType="secondary" layoutVariant="icon" scale="small" aria-expanded={open}
                    aria-label={t(open ? "assist.outline.hide" : "assist.outline.show", { title })}
                    onClick={() => setOpened((was) => ({ ...was, [i]: !open }))} className="size-11 shrink-0"
                  >
                    {open ? <CaretUp size={16} /> : <CaretDown size={16} />}
                  </PanelButton>
                )}
              </div>
              {open && (
                <>
                  <ol className="flex flex-col gap-1">{topic.steps.map((step, place) => stepRow(i, step, place))}</ol>
                  {calls && topic.steps.length > 1 && (
                    <PanelButton
                      type="button" buttonType="secondary" scale="small" disable={busy || lobby}
                      aria-label={t("assist.outline.wholeName", { title })}
                      onClick={() => assist.call("topic", i)} className="min-h-11 w-full"
                    >
                      {t("assist.outline.whole")}
                    </PanelButton>
                  )}
                </>
              )}
            </li>
          );
        })}
      </ol>
    </div>
  );
};
