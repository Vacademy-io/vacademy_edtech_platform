import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";

import { tidied, type ClassState } from "@/lib/ai-class/class-state";
import { inView, type AiClassController, type ClassAssist } from "@/lib/ai-class/controller";
import type { DeskDoubt, DeskTaken, WrittenAnswer } from "@/lib/ai-class/protocol";

import type { QuestionForm } from "./quick-question";

/** No sign of a reply for this many seconds in which the class could hear this device: whoever wrote it gets it back. */
const SENT_WAIT_S = 8;
/** Pressed so soon after the number on the button has grown from one, it was pressed for that one learner. */
const NOT_READ_MS = 1_000;

type Note = ClassState["controlNote"];

/** What is being written to a learner, with the question as it stands. */
export type Writing = {
  text: string;
  /** Once that is a question (see `forAll`): for everybody who asked it, or for its author alone. */
  all?: boolean;
  /** It was for one learner, and goes to more by itself since then: others have asked the same. */
  grew?: number;
  /**
   * It was sent, and has not been seen to arrive: under which id, in which words, whether for all and what the class was
   * told of that, what whoever asked had been told until then, the teacher's last word before that, and for how many seconds
   * she could have heard it.
   */
  sent?: { id: string; text: string; all: boolean; whom: ReplyTo; had: string | undefined; note: Note; waited: number };
  /** It is here again: the teacher's reason, or "silent" where nothing was heard. (Then it may still arrive.) */
  back?: string;
  /** That it came back has been on this person's screen. */
  seen?: boolean;
  /**
   * Where the keyboard goes as the box appears next: take = into it, for it was asked for; keep = into it, for it was
   * there, and the box stands under another question now; near = to that question, for it was at a button of the box.
   */
  keys?: "take" | "keep" | "near";
} & ({ kind: "open"; row: DeskDoubt } | { kind: "answered"; row: WrittenAnswer } | { kind: "taken"; row: DeskTaken });

type AllWriting = Record<string, Writing>;

export type ReplyTo = Parameters<ClassAssist["replyDoubt"]>[2];

type Reply = Extract<Writing, { kind: "open" | "answered" }>;

/**
 * Whether it is for everybody who asked (true) or for the author alone (false): a question once it was "still not clear"
 * to that one. What was for several until then, or was sent to them, is still for all of them. And what was for the author
 * alone is for nobody else, although somebody may have answered all of them since: it may be personal. Unless whoever
 * writes says otherwise.
 */
const forAll = (what: Reply | null, others = 0): boolean | undefined =>
  what?.all ?? (others > 0 ? (what?.sent?.all ?? (what?.row.to ?? 1) > 1) : undefined);

/**
 * How many learners a reply goes to, which is what its button says; what the class is told of that (it may be "still not
 * clear" to one of them by the time it arrives); and how many `others` get it only when whoever writes says so.
 */
export function goesTo(what: Reply | null, { to, others = 0 }: { to?: number; others?: number }): { count: number; whom: ReplyTo; others: number } {
  const asked = (to || 1) + others;
  const all = forAll(what, others);
  const count = all === false ? 1 : asked;
  return { count, whom: count > 1 ? "all" : asked > 1 ? "one" : undefined, others: all === undefined ? 0 : asked - 1 };
}

export interface DeskWork {
  /** By the question's id. */
  writing: AllWriting;
  write(what: Writing): void;
  /** Send it (`whom`: see `goesTo`). It stays, marked as sent, until there is a sign that it arrived, and is given back when there is none. */
  send(what: Writing, whom?: ReplyTo): void;
  /** Given up. */
  drop(id: string): void;
  /** That it came back is on the screen. */
  saw(id: string): void;
  /** What stands on this page can be seen now. */
  inView: boolean;
  /** The teacher's last word that was said beside what is being written: it need not be said again. */
  told: Note;
  /** Learners' private messages that were opened. */
  opened: string[];
  open(id: string): void;
  /** The lists that were opened or folded, by name. */
  lists: Record<string, boolean>;
  setList(name: string, open: boolean): void;
  /** A question for the whole class is being typed: its form is open. */
  asking: boolean;
  ask(open: boolean): void;
  /** What stands in that form (see `QuickQuestionDialog`); null once it is sent or given up. */
  asked: { current: QuestionForm | null };
}

/** Sent, and there is no sign yet of what came of it. */
export const onItsWay = (what: Writing | null): boolean => what?.sent !== undefined && what.back === undefined;

/** How many private messages are open, or how many of the other questions. Only the first of each are listed. */
export function openOnDesk(desk: ClassState["desk"], priv: boolean): number {
  if (!desk) return 0;
  const { doubts, doubts_open: all, private_open: theirs = doubts.filter((row) => row.care).length } = desk;
  return priv ? theirs : all - theirs;
}

/** The question as the class has it now, under any number it has had: on the desk, or answered in writing. */
function inClass(id: string, { answers, desk }: Pick<ClassState, "answers" | "desk">) {
  const its = (d: { id: string; was?: string[] }) => d.id === id || d.was?.includes(id);
  return { row: desk?.doubts.find(its), item: answers?.items.find(its) };
}

/** `what`, about a question that so many have asked. The same object when it was so already. */
function reaching<W extends Reply>(what: W, all: boolean | undefined, to?: number, others?: number): W {
  const { row } = what;
  return row.to === to && row.others === others && what.all === all ? what : { ...what, all, row: { ...row, to, others } };
}

/**
 * Where the question stands now that something is being written about it: it may have joined another one (`free`: nothing
 * is being written about that one), have turned private, or be back on the desk because its answer was "still not clear".
 * It is kept as it stands, or stood last, with as many as a reply reaches. `keys`: for a box that moves with it.
 */
function placed(what: Writing, id: string, state: ClassState, keys: Writing["keys"], free: (id: string) => boolean): Writing {
  const { desk } = state;
  if (!desk || what.kind === "taken" || (what.kind === "open" && what.row.care)) return what;
  const taken = desk.taken?.find((message) => message.id === id);
  if (taken) return { ...what, kind: "taken", row: taken, all: undefined, keys: undefined };
  const { row, item } = inClass(id, state);
  // What was answered stays in that list, until a person is needed for it again.
  const now = what.kind === "open" || row?.again || row?.care ? (row ?? item) : item;
  if (!now) return what;
  const joined = now.id !== id;
  if (joined && (!free(now.id) || row?.care || (what.kind === "open" && !row))) {
    // The box stays where it is. To the class its question and the one it has joined are one, of another learner: from here
    // nobody can be written to alone.
    return reaching(what, undefined, (now.to ?? 1) + (now.others ?? 0));
  }
  // Once it has joined another learner's, it is for all who asked: whoever it was begun for is among the `others` there.
  const all = joined ? (now.others ? true : undefined) : forAll(what, now.others);
  if (row && now === row) {
    if (row.care) return { ...what, kind: "open", row, all: undefined, keys: undefined };
    if (joined || what.kind === "answered") return { ...what, kind: "open", row, all, keys };
    return row === what.row && all === what.all ? what : { ...what, row, all };
  }
  if (item && what.kind === "answered") return item === what.row && all === what.all ? what : { ...what, row: item, all };
  return reaching(what, all, now.to, now.others);
}

/** Whoever writes to one learner may be writing something personal: they are told when it goes to more. */
function told(now: Writing, before: Writing): Writing {
  const reached = (what: Writing) => (what.kind === "taken" ? 1 : goesTo(what, what.row).count);
  return now !== before && reached(before) === 1 && reached(now) > 1 ? { ...now, grew: Date.now() } : now;
}

/** What is being written, after the class has said how its questions stand. (`at`: the box they are at.) The same object when nothing changes. */
function afterNews(all: AllWriting, state: ClassState, at: { id: string | undefined; keys: Writing["keys"] }): AllWriting {
  const { answers, desk, controlNote } = state;
  const theirs: { id: string; answer?: string; was?: string[]; others?: number; read?: boolean }[] = [
    ...(answers?.items ?? []).filter((item) => item.who === "staff"),
    ...(desk?.taken ?? []),
    // It was read already, and is "still not clear".
    ...(desk?.doubts ?? []).map(({ id, before, was }) => ({ id, answer: before, was, read: true })),
  ];
  // Word for word: "x is 5." and "x is -5." are two answers. That what they had already is not clear says nothing of one in
  // the same words; and one that was for the others too has arrived when none of them is without it.
  const arrived = (sent: NonNullable<Writing["sent"]>, id: string) =>
    theirs.some(
      ({ id: its, answer, was, others, read }) =>
        (its === id || was?.includes(id)) && answer !== undefined && tidied(answer) === tidied(sent.text) &&
        !(read ? answer === sent.had : sent.all && others),
    );
  const next: AllWriting = {};
  let changed = false;
  for (const [id, what] of Object.entries(all)) {
    const { sent } = what;
    if (sent && arrived(sent, id)) {
      changed = true;
      // What they made of it since is not sent yet.
      if (tidied(what.text) !== tidied(sent.text) || (what.all && !sent.all)) next[id] = { ...what, sent: undefined, back: undefined };
    } else if (sent && controlNote?.reason && controlNote !== sent.note && controlNote.doubtId === sent.id && !(controlNote.reason === "more" && sent.whom === "all")) {
      // (What is for all who asked never comes back for being more: that is about an earlier press, for the one.)
      changed = true;
      const { reason, to } = controlNote;
      // The number is said with it: the question may be on no list any more.
      const now = to === undefined || what.kind === "taken" ? what : told(reaching(what, what.all, to), what);
      next[id] = { ...now, sent: undefined, back: reason, seen: false };
    } else {
      // Two that were written about may have become one: each keeps its own words, and its place.
      const now = told(placed(what, id, state, at.id === id ? at.keys : undefined, (its) => !all[its] && !next[its]), what);
      next[now.row.id] = now;
      changed ||= now !== what;
    }
  }
  return changed ? next : all;
}

/** Another second in which the class could hear this device, and said nothing of what was sent. */
const aSecondLater = (all: AllWriting): AllWriting =>
  Object.fromEntries(
    Object.entries(all).map(([id, what]) => {
      if (!what.sent || what.back) return [id, what];
      const waited = what.sent.waited + 1;
      return [id, { ...what, sent: { ...what.sent, waited }, ...(waited >= SENT_WAIT_S ? { back: "silent", seen: false } : {}) }];
    }),
  );

/**
 * What whoever runs the class has begun on learners' questions. Held above their panel: on a phone it goes
 * away with its sheet, and half an answer must not go with it. Nor is one gone because it was sent: the
 * question may have been dealt with by then, or the line may have broken.
 */
export function useDeskWork(controller: AiClassController): DeskWork {
  const { assist, heard, state } = controller;
  const { answers, controlNote, desk } = state;
  const [writing, setWriting] = useState<AllWriting>({});
  const [opened, setOpened] = useState<string[]>([]);
  const [lists, setLists] = useState<Record<string, boolean>>({});
  const [told, setTold] = useState<Note>(null);
  const [asking, setAsking] = useState(false);
  const asked = useRef<QuestionForm | null>(null);
  const ask = useCallback((on: boolean) => {
    if (!on) asked.current = null;
    setAsking(on);
  }, []);
  const write = useCallback((what: Writing) => setWriting((all) => ({ ...all, [what.row.id]: what })), []);
  const drop = useCallback((id: string) => setWriting((all) => Object.fromEntries(Object.entries(all).filter(([key]) => key !== id))), []);
  const saw = useCallback(
    (id: string) => setWriting((all) => (all[id]?.back && !all[id].seen ? { ...all, [id]: { ...all[id], seen: true } } : all)),
    [],
  );
  const open = useCallback((id: string) => setOpened((ids) => (ids.includes(id) ? ids : [...ids, id])), []);
  const setList = useCallback((name: string, on: boolean) => setLists((now) => ({ ...now, [name]: on })), []);
  const { replyDoubt } = assist;
  const send = useCallback(
    (what: Writing, whom?: ReplyTo) => {
      const { row, text, grew } = what;
      if (!text.trim()) return;
      if (grew !== undefined && whom === "all" && Date.now() - grew < NOT_READ_MS) {
        // From here again: neither the second half of a double press nor a key held down says that it was read.
        write({ ...what, grew: Date.now(), back: "more", seen: false });
        return;
      }
      replyDoubt(row.id, text, whom);
      const its = inClass(row.id, { answers, desk });
      const had = its.row?.before ?? its.item?.answer;
      const all = whom === "all" || what.all === true;
      write({ ...what, back: undefined, sent: { id: row.id, text, all, whom, had, note: controlNote, waited: 0 } });
    },
    [replyDoubt, write, controlNote, desk, answers],
  );

  // Also as something is sent: it may have arrived before, without a sign. Before the screen can be pressed: a button that
  // has just come to say "4 learners" must not take a press for the one.
  useLayoutEffect(() => {
    const el = document.activeElement;
    const id = el?.closest<HTMLElement>("form[data-reply]")?.dataset.reply;
    setWriting((all) => afterNews(all, state, { id, keys: el?.matches("textarea") ? "keep" : "near" }));
    // eslint-disable-next-line react-hooks/exhaustive-deps -- of the whole state only these say anything about a reply
  }, [answers, controlNote, desk, writing]);

  const about = controlNote?.doubtId;
  const beside = about !== undefined && Object.values(writing).some(({ row, sent }) => row.id === about || sent?.id === about);
  useEffect(() => {
    if (beside) setTold(controlNote);
  }, [beside, controlNote]);

  // While nobody can hear this device a reply is still on its way.
  const waits = Object.values(writing).some((what) => what.sent && !what.back);
  useEffect(() => {
    if (!waits || !heard) return;
    const clock = window.setInterval(() => setWriting(aSecondLater), 1_000);
    return () => window.clearInterval(clock);
  }, [waits, heard]);

  const said = beside ? controlNote : told;
  const shown = inView(controller);
  return useMemo(
    () => ({ writing, write, send, drop, saw, inView: shown, told: said, opened, open, lists, setList, asking, ask, asked }),
    [writing, write, send, drop, saw, shown, said, opened, open, lists, setList, asking, ask],
  );
}

/**
 * The rows to show. While something is being written, nothing changes its place under that hand, and a row
 * being written about stays even when it has gone from the list (`kept`); new ones go to the end.
 */
export function steadyRows<T extends { id: string }>(now: T[], kept: T[], order: string[]): T[] {
  if (kept.length === 0) return now;
  const all = [...now, ...kept.filter((row) => !now.some((r) => r.id === row.id))];
  const place = (row: T) => {
    const at = order.indexOf(row.id);
    return at < 0 ? order.length : at;
  };
  return all.sort((a, b) => place(a) - place(b));
}
