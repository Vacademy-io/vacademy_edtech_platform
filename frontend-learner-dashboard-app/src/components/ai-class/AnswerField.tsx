import { useContext, useEffect, useRef, useState } from "react";
import { PaperPlaneRight, PlusMinus } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyInput } from "@/components/design-system/input";
import { Textarea } from "@/components/ui/textarea";
import { MAX_ANSWER_CHARS } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { PanelButton } from "./PanelButton";
import { SpeakButton, SpeechProblem } from "./SpeakButton";
import { TypedAnswersContext } from "./typed-answers";
import { useSpokenText } from "./use-spoken-text";

interface AnswerFieldProps {
  kind: "numeric" | "open";
  /** The answer can be sent now. */
  ready: boolean;
  onSend(text: string, spoken: boolean): void;
  transcribe(recording: Blob): Promise<string>;
  /** The microphone can be offered (see `canSpeak`). */
  voice: boolean;
  /** There is little height. */
  flat?: boolean;
  /** The question it answers, as it was asked this time: what is typed for it is kept where the screen comes and goes. */
  about?: string;
}

/** The typed answer: a number, or a few words that can also be spoken. */
export const AnswerField: React.FC<AnswerFieldProps> = ({ kind, ready, onSend, transcribe, voice, flat, about }) => {
  const { t } = useTranslation("aiClass");
  const held = useContext(TypedAnswersContext);
  const [text, setText] = useState(() => (about !== undefined && held?.of(about)?.text) || "");
  const [spoken, setSpoken] = useState(() => (about !== undefined && held?.of(about)?.spoken) || false);
  const formRef = useRef<HTMLFormElement>(null);
  const speech = useSpokenText({
    transcribe,
    onText: (said) => {
      setText((typed) => `${typed.trim()} ${said}`.trim().slice(0, MAX_ANSWER_CHARS));
      setSpoken(true);
    },
  });

  // Seconds count here: the field is ready to type in, unless they are busy elsewhere (writing a doubt).
  useEffect(() => {
    const busy = document.activeElement && document.activeElement !== document.body;
    if (busy) return;
    const field = formRef.current?.querySelector<HTMLInputElement | HTMLTextAreaElement>("input, textarea");
    field?.focus({ preventScroll: true });
    // What was typed before the screen changed is gone on with: not written in front of.
    if (!field?.value) return;
    try {
      field.setSelectionRange(field.value.length, field.value.length);
    } catch {
      // A field of a kind that has no caret to place refuses: what was typed is in it all the same.
    }
  }, []);

  useEffect(() => {
    if (about !== undefined) held?.keep(about, text ? { text, spoken } : null);
  }, [held, about, text, spoken]);

  const send = () => {
    if (!ready || !text.trim()) return;
    // Sent, it is not half an answer any more: a field that comes again for it (it was refused) is empty, as on one screen.
    if (about !== undefined) held?.keep(about, null);
    onSend(text, spoken);
  };
  const submit = (
    <PanelButton type="submit" scale="large" disable={!ready || !text.trim()} className="min-h-12 min-w-28 gap-2">
      <PaperPlaneRight size={18} weight="fill" />
      {t("question.send")}
    </PanelButton>
  );

  return (
    <form
      ref={formRef}
      className={cn("flex flex-col", flat ? "gap-2" : "gap-3")}
      onSubmit={(e) => {
        e.preventDefault();
        send();
      }}
    >
      {kind === "numeric" ? (
        <div className="flex flex-wrap items-center gap-2">
          <div className="min-w-28 flex-1">
            <MyInput
              inputType="text"
              inputMode="decimal"
              autoComplete="off"
              enterKeyHint="send"
              maxLength={24}
              aria-label={t("question.numberLabel")}
              inputPlaceholder={t("question.numberLabel")}
              input={text}
              onChangeFunction={(e) => setText(e.target.value)}
              disabled={!ready}
              className="h-12 rounded-xl bg-card text-h3 font-semibold tabular-nums text-foreground"
            />
          </div>
          {/* A phone's number pad has no minus sign. */}
          <PanelButton
            type="button"
            buttonType="secondary"
            layoutVariant="icon"
            className="size-12 shrink-0"
            disable={!ready}
            aria-label={t("question.changeSign")}
            title={t("question.changeSign")}
            onClick={() => setText((n) => (n.startsWith("-") ? n.slice(1) : `-${n}`))}
          >
            <PlusMinus size={20} />
          </PanelButton>
          {submit}
        </div>
      ) : (
        <>
          <Textarea
            aria-label={t("question.textLabel")}
            placeholder={t("question.textLabel")}
            value={text}
            maxLength={MAX_ANSWER_CHARS}
            enterKeyHint="send"
            disabled={!ready}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => {
              // There are only seconds to answer: Enter sends.
              if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault();
                send();
              }
            }}
            rows={flat ? 1 : undefined}
            className={cn("rounded-xl bg-card text-subtitle text-foreground md:text-subtitle", flat ? "min-h-11" : "min-h-24")}
          />
          <SpeechProblem speech={speech} />
          <div className="flex flex-wrap items-center justify-between gap-2">
            {voice ? <SpeakButton speech={speech} disabled={!ready} className="min-h-12" /> : <span />}
            {spoken && speech.status === "idle" && (
              <p className="order-last w-full text-caption text-muted-foreground sm:order-none sm:w-auto sm:flex-1">
                {t("speech.checkText")}
              </p>
            )}
            {submit}
          </div>
        </>
      )}
    </form>
  );
};
