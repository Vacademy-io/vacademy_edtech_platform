import type { ClassPrivateMessage, ClassSummary, ClassSummaryDoubt } from "@/lib/ai-class/protocol";

import { percentOf } from "./format";

export interface SummaryView {
  came: number;
  /** In the class for at least half of it. */
  stayed: number;
  lengthMs: number;
  /** null when it was not kept. */
  liveMs: number | null;
  /** Of the marked answers given, how many percent were right; null when there were none. */
  right: number | null;
  /** Questions learners asked (without those staff took off the list). */
  asked: number;
  /** ... the ones still to be answered by a person, most wanted first ... */
  open: ClassSummaryDoubt[];
  /** ... and of those the ones the class never saw: kept back from it, or an answer in writing that was still not clear. */
  kept: ClassSummaryDoubt[];
  /** Dealt with in writing, by the AI teacher or by staff. */
  written: ClassSummaryDoubt[];
  /** Learners' private messages. `items`: null for somebody who may not read them. `open` = nobody has seen to it. */
  private: { n: number; items: (ClassPrivateMessage & { open: boolean })[] | null };
  topics: NonNullable<ClassSummary["topics"]>;
  /** Where the class stopped, for a class whose topics were not kept one by one. */
  stoppedAt: { topic: number; count: number; title: string } | null;
  /** `weak`: fewer than half of the answers were right. */
  rounds: { id: string; prompt: string; answered: number; correct: number; weak: boolean }[];
  learners: NonNullable<ClassSummary["learners"]>;
}

/** What the summary of a class says, from the server's report. No words here, so it is tested alone. */
export function summaryView(summary: ClassSummary): SummaryView {
  const learners = summary.learners ?? [];
  const lengthMs = Math.max(0, (summary.ended_at_ms ?? 0) - (summary.started_at_ms ?? 0));
  const rounds = (summary.rounds ?? []).filter((r) => r.graded).map((r) => {
    const [answered, correct] = [r.answered ?? 0, r.correct ?? 0];
    return { id: r.round_id, prompt: r.prompt, answered, correct, weak: answered > 0 && correct * 2 < answered };
  });
  const answered = rounds.reduce((n, r) => n + r.answered, 0);
  const doubts = (summary.doubts ?? []).filter((d) => !d.removed);
  const waiting = doubts.filter((d) => !d.answered).sort((a, b) => b.votes - a.votes);
  const { progress } = summary;
  return {
    came: learners.length,
    stayed: learners.filter((l) => l.result !== null && l.result.present_ms * 2 >= lengthMs).length,
    lengthMs,
    liveMs: summary.live_ms ?? null,
    right: answered > 0 ? percentOf(rounds.reduce((n, r) => n + r.correct, 0), answered) : null,
    asked: doubts.length,
    open: waiting.filter((d) => !d.held && !d.again),
    kept: waiting.filter((d) => d.held || d.again),
    written: doubts.filter((d) => d.answered && d.answer && (d.answer_by === "ai" || d.answer_by === "staff")),
    private: {
      n: summary.private?.n ?? 0,
      items: summary.private?.items?.map((m) => ({ ...m, open: !m.answer && !m.care_by })) ?? null,
    },
    topics: summary.topics ?? [],
    stoppedAt: !summary.topics && progress && progress.topic_count > 0
      ? { topic: Math.min(progress.topic_index + 1, progress.topic_count), count: progress.topic_count, title: progress.topic_title }
      : null,
    rounds,
    learners,
  };
}
