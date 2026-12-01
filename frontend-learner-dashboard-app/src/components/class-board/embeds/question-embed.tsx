import { useCallback, useEffect, useMemo, useState } from "react";
import DOMPurify from "dompurify";
import { cn } from "@/lib/utils";
import { boardQuestionsOf, clampQuestionIndex, optionLetter } from "../board-question";
import type { QuestionEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { useBoardSlide } from "../use-board-slide";
import { EmbedLoading, UnavailableCard } from "./unavailable-card";

/** Rich text from the slide, made safe to put in the page. */
function RichText({ html, className }: { html: string; className?: string }) {
  const clean = useMemo(() => DOMPurify.sanitize(html), [html]);
  return (
    <div
      // Pictures and tables from the slide stay inside the item.
      className={cn("[&_img]:h-auto [&_img]:max-w-full [&_p]:m-0 [&_table]:max-w-full", className)}
      // eslint-disable-next-line react/no-danger
      dangerouslySetInnerHTML={{ __html: clean }}
    />
  );
}

/**
 * A question (or a quiz, one question at a time) on the board: the question
 * and its options, large and readable. Read-only: nothing can be answered or
 * submitted here, and the answer is not shown — the learner's slide data does
 * not carry it. Opens on the question the teacher left it on.
 */
export function QuestionEmbed({ id, data, runtime }: { id: string; data: QuestionEmbedData; runtime: BoardRuntime }) {
  const { slide, loading, missing } = useBoardSlide(data);
  const questions = useMemo(() => boardQuestionsOf(slide), [slide]);
  const [index, setIndex] = useState(data.state.index);
  const count = questions.length;
  const at = clampQuestionIndex(index, count);
  const question = questions[at];
  const unavailable = !loading && (missing || !question);

  const go = useCallback(
    (delta: number) => setIndex((old) => clampQuestionIndex(clampQuestionIndex(old, count) + delta, count)),
    [count]
  );

  useEffect(() => {
    runtime.setControls(id, { step: go });
    return () => runtime.setControls(id, null);
  }, [id, runtime, go]);

  useEffect(() => {
    if (unavailable) {
      runtime.publish(id, { failed: true, ready: false });
      return;
    }
    if (!count) return;
    runtime.publish(id, {
      ready: true,
      failed: false,
      current: at + 1,
      total: count,
      atStart: at <= 0,
      atEnd: at >= count - 1,
    });
  }, [id, runtime, at, count, unavailable]);

  if (loading) return <EmbedLoading />;
  if (unavailable || !question) return <UnavailableCard title={data.title} />;
  return (
    <div className="flex size-full flex-col gap-4 overflow-y-auto bg-white p-6 text-neutral-700">
      {question.passageHtml && (
        <RichText html={question.passageHtml} className="rounded-lg bg-neutral-100 p-4 text-body" />
      )}
      <RichText html={question.html} className="text-h3 font-semibold" />
      {question.options.length > 0 && (
        <ol className="flex flex-col gap-3">
          {question.options.map((option, i) => (
            <li
              key={option.id}
              className="flex items-start gap-3 rounded-lg border-2 border-neutral-200 p-3 text-subtitle"
            >
              <span className="flex size-9 shrink-0 items-center justify-center rounded-full bg-neutral-100 font-semibold">
                {optionLetter(i)}
              </span>
              <RichText html={option.html} className="min-w-0 flex-1 pt-1" />
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}
