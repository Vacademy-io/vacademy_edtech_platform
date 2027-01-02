import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { CaretDown, CaretUp, Check, Ear, Lock, Microphone, PaperPlaneRight, PencilSimple, Trash } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { Checkbox } from "@/components/ui/checkbox";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { Textarea } from "@/components/ui/textarea";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import type { AiClassController } from "@/lib/ai-class/controller";
import { MAX_REPLY_CHARS, type AnswerMode, type AnswersEvent, type DeskDoubt, type DeskTaken, type WrittenAnswer } from "@/lib/ai-class/protocol";

import { AnswerText, useLookedAt, useSeen, type LookAt } from "./OwnQuestions";
import { PanelButton } from "./PanelButton";
import { othersMaySee } from "./ScreenStage";
import { goesTo, onItsWay, openOnDesk, steadyRows, type DeskWork, type ReplyTo, type Writing } from "./use-desk-work";
import { useNumbers } from "./use-numbers";

/** This many questions are shown at first: below them is the rest of the panel. */
const FIRST = 3;
const MODES: AnswerMode[] = ["off", "draft", "auto"];
/** What each choice means. */
const MEANS = { off: "assist.answers.offHint", draft: "assist.answers.draftHint", auto: "assist.answers.autoHint" } as const;

/** Why a reply came back. */
const BACK: Record<string, "assist.refused.no_text" | "assist.refused.no_reply" | "assist.refused.more" | "assist.doubts.unsure"> = {
  no_text: "assist.refused.no_text", no_reply: "assist.refused.no_reply", more: "assist.refused.more", silent: "assist.doubts.unsure",
};

interface ReplyBoxProps {
  work: DeskWork;
  about: Writing;
  /** Who gets it, on the button; and as the class is told (see `goesTo`). */
  send: string;
  whom?: ReplyTo;
  /** This many others asked it too, and get it only when told. */
  others?: number;
  /** Enter sends it. Not for a private message: half of one must not go out. */
  quick?: boolean;
}

/** Writing to whoever asked. What is sent stays in sight until it has arrived, and is here again when it did not. */
const ReplyBox: React.FC<ReplyBoxProps> = ({ work, about, send, whom, others = 0, quick }) => {
  const { t } = useTranslation("aiClass");
  const { row, text, back, keys } = about;
  const box = useRef<HTMLTextAreaElement>(null);
  // Once, as the writing begins: neither a reply that comes back nor a box that is on the screen again (with its sheet, its
  // list, or after a shared screen) takes the keyboard from whatever they are at by then.
  useLayoutEffect(() => {
    if (!keys) return;
    work.write({ ...about, keys: undefined });
    const el = box.current;
    if (!el || (keys !== "take" && document.activeElement !== document.body)) return;
    if (keys === "near") {
      el.closest("li")?.focus(); // not into the box: the Enter that was meant for "Cancel" would send it
      return;
    }
    el.focus();
    el.setSelectionRange(el.value.length, el.value.length);
  });
  const cameBack = useSeen<HTMLParagraphElement>(back !== undefined && !about.seen && work.inView, () => work.saw(row.id));
  if (onItsWay(about)) {
    return (
      <div className="flex flex-col gap-0.5 rounded-lg bg-muted px-3 py-2">
        <p className="break-words text-body text-foreground">{text}</p>
        <p role="status" className="text-caption text-muted-foreground">{t("assist.doubts.sending")}</p>
      </div>
    );
  }
  return (
    <form
      data-reply={row.id}
      className="flex flex-col gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        work.send(about, whom);
      }}
    >
      {back && (
        <p ref={cameBack} role="alert" className="text-body font-semibold text-foreground">
          {t(BACK[back] ?? "assist.refused.fallback")}
        </p>
      )}
      {about.grew !== undefined && whom === "all" && back !== "more" && (
        <p role="status" className="text-body font-semibold text-foreground">{t("assist.doubts.more")}</p>
      )}
      <Textarea
        ref={box}
        aria-label={t("assist.doubts.replyTo", { name: row.by })}
        placeholder={t("assist.doubts.placeholder")}
        value={text}
        maxLength={MAX_REPLY_CHARS}
        onChange={(e) => work.write({ ...about, text: e.target.value, keys: undefined })}
        onKeyDown={(e) => {
          if (quick && e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
            e.preventDefault();
            work.send(about, whom);
          }
        }}
        className="min-h-20 resize-none rounded-xl text-foreground"
      />
      {others > 0 && (
        <label className="flex min-h-11 cursor-pointer items-center gap-2 text-body text-foreground">
          <Checkbox checked={whom === "all"} onCheckedChange={(on) => work.write({ ...about, all: on === true, grew: undefined })} className="size-5" />
          {t("assist.doubts.others", { count: others })}
        </label>
      )}
      <div className="flex flex-wrap justify-end gap-2">
        <PanelButton type="button" buttonType="text" onClick={() => work.drop(row.id)} className="min-h-11 min-w-0 px-3">
          {t("assist.doubts.cancel")}
        </PanelButton>
        {/* A long name takes a second line. */}
        <PanelButton type="submit" disable={!text.trim()} className="min-h-11 min-w-0 gap-2 break-words px-4">
          <PaperPlaneRight size={16} weight="fill" />
          {send}
        </PanelButton>
      </div>
    </form>
  );
};

/**
 * What is said of a question that is not on the desk any more, and is only kept here because something is
 * being written about it. The desk shows the first of a long list: not being there need not mean dealt with.
 */
function goneFrom({ state }: AiClassController, { id, care = false }: DeskDoubt): "assist.doubts.gone" | "assist.doubts.further" | null {
  const { answers, desk } = state;
  if (!desk || desk.doubts.some((row) => row.id === id)) return null;
  const allThere = desk.doubts.filter((row) => (row.care ?? false) === care).length >= openOnDesk(desk, care);
  const dealt = allThere || [...(answers?.items ?? []), ...(desk.taken ?? [])].some((row) => row.id === id);
  return dealt ? "assist.doubts.gone" : "assist.doubts.further";
}

/** How much there is to see to in a list: what is written about its rows, and once more for what came back. */
const toMind = (writing: Writing[]): number => writing.length + writing.filter((what) => what.back !== undefined).length;

interface FoldProps {
  work: DeskWork;
  /** It stays as they left it, also where the panel comes and goes. */
  name: string;
  title: string;
  /** It opens by itself when this grows. */
  busy?: number;
  /** One of its rows is to be brought into view. */
  asked?: boolean;
  children: React.ReactNode;
}

/** A list that stays folded until it is asked for, or needed. */
const Fold: React.FC<FoldProps> = ({ work, name, title, busy = 0, asked = false, children }) => {
  const { setList } = work;
  const open = work.lists[name] ?? busy > 0;
  const before = useRef(busy);
  useEffect(() => {
    if (busy > before.current || asked) setList(name, true);
    before.current = busy;
  }, [busy, asked, setList, name]);
  return (
    <Collapsible open={open} onOpenChange={(on) => setList(name, on)}>
      <CollapsibleTrigger className="flex min-h-11 w-full items-center justify-between gap-2 rounded-xl text-start text-body font-semibold text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500">
        {title}
        {open ? <CaretUp size={16} className="shrink-0" aria-hidden="true" /> : <CaretDown size={16} className="shrink-0" aria-hidden="true" />}
      </CollapsibleTrigger>
      <CollapsibleContent className="pb-2">{children}</CollapsibleContent>
    </Collapsible>
  );
};

/** The learner's own words, once they were asked for. It is there before them, so that they are read out as they come. */
const Words: React.FC<{ message: DeskDoubt | DeskTaken | null }> = ({ message }) => {
  const { t } = useTranslation("aiClass");
  return (
    <div aria-live="polite">
      {message && (
        <div className="flex flex-col gap-1">
          <p className="break-words text-body text-foreground">{message.text}</p>
          <p className="text-caption text-foreground">{t("assist.private.by", { name: message.by })}</p>
          {message.left && (
            <p className="text-caption font-semibold text-foreground">
              {t("assist.private.left", { name: message.by })} {message.to ? t("assist.private.leftReply") : null}
            </p>
          )}
        </div>
      )}
    </div>
  );
};

interface PrivateMessageProps<Row> {
  controller: AiClassController;
  work: DeskWork;
  look: LookAt | null;
  message: Row;
  /** This person's screen is shared: nothing of it may show. */
  closed: boolean;
}

const PrivateMessage: React.FC<PrivateMessageProps<DeskDoubt>> = ({ controller, work, look, message, closed }) => {
  const { t } = useTranslation("aiClass");
  const card = useLookedAt<HTMLLIElement>(look, [message.id]);
  const begun = work.writing[message.id];
  const writing = begun?.kind === "open" ? begun : null;
  const shown = !closed && work.opened.includes(message.id);
  const gone = onItsWay(writing) ? null : goneFrom(controller, message);
  return (
    <li
      ref={card}
      tabIndex={-1}
      className="flex flex-col gap-3 rounded-xl border border-warning-200 bg-warning-50 p-3 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
    >
      <p className="flex items-center gap-2 text-body font-semibold text-foreground">
        <Lock size={18} weight="fill" className="shrink-0 text-warning-600" aria-hidden="true" />
        {t("assist.private.title")}
      </p>
      <Words message={shown ? message : null} />
      {closed && <p className="text-body text-foreground">{t("assist.private.sharing")}</p>}
      {!closed && !shown && (
        <PanelButton type="button" onClick={() => work.open(message.id)} className="min-h-11 w-full">
          {t("notice.read")}
        </PanelButton>
      )}
      {shown && (
        <>
          <p className="text-caption text-foreground">{t(gone ?? (message.to ? "assist.private.hint" : "assist.private.noReply"))}</p>
          {writing ? (
            <ReplyBox work={work} about={writing} send={t("assist.doubts.sendName", { name: message.by })} />
          ) : (
            <div className="flex flex-col gap-2">
              {message.to !== undefined && (
                <PanelButton
                  type="button" onClick={() => work.write({ kind: "open", row: message, text: begun?.text ?? "", keys: "take" })}
                  className="min-h-11 w-full px-3"
                >
                  {t("assist.doubts.reply")}
                </PanelButton>
              )}
              <PanelButton type="button" buttonType="secondary" onClick={() => controller.assist.takeCare(message.id)} className="min-h-11 w-full px-3">
                {t("assist.private.take")}
              </PanelButton>
            </div>
          )}
        </>
      )}
    </li>
  );
};

/** One that somebody has seen to: who, what was written back, and the way to write (more). */
const TakenMessage: React.FC<PrivateMessageProps<DeskTaken>> = ({ work, look, message, closed }) => {
  const { t } = useTranslation("aiClass");
  const card = useLookedAt<HTMLLIElement>(look, [message.id]);
  const begun = work.writing[message.id];
  const writing = begun?.kind === "taken" ? begun : null;
  const shown = !closed && work.opened.includes(message.id);
  return (
    <li
      ref={card}
      tabIndex={-1}
      className="flex flex-col gap-2 rounded-xl border border-border bg-card p-3 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
    >
      <p className="flex items-center gap-2 text-body font-semibold text-foreground">
        <Lock size={18} weight="fill" className="shrink-0 text-muted-foreground" aria-hidden="true" />
        {message.answer ? t("assist.doubts.byStaff", { name: message.name }) : t("assist.private.taken", { name: message.taken_by })}
      </p>
      <Words message={shown ? message : null} />
      {shown && message.answer && !writing && <p className="break-words rounded-lg bg-muted px-3 py-2 text-body text-foreground">{message.answer}</p>}
      {shown && message.to === 0 && <p className="text-caption text-foreground">{t("assist.private.noReply")}</p>}
      {shown && writing && <ReplyBox work={work} about={writing} send={t("assist.doubts.sendName", { name: message.by })} />}
      {!closed && !shown && (
        <PanelButton type="button" buttonType="secondary" onClick={() => work.open(message.id)} className="min-h-11 w-full">
          {t("notice.read")}
        </PanelButton>
      )}
      {shown && !writing && message.to > 0 && (
        <PanelButton
          type="button" buttonType="secondary"
          onClick={() => work.write({ kind: "taken", row: message, text: begun?.text ?? message.answer, keys: "take" })}
          className="min-h-11 w-full gap-2 px-3"
        >
          <PencilSimple size={16} />
          {t(message.answer ? "assist.doubts.change" : "assist.doubts.reply")}
        </PanelButton>
      )}
    </li>
  );
};

const isPrivate = (row: DeskDoubt): boolean => row.care === true;
const isQuestion = (row: DeskDoubt): boolean => row.care !== true;

/** The rows of one list, steady while something is written about one of them. */
function useSteady<T extends { id: string }>(now: T[], kept: T[]): T[] {
  const order = useRef<string[]>([]);
  const rows = steadyRows(now, kept, order.current);
  useEffect(() => {
    order.current = rows.map((row) => row.id);
  });
  return rows;
}

function useDeskRows(controller: AiClassController, work: DeskWork, belongs: (row: DeskDoubt) => boolean): DeskDoubt[] {
  const kept = Object.values(work.writing).flatMap((w) => (w.kind === "open" && belongs(w.row) ? [w.row] : []));
  return useSteady((controller.state.desk?.doubts ?? []).filter(belongs), kept);
}

/**
 * Messages from learners who may need help, before anything else in the panel, and folded under them the ones
 * somebody has seen to. Their words are on the screen only once asked for, and never while this person's screen
 * is shared: everyone would read them.
 */
export const PrivateMessages: React.FC<{ controller: AiClassController; work: DeskWork; look: LookAt | null }> = ({ controller, work, look }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const rows = useDeskRows(controller, work, isPrivate);
  const { opened, writing } = work;
  const about = Object.values(writing).filter((w): w is Extract<Writing, { kind: "taken" }> => w.kind === "taken");
  const taken = useSteady(
    (controller.state.desk?.taken ?? []).filter((message) => writing[message.id]?.kind !== "open"), about.map((w) => w.row),
  );
  if (rows.length === 0 && taken.length === 0) return null;
  const closed = othersMaySee(controller);
  return (
    <div className="flex flex-col gap-2">
      {rows.length > 0 && (
        <ul className="flex flex-col gap-2">
          {rows.map((message) => (
            <PrivateMessage key={message.id} controller={controller} work={work} look={look} message={message} closed={closed} />
          ))}
        </ul>
      )}
      {taken.length > 0 && (
        // Whoever has just said "I am taking care of this" goes on from here.
        <Fold
          work={work} name="taken" title={t("assist.private.takenTitle", { n: number(taken.length) })}
          busy={taken.filter((message) => opened.includes(message.id)).length + toMind(about)} asked={taken.some((message) => message.id === look?.id)}
        >
          {closed && <p className="pb-2 text-body text-foreground">{t("assist.private.sharing")}</p>}
          <ul className="flex flex-col gap-2">
            {taken.map((message) => (
              <TakenMessage key={message.id} controller={controller} work={work} look={look} message={message} closed={closed} />
            ))}
          </ul>
        </Fold>
      )}
    </div>
  );
};

/** One row of a list, which holds the keyboard for the buttons in it. */
const ROW = "flex flex-col gap-2 rounded-xl border border-border bg-card p-3 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary-500";

/** Kept back, or not looked at yet: whoever asked it was told that classmates cannot see it. */
const keptBack = (doubt: DeskDoubt): boolean =>
  (doubt.state === "held" || doubt.state === "waiting") && doubt.again !== true && doubt.draft === undefined;

const Question: React.FC<{ controller: AiClassController; work: DeskWork; look: LookAt | null; doubt: DeskDoubt }> = ({ controller, work, look, doubt }) => {
  const { t } = useTranslation("aiClass");
  const card = useLookedAt<HTMLLIElement>(look, [doubt.id]);
  const { assist } = controller;
  const watched = othersMaySee(controller);
  // On a shared screen a learner has the name the class knows them by, and none where the class does not know that they asked.
  const by = watched ? controller.state.doubts.items.find((d) => d.id === doubt.id)?.by : doubt.by;
  const begun = work.writing[doubt.id];
  const writing = begun?.kind === "open" ? begun : null;
  const { count, whom, others } = goesTo(writing, doubt);
  const send = t("assist.doubts.send", { count });
  const begin = (text: string) => work.write({ kind: "open", row: doubt, text: begun?.text || text, all: begun?.all, grew: begun?.grew, keys: "take" });
  const standing = onItsWay(writing)
    ? null
    : (goneFrom(controller, doubt) ?? (doubt.again || doubt.draft ? null : doubt.state === "shown" ? "assist.doubts.listed" : `assist.doubts.${doubt.state}`));
  if (watched && keptBack(doubt)) {
    return (
      <li ref={card} tabIndex={-1} className={ROW}>
        {standing && <p className="text-caption font-semibold text-foreground">{t(standing)}</p>}
        <p className="text-body text-foreground">{t("assist.private.sharing")}</p>
      </li>
    );
  }
  return (
    <li ref={card} tabIndex={-1} className={ROW}>
      <p className="break-words text-body text-foreground">{doubt.text}</p>
      <p className="flex flex-wrap items-center gap-x-2 text-caption text-muted-foreground">
        {doubt.spoken && <Microphone size={12} weight="fill" aria-hidden="true" />}
        {by && <span>{t("doubts.by", { name: by })}</span>}
        {doubt.votes > 0 && <span>{t("doubts.votes", { count: doubt.votes })}</span>}
      </p>
      {standing && <p className="text-caption font-semibold text-foreground">{t(standing)}</p>}
      {doubt.again && (
        <div className="flex flex-col gap-0.5 rounded-lg bg-muted px-3 py-2">
          <p className="text-caption font-semibold text-foreground">{t("assist.doubts.again")}</p>
          <p className="break-words text-body text-foreground">{doubt.before}</p>
        </div>
      )}
      {doubt.draft && !writing && (
        <div className="flex flex-col gap-0.5 rounded-lg bg-info-50 px-3 py-2">
          <p className="text-caption font-semibold text-foreground">{t("assist.doubts.draft")}</p>
          <p className="break-words text-body text-foreground">{doubt.draft}</p>
          {doubt.part && <p className="break-words text-caption text-muted-foreground">{t("doubts.own.from", { part: doubt.part })}</p>}
        </div>
      )}
      {writing ? (
        <ReplyBox work={work} about={writing} send={send} whom={whom} others={others} quick />
      ) : (
        // As wide as their words, and the rest of the row shared: side by side where they fit, below each other where not.
        <div className="flex flex-wrap gap-2">
          {doubt.to !== undefined && doubt.draft && (
            // Her words, and nothing personal: for whoever has asked it by then.
            <PanelButton
              type="button" scale="small" onClick={() => assist.replyDoubt(doubt.id, doubt.draft!, whom ?? "all")}
              className="min-h-11 min-w-0 flex-auto gap-2 px-3"
            >
              <PaperPlaneRight size={16} weight="fill" />
              {send}
            </PanelButton>
          )}
          {doubt.to !== undefined && (
            <PanelButton type="button" buttonType="secondary" scale="small" onClick={() => begin(doubt.draft ?? "")} className="min-h-11 min-w-0 flex-auto gap-2 px-3">
              <PencilSimple size={16} />
              {t(doubt.draft ? "assist.doubts.edit" : "assist.doubts.reply")}
            </PanelButton>
          )}
          <PanelButton type="button" buttonType="secondary" scale="small" onClick={() => assist.answerDoubt(doubt.id)} className="min-h-11 min-w-0 flex-auto gap-2 px-3">
            <Check size={16} />
            {t("assist.doubts.markAnswered")}
          </PanelButton>
          <PanelButton type="button" buttonType="text" scale="small" onClick={() => assist.removeDoubt(doubt.id)} className="min-h-11 min-w-0 gap-2 px-2">
            <Trash size={16} />
            {t("assist.doubts.remove")}
          </PanelButton>
        </div>
      )}
    </li>
  );
};

interface DealtProps {
  work: DeskWork;
  look: LookAt | null;
  teacherName: string;
  /** Others may be looking at this screen: nobody is named, for the class was not told of these. */
  watched: boolean;
}

const Written: React.FC<DealtProps & { item: WrittenAnswer }> = ({ work, look, item, teacherName, watched }) => {
  const { t } = useTranslation("aiClass");
  const card = useLookedAt<HTMLLIElement>(look, [item.id]);
  const begun = work.writing[item.id];
  const writing = begun?.kind === "answered" ? begun : null;
  const { count, whom, others } = goesTo(writing, item);
  return (
    <li ref={card} tabIndex={-1} className={ROW}>
      <p className="break-words text-body font-semibold text-foreground">{item.text}</p>
      <p className="flex flex-wrap items-center gap-x-2 text-caption text-muted-foreground">
        {!watched && <span>{t("doubts.by", { name: item.by })}</span>}
        {item.to > 1 && <span>{t("assist.doubts.sentTo", { count: item.to })}</span>}
      </p>
      <AnswerText
        said={{ answer: item.answer, by: item.who, name: item.name, part: item.part, corrected: item.corrected }}
        teacherName={teacherName}
        toStaff
      />
      {item.waits && <p className="text-caption font-semibold text-foreground">{t("assist.doubts.waits")}</p>}
      {writing ? (
        <ReplyBox work={work} about={writing} send={t("assist.doubts.send", { count })} whom={whom} others={others} quick />
      ) : (
        item.to > 0 && (
          <PanelButton
            type="button" buttonType="secondary" scale="small"
            // What was begun for one learner alone, as the question was on the desk, is not for all of them here.
            onClick={() => work.write({ kind: "answered", row: item, ...(begun?.text ? { text: begun.text, all: begun.all, grew: begun.grew } : { text: item.answer }), keys: "take" })}
            className="min-h-11 min-w-0 gap-2 self-start px-3"
          >
            <PencilSimple size={16} />
            {t(item.who === "ai" ? "assist.doubts.correct" : "assist.doubts.change")}
          </PanelButton>
        )
      )}
    </li>
  );
};

/** What was dealt with in writing, and what asked for nothing: folded, to be looked at when there is time. */
const Dealt: React.FC<DealtProps & { answers: AnswersEvent }> = ({ answers, ...props }) => {
  const { work, look, watched } = props;
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const about = Object.values(work.writing).filter((w): w is Extract<Writing, { kind: "answered" }> => w.kind === "answered");
  const items = useSteady(answers.items, about.map((w) => w.row));
  const { chat } = answers;
  return (
    <>
      {items.length > 0 && (
        <Fold
          work={work} name="written" title={t("assist.doubts.written", { n: number(answers.n) })} busy={toMind(about)}
          asked={items.some((item) => item.id === look?.id)}
        >
          {answers.n > answers.items.length && (
            <p className="pb-2 text-caption text-muted-foreground">{t("assist.doubts.newest", { n: number(answers.items.length) })}</p>
          )}
          <ul className="flex flex-col gap-2">
            {items.map((item) => (
              <Written key={item.id} {...props} item={item} />
            ))}
          </ul>
        </Fold>
      )}
      {chat.n > 0 && (
        <Fold work={work} name="chat" title={t("assist.doubts.chat", { n: number(chat.n) })}>
          <p className="pb-2 text-caption text-muted-foreground">{t("assist.doubts.chatHint")}</p>
          <ul className="flex flex-col gap-1">
            {chat.items.map((item) => (
              <li key={item.id} className="break-words rounded-lg bg-muted px-3 py-2 text-body text-foreground">
                {item.text} {!watched && <span className="text-caption text-muted-foreground">{item.by}</span>}
              </li>
            ))}
          </ul>
        </Fold>
      )}
    </>
  );
};

/** Whether the AI teacher answers in writing, for the rest of this class. */
export const WrittenAnswers: React.FC<{ controller: AiClassController; mode: AnswerMode }> = ({ controller, mode }) => {
  const { t } = useTranslation("aiClass");
  return (
    <div className="flex flex-col gap-2">
      <p className="text-body font-semibold text-foreground">{t("assist.answers.title")}</p>
      <ToggleGroup
        type="single"
        value={mode}
        onValueChange={(next) => next && controller.assist.setAnswers(next as AnswerMode)}
        aria-label={t("assist.answers.title")}
        className="flex-wrap items-stretch"
      >
        {MODES.map((one) => (
          <ToggleGroupItem
            key={one}
            value={one}
            className="h-auto min-h-11 min-w-0 flex-auto rounded-xl border border-border bg-card px-2 text-body text-foreground data-[state=on]:border-primary-500 data-[state=on]:bg-primary-100 data-[state=on]:font-semibold data-[state=on]:text-foreground"
          >
            {t(`assist.answers.${one}`)}
          </ToggleGroupItem>
        ))}
      </ToggleGroup>
      <p className="text-caption text-muted-foreground">{t(MEANS[mode])}</p>
    </div>
  );
};

/** Learners' questions: the ones a person is needed for first, then what was dealt with, then how the AI teacher takes part. */
export const Questions: React.FC<{ controller: AiClassController; work: DeskWork; look: LookAt | null; teacherName: string; settings?: boolean }> = ({
  controller, work, look, teacherName, settings = true,
}) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const [all, setAll] = useState(false);
  const { assist, state } = controller;
  const { answers } = state;
  const rows = useDeskRows(controller, work, isQuestion);
  const shown = all ? rows : rows.filter((row, place) => place < FIRST || work.writing[row.id]?.kind === "open");
  // The ones on the screen, and no other: a person looks at an answer before it goes out.
  const drafts = shown.filter((row) => row.draft && row.to !== undefined && !work.writing[row.id]).map((row) => row.id);
  // Whoever teaches: live here, or in the meeting the class is given in.
  const teaches = assist.floor === "mine" || (Boolean(controller.meeting) && state.led);
  const canListen = teaches && assist.suggest.available && !assist.suggest.on;
  const deaf = answers?.unheard === true && !(teaches && assist.suggest.on);
  return (
    <div tabIndex={-1} className="flex flex-col gap-2 focus:outline-none">
      {drafts.length > 1 && (
        <PanelButton type="button" onClick={() => assist.sendDrafts(drafts)} className="min-h-11 w-full gap-2">
          <PaperPlaneRight size={18} weight="fill" />
          {t("assist.doubts.sendAll", { n: number(drafts.length) })}
        </PanelButton>
      )}
      {rows.length > 0 ? (
        <ul className="flex flex-col gap-2">
          {shown.map((doubt) => (
            <Question key={doubt.id} controller={controller} work={work} look={look} doubt={doubt} />
          ))}
        </ul>
      ) : (
        // Not while a private message waits above.
        !state.desk?.doubts.some(isPrivate) && (
          <p className="text-caption text-muted-foreground">{t(answers && answers.n > 0 ? "assist.doubts.settled" : "assist.doubts.empty")}</p>
        )
      )}
      {shown.length < rows.length && (
        <PanelButton type="button" buttonType="text" onClick={() => setAll(true)} className="min-h-11 min-w-0 self-start px-1">
          {t("doubts.own.all", { n: number(rows.length) })}
        </PanelButton>
      )}
      {answers && <Dealt work={work} look={look} answers={answers} teacherName={teacherName} watched={othersMaySee(controller)} />}
      {deaf && (
        <div className="flex flex-col gap-2 rounded-xl bg-info-50 p-3">
          <p role="status" className="flex items-start gap-2 text-body text-foreground">
            <Ear size={18} className="mt-0.5 shrink-0 text-info-500" aria-hidden="true" />
            <span>{t(controller.details?.bare === true ? "meet.noLesson" : "assist.answers.unheard")}</span>
          </p>
          {canListen && (
            <PanelButton type="button" buttonType="secondary" onClick={() => assist.setSuggest(true)} className="min-h-11 min-w-0 self-start px-4">
              {t("assist.answers.listen")}
            </PanelButton>
          )}
        </div>
      )}
      {/* Where the panel is narrow, how she answers is with the other settings. */}
      {settings && answers?.able && <WrittenAnswers controller={controller} mode={answers.mode} />}
    </div>
  );
};
