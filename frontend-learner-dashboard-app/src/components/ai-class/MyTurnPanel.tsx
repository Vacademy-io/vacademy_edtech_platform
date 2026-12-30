import { useState } from "react";
import { CheckCircle, CircleNotch, Microphone, PaperPlaneRight, Stop } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { Textarea } from "@/components/ui/textarea";
import type { MyTurn } from "@/lib/ai-class/class-state";
import type { AiClassController } from "@/lib/ai-class/controller";
import { MAX_DOUBT_CHARS } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { CountdownRing } from "./CountdownRing";
import { PanelButton } from "./PanelButton";
import { SpeechProblem, VoiceLevel } from "./SpeakButton";
import { MAX_SPEECH_SECONDS, speechSupported, useSpokenText } from "./use-spoken-text";
import { useServerClock } from "./use-server-clock";

/** Turning speech into text takes a moment: the recording ends this much before the turn does. */
const TEXT_TAKES_MS = 3_000;

interface MyTurnPanelProps {
  controller: AiClassController;
  turn: MyTurn;
  teacherName: string;
  /** There is little height (a phone held sideways, in a meeting): side by side, so that the button is in view. */
  flat?: boolean;
}

/** This learner has the floor: say the question (or type it) before the time is over. */
export const MyTurnPanel: React.FC<MyTurnPanelProps> = ({ controller, turn, teacherName, flat }) => {
  const { t } = useTranslation("aiClass");
  const [typing, setTyping] = useState(() => !speechSupported() || !controller.voiceLeft);
  const [text, setText] = useState("");
  const now = useServerClock(controller.serverNow, 200, !turn.said);
  const msLeft = Math.max(0, turn.endsAtMs - now);
  const speech = useSpokenText({
    transcribe: controller.transcribe,
    onText: controller.sayOnFloor,
    maxSeconds: Math.min(MAX_SPEECH_SECONDS, Math.max(2, (msLeft - TEXT_TAKES_MS) / 1000)),
  });
  const { status } = speech;
  // No voice answers left (said so just now, or earlier in this class): typing is the way.
  const showTyping = typing || speech.problem !== null || !controller.voiceLeft;
  const speak = cn("gap-3 rounded-full px-6 [&_svg]:size-6", flat ? "min-h-12" : "min-h-16 sm:min-w-60 sm:px-8");

  if (turn.said) {
    return (
      <section role="status" className="mx-auto flex max-w-xl flex-col items-center gap-3 text-center motion-safe:animate-in motion-safe:zoom-in-95">
        <CheckCircle size={56} weight="fill" className="text-success-600" />
        <h2 className="text-h2 text-foreground">{t("floor.sent", { name: teacherName })}</h2>
      </section>
    );
  }
  if (msLeft <= 0 && status !== "reading") {
    return (
      <section role="status" className="mx-auto flex max-w-xl flex-col items-center text-center">
        <h2 className="text-h3 text-foreground">{t("floor.timeUp")}</h2>
      </section>
    );
  }

  return (
    <section
      aria-label={t("floor.mine")}
      className={cn(
        "mx-auto flex w-full items-center rounded-2xl border-2 border-primary-500 bg-card shadow-md motion-safe:animate-in motion-safe:zoom-in-95 motion-safe:duration-300",
        flat ? "max-w-3xl gap-3 p-3" : "max-w-xl flex-col gap-6 p-4 text-center sm:p-6",
      )}
    >
      <CountdownRing msLeft={msLeft} totalMs={turn.seconds * 1000} small={flat} />
      <div className={cn("flex flex-col", flat ? "min-w-0 flex-1" : "gap-2")}>
        <h2 className={cn("text-balance text-foreground", flat ? "text-subtitle font-semibold" : "text-h2 sm:text-h1")}>{t("floor.mine")}</h2>
        <p className={cn("text-muted-foreground", flat ? "text-caption" : "text-body")}>{t("floor.mineBody")}</p>
      </div>

      {showTyping ? (
        <form
          className={cn("flex flex-col text-start", flat ? "min-w-0 flex-1 gap-2" : "w-full gap-3")}
          onSubmit={(e) => {
            e.preventDefault();
            controller.sayOnFloor(text);
          }}
        >
          <SpeechProblem speech={speech} />
          <Textarea
            autoFocus
            aria-label={t("doubts.placeholder")}
            placeholder={t("doubts.placeholder")}
            value={text}
            maxLength={MAX_DOUBT_CHARS}
            onChange={(e) => setText(e.target.value)}
            rows={flat ? 1 : undefined}
            className={cn("rounded-xl text-subtitle text-foreground md:text-subtitle", flat ? "min-h-11" : "min-h-20")}
          />
          <PanelButton type="submit" scale="large" disable={!text.trim()} className="min-h-12 w-full gap-2">
            <PaperPlaneRight size={18} weight="fill" />
            {t("question.send")}
          </PanelButton>
        </form>
      ) : (
        <div className={cn("flex flex-col items-center", flat ? "shrink-0" : "gap-4")}>
          {status === "recording" ? (
            <PanelButton type="button" scale="large" onClick={speech.stop} className={speak}>
              <Stop size={26} weight="fill" />
              {t("floor.stop")}
            </PanelButton>
          ) : (
            <PanelButton
              type="button"
              scale="large"
              disable={status !== "idle"}
              onClick={() => void speech.start()}
              className={speak}
            >
              {status === "idle" ? <Microphone size={26} weight="fill" /> : <CircleNotch size={26} className="animate-spin" />}
              {t(status === "reading" ? "speech.reading" : status === "starting" ? "speech.starting" : "floor.start")}
            </PanelButton>
          )}
          <span className={cn("flex h-6 items-center", status !== "recording" && "invisible")}>
            <VoiceLevel level={speech.level} />
          </span>
          {status === "idle" && (
            <PanelButton type="button" buttonType="text" className="min-h-11" onClick={() => setTyping(true)}>
              {t("floor.typeInstead")}
            </PanelButton>
          )}
        </div>
      )}
    </section>
  );
};
