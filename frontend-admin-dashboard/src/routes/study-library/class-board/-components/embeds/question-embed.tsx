import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { CheckCircle } from '@phosphor-icons/react';
import DOMPurify from 'dompurify';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import {
    boardQuestionsOf,
    clampQuestionIndex,
    optionLetter,
} from '@/components/common/class-board/board-question';
import { withEmbedState } from '@/components/common/class-board/board-scene';
import type { QuestionEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';
import { useBoardSlide } from '../use-board-slide';
import { EmbedFailed, EmbedLoading } from './embed-states';

/** Rich text from the slide, made safe to put in the page. */
function RichText({ html, className }: { html: string; className?: string }) {
    const clean = useMemo(() => DOMPurify.sanitize(html), [html]);
    // eslint-disable-next-line react/no-danger
    return <div className={className} dangerouslySetInnerHTML={{ __html: clean }} />;
}

/**
 * A question (or a quiz, one question at a time) on the board: large and
 * readable, with the answer shown only when the teacher reveals it from the
 * strip. Read-only — nothing is answered or submitted here. The saved
 * position is the question and whether its answer is showing.
 */
export function QuestionEmbed({ id, data }: { id: string; data: QuestionEmbedData }) {
    const { t } = useTranslation('classBoard');
    const runtime = useBoardRuntime();
    const { slide, loading, failed } = useBoardSlide(data);
    const questions = useMemo(() => boardQuestionsOf(slide), [slide]);
    const [index, setIndex] = useState(data.state.index);
    const [revealed, setRevealed] = useState(data.state.revealed);
    const dataRef = useRef(data);
    dataRef.current = data;
    const count = questions.length;
    const at = clampQuestionIndex(index, count);
    const question = questions[at];

    const go = useCallback(
        (delta: number) => {
            setIndex((old) => {
                const next = clampQuestionIndex(clampQuestionIndex(old, count) + delta, count);
                // A new question always opens with its answer hidden.
                if (next !== clampQuestionIndex(old, count)) setRevealed(false);
                return next;
            });
        },
        [count]
    );

    useEffect(() => {
        runtime.setControls(id, { step: go, reveal: setRevealed });
        return () => runtime.setControls(id, null);
    }, [id, runtime, go]);

    useEffect(() => {
        if (!count) return;
        runtime.publish(
            id,
            {
                kind: dataRef.current.kind,
                ready: true,
                failed: false,
                current: at + 1,
                total: count,
                atStart: at <= 0,
                atEnd: at >= count - 1,
                playing: false,
                time: 0,
                duration: 0,
                revealed,
                canReveal: !!question?.hasAnswer,
            },
            withEmbedState(dataRef.current, { index: at, revealed }),
            true
        );
    }, [id, runtime, at, count, revealed, question]);

    if (loading) return <EmbedLoading />;
    if (failed || !question) {
        return <EmbedFailed message={t('embed.questionFailed')} title={data.title} />;
    }

    return (
        <div className="vboard-rich flex size-full flex-col gap-4 overflow-y-auto bg-white p-6 text-neutral-700">
            {question.passageHtml && (
                <RichText
                    html={question.passageHtml}
                    className="rounded-lg bg-neutral-100 p-4 text-body"
                />
            )}
            <RichText html={question.html} className="text-h3 font-semibold" />
            {question.options.length > 0 && (
                <ol className="flex flex-col gap-3">
                    {question.options.map((option, i) => {
                        const right = revealed && option.correct;
                        return (
                            <li
                                key={option.id}
                                className={cn(
                                    'flex items-start gap-3 rounded-lg border-2 border-neutral-200 p-3 text-subtitle',
                                    right && 'border-success-500 bg-success-50'
                                )}
                            >
                                <span
                                    className={cn(
                                        'flex size-9 shrink-0 items-center justify-center rounded-full bg-neutral-100 font-semibold',
                                        right && 'bg-success-500 text-white'
                                    )}
                                >
                                    {optionLetter(i)}
                                </span>
                                <RichText html={option.html} className="min-w-0 flex-1 pt-1" />
                                {right && (
                                    <CheckCircle
                                        size={28}
                                        weight="fill"
                                        className="shrink-0 text-success-600"
                                        aria-label={t('embed.correct')}
                                    />
                                )}
                            </li>
                        );
                    })}
                </ol>
            )}
            {revealed && question.answerHtml && (
                <div className="rounded-lg border-2 border-success-500 bg-success-50 p-4">
                    <p className="text-caption font-semibold uppercase text-success-600">
                        {t('embed.answer')}
                    </p>
                    <RichText html={question.answerHtml} className="text-subtitle" />
                </div>
            )}
            {revealed && question.explanationHtml && (
                <div className="rounded-lg bg-neutral-100 p-4">
                    <p className="text-caption font-semibold uppercase text-neutral-500">
                        {t('embed.explanation')}
                    </p>
                    <RichText html={question.explanationHtml} className="text-body" />
                </div>
            )}
        </div>
    );
}
