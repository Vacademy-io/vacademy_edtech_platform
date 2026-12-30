import { useEffect, useRef, useState } from "react";
import { ArrowFatUp, ChatCircleDots, Lock, PaperPlaneRight, Warning } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { Textarea } from "@/components/ui/textarea";
import type { ClassDoubts, OutgoingDoubt, OwnQuestion } from "@/lib/ai-class/class-state";
import { inView, type AiClassController } from "@/lib/ai-class/controller";
import { MAX_DOUBT_CHARS, type MyQuestion } from "@/lib/ai-class/protocol";

import { stageMoment } from "./moment";
import { PanelButton } from "./PanelButton";
import { othersMaySee } from "./ScreenStage";
import { Strip } from "./Strip";
import { useNumbers } from "./use-numbers";

/** One question to bring into view. */
export interface LookAt {
  id: string;
  /** It is in view now. Each look is for once: what is drawn anew later on does not take the keyboard again. */
  used(): void;
}

/** This many of their questions are shown at first. */
const FIRST = 3;
/** Of a long answer this much is enough to call it seen. */
const SEEN_PX = 160;
/** An answer that is in view already is read before this: no strip for that one. */
export const STRIP_AFTER_MS = 1_200;
/** How many characters are left is said from here on. */
export const SHOW_LEFT_FROM = 60;
/** What a learner in trouble is told holds numbers to call. */
const PHONES = /\b(112|1098|14416)\b/;

/** Says once when the element has been on the screen, while `waits`. */
export function useSeen<T extends HTMLElement>(waits: boolean, onSeen: () => void) {
  const box = useRef<T>(null);
  const tell = useRef(onSeen);
  useEffect(() => {
    tell.current = onSeen;
  });
  useEffect(() => {
    const el = box.current;
    if (!waits || !el) return;
    if (typeof IntersectionObserver === "undefined") {
      tell.current();
      return;
    }
    const eye = new IntersectionObserver(
      (seen) => {
        if (seen.some((s) => s.intersectionRatio >= 0.5 || s.intersectionRect.height >= SEEN_PX)) tell.current();
      },
      { threshold: [0.1, 0.25, 0.5, 0.75, 1] },
    );
    eye.observe(el);
    return () => eye.disconnect();
  }, [waits]);
  return box;
}

/** Brings the element into view and gives it the keyboard when one of `ids` is asked for. */
export function useLookedAt<T extends HTMLElement>(look: LookAt | null, ids: string[]) {
  const box = useRef<T>(null);
  const asked = look && ids.includes(look.id) ? look : null;
  useEffect(() => {
    if (!asked) return;
    // A frame later: a sheet that has just opened takes the keyboard for itself first.
    const frame = window.requestAnimationFrame(() => {
      box.current?.scrollIntoView?.({ block: "center" });
      box.current?.focus({ preventScroll: true });
      asked.used();
    });
    return () => window.cancelAnimationFrame(frame);
  }, [asked]);
  return box;
}

/** Which question of theirs comes into view by itself. */
export interface Follow {
  /** The one they sent last, from the box above the list. */
  id: string | null;
  /** They are writing: nothing moves under their hands. */
  still: boolean;
}
const STAY: Follow = { id: null, still: true };

/**
 * Beside the class their questions begin below the camera and the scores: the one just sent comes into view by itself,
 * and stays there whole with what is said to it, unless they scroll away from it. `now` = what stands in the element.
 */
function useFollowed(box: React.RefObject<HTMLElement>, ids: string[], now: string, { id: sent, still }: Follow) {
  const before = useRef<string | null>(null);
  useEffect(() => {
    const [el, first, news] = [box.current, before.current === null, before.current !== now];
    before.current = el ? now : null;
    if (!el || !news || still || sent === null || !ids.includes(sent)) return;
    const { top, bottom } = el.getBoundingClientRect();
    if (first || (bottom > 0 && top < window.innerHeight)) el.scrollIntoView?.({ block: "nearest" });
  });
}

type Said = Pick<MyQuestion, "answer" | "by" | "name" | "part" | "corrected">;

/** An answer, with who gave it and what it is from. `toStaff`: in the words for whoever runs the class. */
export const AnswerText: React.FC<{ said: Said; teacherName: string; toStaff?: boolean }> = ({ said, teacherName, toStaff }) => {
  const { t } = useTranslation("aiClass");
  const { by, name, corrected } = said;
  const words = toStaff ? "assist.doubts" : "doubts.own";
  const who =
    by === "ai" ? t("doubts.own.byAi", { name: teacherName })
    : by === "staff" ? (name ? t(corrected ? `${words}.corrected` : `${words}.byStaff`, { name }) : t("teacher"))
    : by === "aloud" ? t("doubts.own.aloud")
    : t("doubts.own.first");
  return (
    <div className="flex flex-col gap-0.5 rounded-lg bg-muted px-3 py-2">
      <p className="text-caption font-semibold text-foreground">{who}</p>
      <p className="break-words text-body text-foreground">{said.answer}</p>
      {said.part && <p className="break-words text-caption text-muted-foreground">{t("doubts.own.from", { part: said.part })}</p>}
    </div>
  );
};

/** Where a question stands, as long as its answer does not say it. */
function useStanding(controller: AiClassController, teacherName: string) {
  const { t } = useTranslation("aiClass");
  const { state } = controller;
  return (q: OwnQuestion): string | null => {
    switch (q.state) {
      case "reading":
        if (stageMoment(state) === "question") return t("doubts.own.later", { name: teacherName });
        return t(q.answer ? "doubts.own.readingAgain" : "doubts.own.reading", { name: teacherName });
      case "waiting":
        return t("doubts.waiting");
      case "shown":
        return state.led ? t("doubts.own.shownLed") : t("doubts.own.shown", { name: teacherName });
      case "held":
        return t("doubts.own.held");
      case "chat":
        return t("doubts.own.chat", { name: teacherName });
      case "answered":
        return q.answer ? null : t("doubts.own.aloud");
      default:
        return null;
    }
  };
}

interface OwnProps {
  controller: AiClassController;
  teacherName: string;
  look: LookAt | null;
  follow: Follow;
}

const OwnRow: React.FC<OwnProps & { question: OwnQuestion }> = ({ controller, teacherName, look, follow, question }) => {
  const { t } = useTranslation("aiClass");
  const row = useLookedAt<HTMLLIElement>(look, [question.id]);
  useFollowed(row, [question.id], `${question.state} ${question.answer ?? ""}`, follow);
  const answer = useSeen<HTMLDivElement>(question.unread && inView(controller), () => controller.readAnswer(question.id));
  const standing = useStanding(controller, teacherName)(question);
  return (
    <li
      ref={row}
      tabIndex={-1}
      className="flex flex-col gap-2 rounded-xl border border-border bg-card p-3 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
    >
      <p className="break-words text-body font-semibold text-foreground">{question.text}</p>
      {question.mine === false && (
        <p className="flex items-center gap-1 text-caption text-muted-foreground">
          <ArrowFatUp size={12} weight="fill" aria-hidden="true" />
          {t("doubts.voted")}
        </p>
      )}
      <div aria-live="polite" className="flex flex-col gap-2">
        {question.answer && (
          <div ref={answer}>
            <AnswerText said={question} teacherName={teacherName} />
          </div>
        )}
        {standing && <p className="text-caption text-muted-foreground">{standing}</p>}
      </div>
      {question.more && (
        <PanelButton
          type="button" buttonType="secondary" scale="small" onClick={() => controller.askAgain(question.id)}
          className="min-h-11 min-w-0 self-start px-3"
        >
          {t("doubts.own.again")}
        </PanelButton>
      )}
    </li>
  );
};

/** This learner's own questions, the newest first, each with its answer or where it stands. */
export const OwnQuestions: React.FC<OwnProps> = ({ controller, teacherName, look, follow }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { own } = controller.state.doubts;
  const [all, setAll] = useState(false);
  // One further down that was shown because it was new stays when it has been read.
  const [kept, setKept] = useState<string[]>([]);
  const newest = own.at(-1)?.id;
  // A greeting is only of interest until the next question.
  const mine = own.filter((q) => !q.closed && q.state !== "care" && (q.state !== "chat" || q.id === newest)).reverse();
  const later = mine.slice(FIRST).filter((q) => q.unread || q.id === look?.id).map((q) => q.id).filter((id) => !kept.includes(id));
  if (later.length > 0) setKept([...kept, ...later]);
  if (mine.length === 0) return null;
  const rows = all ? mine : mine.filter((q, place) => place < FIRST || kept.includes(q.id));
  return (
    <section tabIndex={-1} className="flex flex-col gap-2 focus:outline-none">
      <h3 className="text-caption font-semibold text-muted-foreground">{t("doubts.own.title")}</h3>
      <ul className="flex flex-col gap-2">
        {rows.map((question) => (
          <OwnRow key={question.id} controller={controller} teacherName={teacherName} look={look} follow={follow} question={question} />
        ))}
      </ul>
      {rows.length < mine.length && (
        <PanelButton type="button" buttonType="text" onClick={() => setAll(true)} className="min-h-11 min-w-0 self-start px-1">
          {t("doubts.own.all", { n: number(mine.length) })}
        </PanelButton>
      )}
    </section>
  );
};

/** What is told to a learner in trouble, with the numbers in it ready to call. */
const Told: React.FC<{ text: string }> = ({ text }) => (
  <p className="whitespace-pre-line break-words text-body text-foreground">
    {text.split(PHONES).map((words, place) =>
      place % 2 === 0 ? (
        words
      ) : (
        <a key={place} href={`tel:${words}`} className="font-semibold underline underline-offset-2">
          {words}
        </a>
      ),
    )}
  </p>
);

/** What they are writing under a private message, and not yet sent. */
export interface PrivateDraft {
  text: string;
  setText(text: string): void;
}

/** The box to go on writing in private, with how the last message stands: its words are gone from the screen as it is sent. */
const WriteBack: React.FC<PrivateDraft & { controller: AiClassController; about: string }> = ({ controller, about, text, setText }) => {
  const { t } = useTranslation("aiClass");
  const { aside } = controller.state.doubts;
  const left = MAX_DOUBT_CHARS - text.length;
  return (
    <form
      className="flex flex-col gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        controller.askDoubt(text, false, about);
        setText("");
      }}
    >
      <Textarea
        aria-label={t("doubts.private.writeBack")}
        placeholder={t("doubts.private.placeholder")}
        value={text}
        maxLength={MAX_DOUBT_CHARS}
        // Enter makes a new line: half of a message like this must not go out.
        onChange={(e) => {
          setText(e.target.value);
          controller.keepPrivate(!e.target.value.trim());
        }}
        className="min-h-16 resize-none rounded-xl bg-card text-foreground"
      />
      {left <= SHOW_LEFT_FROM && <p className="text-caption text-foreground">{t("doubts.charsLeft", { count: left })}</p>}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p role="status" className="text-body text-foreground">
          {aside?.status === "sending" && t("doubts.private.sending")}
          {aside?.status === "sent" && !text && t("doubts.private.sent")}
        </p>
        {/* One at a time: how the last one stands could not be told any more. */}
        <PanelButton type="submit" disable={!text.trim() || aside?.status === "sending"} className="min-h-11 min-w-24 gap-2 px-4">
          <PaperPlaneRight size={16} weight="fill" />
          {t("doubts.private.send")}
        </PanelButton>
      </div>
    </form>
  );
};

const newestFirst = (a: OwnQuestion, b: OwnQuestion): number => b.at - a.at;

/** What they wrote under a private message, when it did not get there. */
const asideFailed = ({ aside }: ClassDoubts): OutgoingDoubt | null => (aside?.status === "not_taken" || aside?.status === "refused" ? aside : null);

/** Something they wrote that did not arrive, and that they were not told of yet. What is private comes first. */
export function lostUnseen(doubts: ClassDoubts): (OutgoingDoubt & { ref: string }) | null {
  const { outgoing } = doubts;
  const lost = [asideFailed(doubts), outgoing?.status === "not_taken" ? outgoing : null];
  return lost.find((sent): sent is OutgoingDoubt & { ref: string } => sent?.ref !== undefined && !sent.seen) ?? null;
}

/**
 * What a learner in trouble is told, what a person wrote back, and the way to write more: one card, however many
 * messages it is about. Their own words are not on the screen any more, and what is from a while ago opens with
 * a tap: somebody may be looking over their shoulder. Shut while their screen is shared in a meeting: the whole class
 * would read it. `write`: only while the class is on.
 */
export const PrivateReplies: React.FC<{ controller: AiClassController; look?: LookAt | null; follow?: Follow; write?: PrivateDraft }> = ({
  controller, look = null, follow = STAY, write,
}) => {
  const { t } = useTranslation("aiClass");
  const { own, privately } = controller.state.doubts;
  // Also when the card was put away before that, or the class is over.
  const failed = asideFailed(controller.state.doubts);
  const rows = own.filter((q) => q.state === "care" && !q.closed).reverse();
  const ids = rows.map((q) => q.id);
  const open = rows.filter((q) => !q.folded);
  const replies = open.filter((q) => q.answer).sort(newestFirst);
  const told = [...new Set(open.map((q) => q.say).filter((say): say is string => !!say))];
  const box = useLookedAt<HTMLElement>(look, failed?.about ? [...ids, failed.about] : ids);
  useFollowed(box, ids, open.map((q) => `${q.id} ${q.answer ?? ""}`).join(" "), follow);
  const unseen = open.filter((q) => q.unread).map((q) => q.id);
  if (failed?.ref && !failed.seen) unseen.push(failed.ref);
  const shut = othersMaySee(controller);
  const words = useSeen<HTMLDivElement>(unseen.length > 0 && !shut && inView(controller), () => unseen.forEach((id) => controller.readAnswer(id)));
  if (rows.length === 0 && !failed) return null;
  // An older server has the class now: it would put what they write on the class's list.
  const canWrite = write !== undefined && privately;
  const { ref } = failed ?? {};
  const close = () => {
    write?.setText("");
    (rows.length > 0 ? ids : [failed?.about ?? ""]).forEach((id) => controller.closeAnswer(id));
  };
  const card = (inside: React.ReactNode) => (
    <section
      ref={box}
      tabIndex={-1}
      aria-label={t("doubts.private.title")}
      className="flex flex-col gap-3 rounded-xl border border-border bg-muted p-3 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
    >
      <p className="flex items-center gap-2 text-caption font-semibold text-foreground">
        <Lock size={14} weight="fill" className="shrink-0" aria-hidden="true" />
        {t("doubts.private.title")}
      </p>
      {inside}
    </section>
  );
  if (shut) return card(<p role="status" className="text-body text-foreground">{t("assist.private.sharing")}</p>);
  return card(
    <>
      <div ref={words} aria-live="polite" className="flex flex-col gap-3">
        {failed && (
          <div className="flex flex-wrap items-center gap-x-2">
            <p className="text-body font-semibold text-foreground">
              {t(failed.status === "refused" ? "doubts.private.refused" : "doubts.private.notTaken")}
            </p>
            {canWrite && ref !== undefined && failed.status === "not_taken" && (
              <PanelButton type="button" buttonType="text" onClick={() => controller.tryAgain(ref)} className="min-h-11 min-w-0 px-1">
                {t("retry")}
              </PanelButton>
            )}
          </div>
        )}
        {replies.map((q) => (
          <div key={q.id} className="flex flex-col gap-0.5">
            <p className="text-caption font-semibold text-foreground">{q.name ? t("doubts.own.byStaff", { name: q.name }) : t("teacher")}</p>
            <p className="break-words text-body text-foreground">{q.answer}</p>
          </div>
        ))}
        {told.map((say) => (
          <Told key={say} text={say} />
        ))}
      </div>
      {canWrite && open[0] && <WriteBack controller={controller} about={open[0].id} {...write} />}
      <div className="flex flex-wrap gap-2">
        {open.length < rows.length && (
          <PanelButton type="button" onClick={controller.openPrivate} className="min-h-11 min-w-24 px-4">
            {t(open.length > 0 ? "doubts.private.earlier" : "notice.read")}
          </PanelButton>
        )}
        <PanelButton type="button" buttonType="secondary" onClick={close} className="min-h-11 min-w-0 px-4">
          {t("doubts.private.close")}
        </PanelButton>
      </div>
    </>,
  );
};

/** Something was written to this learner, or did not arrive, and they have not seen it: a line above the class, with the way there. */
export const AnswerStrip: React.FC<{ controller: AiClassController; teacherName: string; onLook(id: string): void }> = ({
  controller, teacherName, onLook,
}) => {
  const { t } = useTranslation("aiClass");
  const { state } = controller;
  const shut = othersMaySee(controller);
  const unread = state.doubts.own.filter((q) => q.unread && !q.closed && !(shut && q.state === "care"));
  const lost = lostUnseen(state.doubts);
  const next = unread.find((q) => q.state === "care") ?? unread.at(-1);
  // What was written, not when: the same words told once more are no news.
  const key = lost ? lost.ref : next ? `${next.id} ${next.answer ?? ""}` : null;
  const [due, setDue] = useState<string | null>(null);
  useEffect(() => {
    if (key === null) return;
    const timer = window.setTimeout(() => setDue(key), STRIP_AFTER_MS);
    return () => window.clearTimeout(timer);
  }, [key]);
  const moment = stageMoment(state);
  // Neither a question that runs against the clock nor their own turn to speak is the time for it.
  if (key === null || due !== key || moment === "question" || moment === "my_turn") return null;
  if (lost) {
    // To send it again is of no use when it was refused (beside the box stands why), or when an older server has the
    // class now, which knows of nothing private.
    const { ref, about } = lost;
    const useless = lost.status === "refused" || (about !== undefined && !state.doubts.privately);
    return (
      <Strip
        icon={<Warning size={18} weight="fill" className="shrink-0 text-warning-600" />}
        action={
          <PanelButton type="button" onClick={() => (useless ? onLook(about ?? ref) : controller.tryAgain(ref))} className="min-h-11 min-w-24">
            {t(useless ? "notice.read" : "retry")}
          </PanelButton>
        }
      >
        {t("notice.notSent")}
      </Strip>
    );
  }
  if (!next) return null;
  const name = next.by === "staff" ? (next.name ?? t("teacher")) : teacherName;
  return (
    <Strip
      tone="news"
      icon={<ChatCircleDots size={18} weight="fill" className="shrink-0 text-primary-500" />}
      action={
        <PanelButton type="button" onClick={() => onLook(next.id)} className="min-h-11 min-w-24">
          {t("notice.read")}
        </PanelButton>
      }
    >
      {next.state === "care"
        ? t(next.answer ? "notice.answerPrivate" : "notice.notePrivate") // not everything they are told is a person's reply
        : t(next.mine === false ? "notice.answerVoted" : "notice.answerMine", { name })}
    </Strip>
  );
};
