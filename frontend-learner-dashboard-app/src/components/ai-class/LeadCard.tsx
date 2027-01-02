import { ChatCircleDots, ChalkboardTeacher, FastForward, Stop } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { Switch } from "@/components/ui/switch";
import type { AiClassController } from "@/lib/ai-class/controller";

import { PanelButton } from "./PanelButton";

/** In a class a person leads: what the AI teacher is doing for them, and what she can be called for besides the steps of the lesson. */
export const LeadCard: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { assist, state } = controller;
  const { call, desk } = state;
  if (call) {
    const doing = {
      step: t("assist.lead.step", { title: call.title }),
      topic: t("assist.lead.topic", { title: call.title }),
      quiz: t("assist.lead.quiz", { title: call.title }),
      questions: t("assist.lead.questions"),
      rest: t("assist.lead.rest"),
      say: t("assist.lead.step", { title: call.title }),
    }[call.what];
    return (
      <div className="flex flex-col gap-3 rounded-xl border border-primary-200 bg-primary-50 p-3">
        <p role="status" className="flex items-start gap-2 text-body font-semibold text-foreground">
          <ChalkboardTeacher size={20} className="mt-0.5 shrink-0" aria-hidden="true" />
          <span className="min-w-0 break-words">{call.on ? doing : t(assist.floor === "mine" || controller.meeting ? "assist.lead.readyLive" : "assist.lead.ready")}</span>
        </p>
        <PanelButton type="button" scale="large" onClick={assist.stopCall} className="min-h-12 w-full gap-2">
          <Stop size={18} weight="fill" />
          {t(call.on ? "assist.lead.stop" : "assist.lead.cancel")}
        </PanelButton>
        {call.what !== "rest" && !controller.meeting && (
          <label className="flex min-h-11 items-center justify-between gap-3 text-body text-foreground">
            {t("assist.lead.back")}
            <Switch checked={assist.comesBack} onCheckedChange={assist.setComesBack} />
          </label>
        )}
      </div>
    );
  }
  // Nothing was prepared for it: there are no steps to call her for.
  const bare = controller.details?.bare === true;
  const busy = state.phase === "ended" || (assist.floor === "none" && state.speaker !== null);
  // Beside a class a person teaches in a meeting she gives it back at the lesson's end. A class that was set up as hers
  // ends there, also in a meeting, and so does any class on her own screen.
  const stays = Boolean(controller.meeting) && controller.details?.led === true;
  return (
    <div className="flex flex-col gap-2">
      <p className="text-caption text-muted-foreground">{t(bare ? "meet.idle" : "assist.lead.idle")}</p>
      <PanelButton
        type="button" buttonType="secondary" disable={busy || desk?.can_answer !== true}
        onClick={() => assist.call("questions")} className="min-h-11 w-full gap-2"
      >
        <ChatCircleDots size={18} />
        {t("assist.lead.askQuestions")}
      </PanelButton>
      {desk?.can_answer !== true && <p className="text-caption text-muted-foreground">{t("assist.lead.noQuestions")}</p>}
      {!bare && (
        <>
          <PanelButton
            type="button" buttonType="secondary" disable={busy || desk?.more_to_teach !== true}
            onClick={() => assist.call("rest")} className="min-h-11 w-full gap-2"
          >
            <FastForward size={18} />
            {t("assist.lead.askRest")}
          </PanelButton>
          <p className="text-caption text-muted-foreground">
            {t(!stays ? "assist.lead.restHint" : desk?.more_to_teach === false ? "assist.lead.restDone" : "assist.lead.restHintMeeting")}
          </p>
        </>
      )}
    </div>
  );
};
