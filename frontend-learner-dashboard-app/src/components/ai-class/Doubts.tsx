import { useState } from "react";
import { ArrowFatUp, ChatCircleDots, Microphone, PaperPlaneRight, SpeakerHigh } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { Textarea } from "@/components/ui/textarea";
import { doubtsLeft, type DoubtAnswer } from "@/lib/ai-class/class-state";
import { canSpeak, inView, type AiClassController } from "@/lib/ai-class/controller";
import { MAX_DOUBT_CHARS, type DoubtItem } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { waitingDoubts } from "./moment";
import { OwnQuestions, PrivateReplies, SHOW_LEFT_FROM, useSeen, type Follow, type LookAt, type PrivateDraft } from "./OwnQuestions";
import { PanelButton } from "./PanelButton";
import { SpeakButton, SpeechProblem } from "./SpeakButton";
import { NO_DRAFT, type DoubtDraft } from "./use-doubt-draft";
import { useKeepPlace } from "./use-keep-place";
import { useNumbers } from "./use-numbers";
import { useSpokenText } from "./use-spoken-text";

/** The question they sent did not arrive. */
const NotTaken: React.FC<{ controller: AiClassController; onAsk(): void }> = ({ controller, onAsk }) => {
  const { t } = useTranslation("aiClass");
  const { outgoing } = controller.state.doubts;
  const ref = outgoing?.ref ?? "";
  const line = useSeen<HTMLDivElement>(outgoing?.seen !== true && inView(controller), () => controller.readAnswer(ref));
  return (
    <div ref={line} role="alert" className="flex flex-wrap items-center gap-x-2 text-body text-foreground">
      {t("doubts.notTaken")}
      <PanelButton
        type="button"
        buttonType="text"
        className="min-h-11 min-w-0 px-1"
        onClick={() => {
          onAsk();
          controller.tryAgain(ref);
        }}
      >
        {t("retry")}
      </PanelButton>
    </div>
  );
};

const Composer: React.FC<{
  controller: AiClassController;
  teacherName: string;
  draft: DoubtDraft;
  setDraft: React.Dispatch<React.SetStateAction<DoubtDraft>>;
  /** A question goes to the teacher. */
  onAsk(): void;
}> = ({ controller, teacherName, draft, setDraft, onAsk }) => {
  const { t } = useTranslation("aiClass");
  const { outgoing } = controller.state.doubts;
  const speech = useSpokenText({
    transcribe: controller.transcribe,
    onText: (said) =>
      setDraft((d) => ({ text: `${d.text.trim()} ${said}`.trim().slice(0, MAX_DOUBT_CHARS), spoken: true })),
  });
  const full = doubtsLeft(controller.state) === 0;
  const left = MAX_DOUBT_CHARS - draft.text.length;
  if (full) return <p className="rounded-xl bg-muted px-3 py-2 text-body text-foreground">{t("doubts.limit")}</p>;

  const send = () => {
    if (!draft.text.trim() || outgoing?.status === "sending") return;
    onAsk();
    controller.askDoubt(draft.text, draft.spoken);
    setDraft(NO_DRAFT);
  };
  return (
    <form
      className="flex flex-col gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        send();
      }}
    >
      <Textarea
        aria-label={t("doubts.title")}
        placeholder={t("doubts.placeholder")}
        value={draft.text}
        maxLength={MAX_DOUBT_CHARS}
        onChange={(e) => setDraft((d) => ({ ...d, text: e.target.value, spoken: e.target.value ? d.spoken : false }))}
        onKeyDown={(e) => {
          if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
            e.preventDefault();
            send();
          }
        }}
        className="min-h-16 resize-none rounded-xl text-foreground"
      />
      {left <= SHOW_LEFT_FROM && <p className="text-caption text-muted-foreground">{t("doubts.charsLeft", { count: left })}</p>}
      <SpeechProblem speech={speech} />
      <div className="flex flex-wrap items-center justify-between gap-2">
        {/* Kept in the row when there is no microphone to offer, so "Ask" stays where it was. */}
        {canSpeak(controller) ? <SpeakButton speech={speech} /> : <span />}
        <PanelButton type="submit" disable={!draft.text.trim() || outgoing?.status === "sending"} className="min-h-11 min-w-24 gap-2">
          <PaperPlaneRight size={16} weight="fill" />
          {t("doubts.send")}
        </PanelButton>
      </div>
      {outgoing && !draft.text && outgoing.status !== "not_taken" && (
        <p role="status" className="text-caption text-muted-foreground">
          {outgoing.status === "refused" ? t(`doubts.refused.${outgoing.why ?? "full"}`) : t(`doubts.${outgoing.status}`)}
        </p>
      )}
      {outgoing?.status === "not_taken" && !draft.text && <NotTaken controller={controller} onAsk={onAsk} />}
      {controller.state.written && <p className="text-caption text-muted-foreground">{t("doubts.written", { name: teacherName })}</p>}
    </form>
  );
};

/** One open doubt, with one tap to vote for it. */
export const DoubtRow: React.FC<{ controller: AiClassController; item: DoubtItem; large?: boolean }> = ({ controller, item, large }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { doubts, staff } = controller.state;
  const mine = doubts.mine.includes(item.id);
  const voted = doubts.voted.includes(item.id);
  const canVote = !mine && !voted && !staff;
  return (
    <li className={cn("flex items-start gap-3 rounded-xl border border-border bg-card p-3", large && "rounded-2xl p-4")}>
      <div className="min-w-0 flex-1">
        <p className={cn("break-words text-foreground", large ? "text-title" : "text-body")}>{item.text}</p>
        <p className="mt-1 flex items-center gap-1 text-caption text-muted-foreground">
          {item.spoken && <Microphone size={12} weight="fill" aria-hidden="true" />}
          {mine ? t("doubts.byYou") : t("doubts.by", { name: item.by })}
        </p>
      </div>
      <button
        type="button"
        aria-pressed={voted}
        aria-disabled={!canVote}
        aria-label={`${t(voted ? "doubts.voted" : "doubts.vote")}. ${t("doubts.votes", { count: item.votes })}`}
        onClick={() => {
          if (canVote) controller.upvote(item.id);
        }}
        className={cn(
          "flex size-11 shrink-0 flex-col items-center justify-center rounded-xl border transition duration-fast",
          "focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500 focus-visible:ring-offset-2",
          voted ? "border-primary-500 bg-primary-50" : "border-border bg-card",
          canVote ? "hover:border-primary-300 hover:bg-primary-50 active:scale-95" : "cursor-default",
          mine && "border-transparent",
        )}
      >
        <ArrowFatUp size={16} weight={voted ? "fill" : "regular"} className={voted ? "text-primary-500" : "text-muted-foreground"} />
        <span className="text-caption font-semibold tabular-nums text-foreground">{number(item.votes)}</span>
      </button>
    </li>
  );
};

const AnsweredRow: React.FC<{ answer: DoubtAnswer; mine: boolean; live?: string }> = ({ answer, mine, live }) => {
  const { t } = useTranslation("aiClass");
  return (
    <li className={cn("rounded-xl border p-3", live ? "border-2 border-primary-500 bg-primary-50" : "border-border bg-card")}>
      {live && (
        <p className="mb-1 flex items-center gap-1 text-caption font-semibold text-foreground">
          <SpeakerHigh size={14} weight="fill" className="text-primary-500" aria-hidden="true" />
          {live}
        </p>
      )}
      <p className="break-words text-body font-semibold text-foreground">{answer.question}</p>
      <p className="text-caption text-muted-foreground">{mine ? t("doubts.byYou") : t("doubts.by", { name: answer.by })}</p>
      <p className="mt-1 break-words text-body text-foreground">{answer.text}</p>
    </li>
  );
};

interface DoubtsPanelProps {
  controller: AiClassController;
  teacherName: string;
  draft: DoubtDraft;
  setDraft: React.Dispatch<React.SetStateAction<DoubtDraft>>;
  /** What they write under a private message. Held here when nobody holds it above. */
  write?: PrivateDraft;
  /** One of this learner's questions to bring into view. */
  look?: LookAt | null;
}

/** "Ask the teacher": write or say a doubt, see what became of yours, see the room's, vote for the ones you share. */
export const DoubtsPanel: React.FC<DoubtsPanelProps> = ({ controller, teacherName, draft, setDraft, write, look = null }) => {
  const { t } = useTranslation("aiClass");
  const [text, setText] = useState("");
  const writing = write ?? { text, setText };
  const place = useKeepPlace<HTMLDivElement>();
  const { doubts, staff } = controller.state;
  const { answering, own } = doubts;
  // The questions there were when they last asked from here: the one that comes after them is the one just sent.
  const [known, setKnown] = useState<string[] | null>(null);
  const sent = known ? own.filter((q) => q.mine !== false && !known.includes(q.id)).at(-1)?.id : undefined;
  const follow: Follow = { id: sent ?? null, still: draft.text !== "" || writing.text !== "" };
  const waiting = waitingDoubts(doubts);
  // Their own stand above, with the same answer.
  const answered = doubts.answered.filter((d) => d.id !== answering?.id && !own.some((q) => q.id === d.id)).reverse();
  const nothing = !answering && waiting.length === 0 && answered.length === 0 && own.length === 0;
  return (
    <div ref={place} tabIndex={-1} className="flex flex-col gap-4 focus:outline-none">
      {!staff && (
        <Composer controller={controller} teacherName={teacherName} draft={draft} setDraft={setDraft} onAsk={() => setKnown(own.map((q) => q.id))} />
      )}
      <PrivateReplies controller={controller} look={look} follow={follow} write={writing} />
      <OwnQuestions controller={controller} teacherName={teacherName} look={look} follow={follow} />
      {nothing && (
        <div className="flex items-center gap-3 px-1 py-2">
          <ChatCircleDots size={28} weight="duotone" className="shrink-0 text-muted-foreground" />
          <div>
            <p className="text-body font-semibold text-foreground">{t("doubts.empty")}</p>
            {/* Where she answers in writing, not every question is one to vote for. */}
            <p className="text-caption text-muted-foreground">{t(controller.state.written ? "doubts.emptyWritten" : "doubts.emptyBody")}</p>
          </div>
        </div>
      )}
      {answering && (
        <ul>
          <AnsweredRow answer={answering} mine={doubts.mine.includes(answering.id)} live={t("doubts.answering", { name: teacherName })} />
        </ul>
      )}
      {waiting.length > 0 && (
        <section className="flex flex-col gap-2">
          <h3 className="text-caption font-semibold text-muted-foreground">{t("doubts.open")}</h3>
          <ul className="flex flex-col gap-2">
            {waiting.map((item) => (
              <DoubtRow key={item.id} controller={controller} item={item} />
            ))}
          </ul>
        </section>
      )}
      {answered.length > 0 && (
        <section className="flex flex-col gap-2">
          <h3 className="text-caption font-semibold text-muted-foreground">{t("doubts.answered")}</h3>
          <ul className="flex flex-col gap-2">
            {answered.map((a) => (
              <AnsweredRow key={a.id} answer={a} mine={doubts.mine.includes(a.id)} />
            ))}
          </ul>
        </section>
      )}
    </div>
  );
};

interface DoubtsOnStageProps {
  controller: AiClassController;
  teacherName: string;
  /** There is little height (a phone held sideways, in a meeting). */
  flat?: boolean;
}

/** Question time on the stage: who is asking, what is being answered, or what is waiting. */
export const DoubtsOnStage: React.FC<DoubtsOnStageProps> = ({ controller, teacherName, flat }) => {
  const { t } = useTranslation("aiClass");
  const { doubts, floor } = controller.state;
  const { answering } = doubts;

  if (answering) {
    return (
      <section
        key={answering.id}
        aria-label={t("doubts.answering", { name: teacherName })}
        className={cn(
          "mx-auto flex w-full max-w-3xl flex-col motion-safe:animate-in motion-safe:fade-in-0 motion-safe:slide-in-from-bottom-4 motion-safe:duration-300",
          flat ? "gap-2" : "gap-5",
        )}
      >
        <div className={cn("flex flex-col", !flat && "gap-2")}>
          <p className={cn("font-semibold text-muted-foreground", flat ? "text-caption" : "text-body")}>
            {doubts.mine.includes(answering.id) ? t("doubts.byYou") : t("doubts.by", { name: answering.by })}
          </p>
          <h2 className={cn("text-balance break-words text-foreground", flat ? "text-subtitle font-semibold" : "text-h2 lg:text-h1")}>{answering.question}</h2>
        </div>
        <div className={cn("rounded-2xl border-2 border-primary-500 bg-card shadow-sm", flat ? "px-3 py-2" : "p-5")}>
          <p className="mb-1 flex items-center gap-2 text-body font-semibold text-foreground">
            <SpeakerHigh size={18} weight="fill" className="text-primary-500" aria-hidden="true" />
            {t("doubts.answering", { name: teacherName })}
          </p>
          <p className={cn("break-words text-foreground", flat ? "text-body" : "text-title sm:text-h3")}>{answering.text}</p>
        </div>
      </section>
    );
  }

  if (floor.name) {
    return (
      <section
        className={cn(
          "mx-auto flex w-full max-w-xl flex-col items-center text-center motion-safe:animate-in motion-safe:fade-in-0",
          flat ? "gap-1" : "gap-4",
        )}
      >
        <span className={cn("relative grid place-items-center rounded-full bg-card text-primary-500", flat ? "size-14" : "size-20")}>
          <span aria-hidden="true" className="absolute inset-0 rounded-full bg-primary-100 motion-safe:animate-launcher-ring motion-reduce:hidden" />
          <Microphone size={flat ? 26 : 36} weight="fill" className="relative" />
        </span>
        <h2 className={cn("text-foreground", flat ? "text-subtitle font-semibold" : "text-h2")}>{t("floor.other", { name: floor.name })}</h2>
        <p className={cn("text-muted-foreground", flat ? "text-body" : "text-subtitle")}>{t("floor.otherBody")}</p>
      </section>
    );
  }

  const waiting = waitingDoubts(doubts);
  return (
    <section className={cn("mx-auto flex w-full max-w-3xl flex-col motion-safe:animate-in motion-safe:fade-in-0", flat ? "gap-2" : "gap-5")}>
      <header className={cn("flex flex-col", !flat && "gap-1")}>
        <h2 className={cn("text-foreground", flat ? "text-subtitle font-semibold" : "text-h2 sm:text-h1")}>{t("doubts.stageTitle")}</h2>
        <p className={cn("text-muted-foreground", flat ? "text-body" : "text-subtitle")}>
          {waiting.length > 0 ? t("doubts.stageBody", { name: teacherName }) : t("doubts.empty")}
        </p>
      </header>
      <ul className={cn("flex flex-col", flat ? "gap-1" : "gap-3")}>
        {waiting.slice(0, 3).map((item) => (
          <DoubtRow key={item.id} controller={controller} item={item} large={!flat} />
        ))}
      </ul>
    </section>
  );
};
