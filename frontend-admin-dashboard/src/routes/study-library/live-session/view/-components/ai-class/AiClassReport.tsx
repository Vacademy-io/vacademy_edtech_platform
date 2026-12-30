import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { PlayCircle } from '@phosphor-icons/react';
import { Skeleton } from '@/components/ui/skeleton';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { LoadProblem } from '../../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../../-components/ai-class/useAiClassText';
import { useHostJoin } from '../../../-hooks/useHostJoin';
import {
    useAiClassReport,
    type AiClassDoubt,
    type AiClassGivenReport,
    type AiClassPrivateMessage,
    type AiClassReport as Report,
} from '../../../-services/ai-class';
import {
    endReasonKey,
    heldBack,
    needsAnswer,
    refusalSentence,
    sortDoubts,
    wholeMinutes,
} from '../../../-utils/ai-class';
import { AiClassLearnersTable } from './AiClassLearnersTable';
import { AiClassQuestions } from './AiClassQuestions';

/** A time as staff read it: in the class's own timezone, whatever the browser is set to. */
export const useClassTime = (timezone?: string | null) => {
    const { i18n } = useTranslation();
    return useMemo(() => {
        const style = { dateStyle: 'medium', timeStyle: 'short' } as const;
        let format: Intl.DateTimeFormat;
        try {
            format = new Intl.DateTimeFormat(i18n.language, {
                ...style,
                timeZone: timezone || undefined,
            });
        } catch {
            // A timezone this browser does not know: its own is better than no page.
            format = new Intl.DateTimeFormat(i18n.language, style);
        }
        return (ms: number) => format.format(ms);
    }, [i18n.language, timezone]);
};

interface AiClassReportProps {
    scheduleId: string;
    timezone?: string | null;
    creditsPerMinute?: number;
}

/** How one class went, or where it stands. Loads itself, and keeps up while the class runs. */
export function AiClassReport({ scheduleId, ...rest }: AiClassReportProps) {
    const { t } = useAiClassText();
    const { data, error, isPending, refetch, dataUpdatedAt } = useAiClassReport(scheduleId);
    const { runAiClass } = useHostJoin();

    return (
        <section className="flex flex-col gap-4 border-t border-neutral-200 pt-6">
            <h3 className="text-subtitle font-semibold text-neutral-700">{t('report.title')}</h3>
            {isPending ? (
                <div role="status" aria-label={t('report.loading')} className="flex flex-col gap-3">
                    <Skeleton className="h-6 w-1/2" />
                    <Skeleton className="h-24 w-full" />
                </div>
            ) : data ? (
                <AiClassReportView
                    report={data}
                    now={dataUpdatedAt}
                    onWatch={() => void runAiClass(scheduleId)}
                    {...rest}
                />
            ) : (
                <LoadProblem
                    text={refusalSentence(error) ?? t('report.loadFailed')}
                    onRetry={() => void refetch()}
                />
            )}
        </section>
    );
}

interface AiClassReportViewProps {
    report: Report;
    /** When the report was read, for "so far" of a class that is still running. */
    now: number;
    timezone?: string | null;
    creditsPerMinute?: number;
    /** Opens the class to be watched again. */
    onWatch?: () => void;
}

export function AiClassReportView({
    report,
    now,
    timezone,
    creditsPerMinute,
    onWatch,
}: AiClassReportViewProps) {
    const { t, duration } = useAiClassText();
    const classTime = useClassTime(timezone);

    if (report.state === 'not_given') {
        const startsAt = report.starts_at_ms;
        return (
            <StatusLines title={t('report.notGiven')}>
                {startsAt === null
                    ? null
                    : t(startsAt > now ? 'report.startsAt' : 'report.startedAt', {
                          when: classTime(startsAt),
                      })}
            </StatusLines>
        );
    }
    if (report.state === 'open') {
        return (
            <div className="flex flex-col gap-6">
                <PrivateMessages messages={report.private} />
                <StatusLines title={t('report.open')}>
                    {t('report.waiting', { count: report.learners.length })}
                </StatusLines>
            </div>
        );
    }
    if (report.state === 'live') {
        const soFar = report.started_at_ms === null ? 0 : wholeMinutes(now - report.started_at_ms);
        return (
            <div className="flex flex-col gap-6">
                <PrivateMessages messages={report.private} />
                <div className="flex flex-col gap-2">
                    <StatusChip
                        text={t('report.live')}
                        textSize="text-caption"
                        status="SUCCESS"
                        showIcon={false}
                    />
                    <p className="text-body text-neutral-700">
                        {t('report.liveSoFar', { minutes: duration(soFar) })}
                    </p>
                    {report.progress?.topic_title ? (
                        <p className="text-body text-neutral-600">
                            {t('report.liveTopic', { topic: report.progress.topic_title })}
                        </p>
                    ) : null}
                </div>
            </div>
        );
    }
    return (
        <div className="flex flex-col gap-6">
            <PrivateMessages messages={report.private} />
            <Summary report={report} classTime={classTime} creditsPerMinute={creditsPerMinute} />
            {report.recorded && onWatch ? (
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    className="self-start"
                    onClick={onWatch}
                >
                    <PlayCircle size={18} />
                    {t('report.watch')}
                </MyButton>
            ) : null}
            <Podium podium={report.podium} />
            <AiClassQuestions rounds={report.rounds} />
            <Block title={t('report.learners')}>
                <AiClassLearnersTable learners={report.learners} />
            </Block>
            <Doubts doubts={report.doubts} chat={report.chat ?? 0} />
        </div>
    );
}

function StatusLines({ title, children }: { title: string; children: React.ReactNode }) {
    return (
        <div className="rounded-md border border-neutral-200 bg-neutral-50 p-4">
            <p className="text-body font-semibold text-neutral-700">{title}</p>
            {children ? <p className="text-body text-neutral-600">{children}</p> : null}
        </div>
    );
}

function Block({ title, children }: { title: string; children: React.ReactNode }) {
    return (
        <section className="flex min-w-0 flex-col gap-3">
            <h4 className="text-body font-semibold text-neutral-700">{title}</h4>
            {children}
        </section>
    );
}

function Summary({
    report,
    classTime,
    creditsPerMinute,
}: {
    report: AiClassGivenReport;
    classTime: (ms: number) => string;
    creditsPerMinute?: number;
}) {
    const { t, minutes, duration, credits } = useAiClassText();
    const { started_at_ms: startedAt, ended_at_ms: endedAt, progress } = report;
    const when = startedAt ?? report.class.starts_at_ms;
    const charged = report.minutes_charged;

    const lesson = () => {
        if (report.completed) return t('report.lessonDone');
        if (!progress || progress.percent <= 0) return t('report.lessonNone');
        return progress.topic_title
            ? t('report.lessonPartly', { percent: progress.percent, topic: progress.topic_title })
            : t('report.lessonPercent', { percent: progress.percent });
    };

    const facts: [string, string | null][] = [
        [t('report.when'), when === null ? null : classTime(when)],
        [
            t('report.length'),
            startedAt === null || endedAt === null
                ? null
                : duration(wholeMinutes(endedAt - startedAt)),
        ],
        [
            t('report.charged'),
            creditsPerMinute === undefined
                ? minutes(charged)
                : t('report.chargedValue', {
                      minutes: minutes(charged),
                      credits: credits(charged * creditsPerMinute),
                  }),
        ],
        [t('report.attended'), t('report.attendedCount', { count: report.learners.length })],
        [t('report.lesson'), lesson()],
        [t('report.ended'), t(`report.endReason.${endReasonKey(report.end_reason)}`)],
    ];

    return (
        <dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {facts.map(([label, value]) =>
                value === null ? null : (
                    <div key={label} className="min-w-0">
                        <dt className="text-caption text-neutral-500">{label}</dt>
                        <dd className="text-body font-semibold text-neutral-700">{value}</dd>
                    </div>
                )
            )}
        </dl>
    );
}

function Podium({ podium }: { podium: AiClassGivenReport['podium'] }) {
    const { t, points } = useAiClassText();
    return (
        <Block title={t('report.podium')}>
            {podium.length === 0 ? (
                <p className="text-body text-neutral-500">{t('report.podiumNone')}</p>
            ) : (
                <ol className="grid gap-3 sm:grid-cols-3">
                    {podium.map((place, index) => (
                        <li
                            key={`${place.rank}-${index}`}
                            className="flex items-center gap-3 rounded-md border border-neutral-200 p-3"
                        >
                            <span
                                aria-label={t('report.place', { rank: place.rank })}
                                className="flex size-8 shrink-0 items-center justify-center rounded-full bg-primary-50 text-body font-semibold text-primary-500"
                            >
                                {place.rank}
                            </span>
                            <div className="min-w-0">
                                <p className="truncate text-body font-semibold text-neutral-700">
                                    {place.name}
                                </p>
                                <p className="text-caption text-neutral-500">
                                    {points(place.points)}
                                </p>
                            </div>
                        </li>
                    ))}
                </ol>
            )}
        </Block>
    );
}

/**
 * From learners who may need help: before anything else, also while the class is still running, and
 * in words only for those who may read them.
 */
function PrivateMessages({ messages }: { messages: AiClassGivenReport['private'] }) {
    const { t } = useAiClassText();
    if (!messages || messages.n === 0) return null;
    return (
        <section className="flex min-w-0 flex-col gap-3 rounded-md border border-warning-200 bg-warning-50 p-4">
            <h4 className="text-body font-semibold text-neutral-700">
                {t('report.private.title', { count: messages.n })}
            </h4>
            {messages.items === null ? null : (
                <ul className="flex flex-col gap-3">
                    {messages.items.map((message, index) => (
                        <PrivateMessage key={`${index} ${message.id}`} message={message} />
                    ))}
                </ul>
            )}
            {/* A date that was put off had a class before, run by somebody else. */}
            {(messages.items?.length ?? 0) < messages.n ? (
                <p className="text-body text-neutral-600">{t('report.private.hidden')}</p>
            ) : null}
        </section>
    );
}

function PrivateMessage({ message }: { message: AiClassPrivateMessage }) {
    const { t } = useAiClassText();
    const { answer, answer_name: replied, care_by: careBy } = message;
    const seenTo = answer
        ? t('report.private.answer', { name: replied || t('report.staff'), text: answer })
        : careBy
          ? t('report.private.care', { name: careBy })
          : null;
    return (
        <li className="flex flex-col gap-1 rounded-md border border-neutral-200 bg-white p-3">
            <p className="break-words text-body text-neutral-700">{message.text}</p>
            <p className="text-caption text-neutral-500">
                {t('report.askedBy', { name: message.by_name })}
            </p>
            {seenTo ? (
                <p className="break-words text-body text-neutral-700">{seenTo}</p>
            ) : (
                <p className="text-body font-semibold text-neutral-700">
                    {t('report.private.open')}
                </p>
            )}
        </li>
    );
}

/** Where a doubt stands: to be answered by staff, answered (aloud or in writing), or held back by the check. */
function DoubtChip({ doubt }: { doubt: AiClassDoubt }) {
    const { t } = useAiClassText();
    const inWriting = doubt.answer_by === 'ai' || doubt.answer_by === 'staff';
    const [text, status] = heldBack(doubt)
        ? ([t('report.heldBack'), 'INFO'] as const)
        : needsAnswer(doubt)
          ? ([t('report.needsAnswer'), 'WARNING'] as const)
          : ([
                t(inWriting ? 'report.answeredInWriting' : 'report.answeredInClass'),
                'SUCCESS',
            ] as const);
    return <StatusChip text={text} textSize="text-caption" status={status} showIcon={false} />;
}

/** What was answered, and by whom; for one that was still not clear, that too. */
function DoubtAnswer({ doubt }: { doubt: AiClassDoubt }) {
    const { t } = useAiClassText();
    if (!doubt.answer) return null;
    const name = doubt.answer_name || t('report.staff');
    const who =
        doubt.answer_by === 'staff'
            ? t(doubt.corrected ? 'report.correctedBy' : 'report.answeredBy', { name })
            : t('report.answeredByAi');
    return (
        <div className="mt-2 rounded-md bg-neutral-50 p-2">
            <p className="text-caption font-semibold text-neutral-600">{who}</p>
            <p className="break-words text-body text-neutral-700">{doubt.answer}</p>
            {needsAnswer(doubt) ? (
                <p className="text-caption font-semibold text-neutral-700">
                    {t('report.stillNotClear')}
                </p>
            ) : null}
        </div>
    );
}

function Doubts({ doubts, chat }: { doubts: AiClassDoubt[]; chat: number }) {
    const { t } = useAiClassText();
    const listed = sortDoubts(doubts);
    return (
        <Block title={t('report.doubts')}>
            {listed.length === 0 ? (
                <p className="text-body text-neutral-500">{t('report.doubtsNone')}</p>
            ) : (
                <ul className="flex flex-col gap-3">
                    {listed.map((doubt) => (
                        <li
                            key={doubt.id}
                            className="flex flex-col gap-2 rounded-md border border-neutral-200 p-3 sm:flex-row sm:items-start sm:justify-between"
                        >
                            <div className="min-w-0">
                                <p className="break-words text-body text-neutral-700">
                                    {doubt.text}
                                </p>
                                <p className="flex flex-wrap gap-x-3 text-caption text-neutral-500">
                                    <span>{t('report.askedBy', { name: doubt.by_name })}</span>
                                    {doubt.spoken ? <span>{t('report.askedAloud')}</span> : null}
                                    {doubt.votes > 0 ? (
                                        <span>{t('report.votes', { count: doubt.votes })}</span>
                                    ) : null}
                                    {doubt.passed && needsAnswer(doubt) ? (
                                        <span>{t('report.passed')}</span>
                                    ) : null}
                                    {heldBack(doubt) ? (
                                        <span>{t('report.heldBackHint')}</span>
                                    ) : doubt.waiting && needsAnswer(doubt) ? (
                                        <span>{t('report.notChecked')}</span>
                                    ) : null}
                                </p>
                                <DoubtAnswer doubt={doubt} />
                            </div>
                            <div className="shrink-0">
                                <DoubtChip doubt={doubt} />
                            </div>
                        </li>
                    ))}
                </ul>
            )}
            {chat > 0 ? (
                <p className="text-caption text-neutral-500">{t('report.chat', { count: chat })}</p>
            ) : null}
        </Block>
    );
}
