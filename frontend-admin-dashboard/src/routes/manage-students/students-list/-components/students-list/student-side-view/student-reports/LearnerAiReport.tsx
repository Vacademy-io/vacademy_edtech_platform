import { useEffect, useState, type ReactNode } from 'react';
import { format } from 'date-fns';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import remarkBreaks from 'remark-breaks';
import { CircleNotch, Lightbulb, Sparkle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { AiEstimateNote } from '@/components/common/report-visuals/ai-estimate';
import { ReportBlock } from '@/components/common/report-visuals/blocks';
import { REPORT_COLORS, tint } from '@/components/common/report-visuals/palette';
import type { V2ReportData, V2Strength } from '@/types/student-analysis';
import type { ReportFlowItem, ReportSectionMeta } from './report-pages';
import type { LearnerAiReport } from './use-learner-ai-report';

export const AI_REPORT_SECTIONS = [
    'AI_SUMMARY',
    'AI_INSIGHTS',
    'AI_STRENGTHS',
    'AI_NEXT_STEPS',
    'AI_COMMENTS',
    'AI_DETAIL',
] as const;
export type AiReportSection = (typeof AI_REPORT_SECTIONS)[number];

export const AI_REPORT_SECTION_META: Record<AiReportSection, ReportSectionMeta> = {
    AI_SUMMARY: { label: 'AI summary', description: 'How the learner is doing, in plain words.' },
    AI_INSIGHTS: { label: 'What we noticed', description: 'Patterns across marks, classes and study.' },
    AI_STRENGTHS: { label: 'Strengths and focus areas', description: 'What to keep up and what needs work.' },
    AI_NEXT_STEPS: { label: 'Recommended next steps', description: 'What to do next, most important first.' },
    AI_COMMENTS: { label: 'Comments by area', description: 'A remark on each part of the report.' },
    AI_DETAIL: { label: 'Detailed analysis', description: 'The full written analysis and action list.' },
};

const day = (iso: string) => {
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? iso : format(d, 'd MMM yyyy');
};

/** Where the AI analysis stands, with the credits it needs and the button that runs it. */
export const LearnerAiStatusCard = ({
    ai,
    instituteId,
    filtered = false,
}: {
    ai: Pick<LearnerAiReport, 'status' | 'generatedAt' | 'run' | 'earlier' | 'pickEarlier'>;
    instituteId: string;
    /** The report is narrowed to some assessments or classes, or to one of several batches. */
    filtered?: boolean;
}) => {
    const { status } = ai;
    const [again, setAgain] = useState(false);
    useEffect(() => setAgain(false), [status]);

    if (status === 'LOADING' || status === 'RUNNING') {
        return (
            <p className="flex items-center gap-2 rounded-lg bg-neutral-50 px-3 py-2 text-xs text-neutral-600">
                <CircleNotch className="size-4 shrink-0 animate-spin" />
                {status === 'LOADING' ? 'Looking for an AI analysis…' : 'Writing the AI analysis…'}
            </p>
        );
    }

    return (
        <div className="flex flex-col gap-2 rounded-lg border border-neutral-200 p-3 text-xs text-neutral-600">
            {status === 'READY' && (
                <div className="flex items-center justify-between gap-2">
                    <span>
                        {ai.generatedAt ? `Written on ${day(ai.generatedAt)}` : 'AI analysis ready'}
                    </span>
                    {!again && (
                        <button
                            type="button"
                            onClick={() => setAgain(true)}
                            className="font-medium text-primary-600 hover:underline"
                        >
                            Run again
                        </button>
                    )}
                </div>
            )}
            {status === 'NONE' && <span>No AI analysis for these dates yet.</span>}
            {status === 'FAILED' && (
                <span className="text-danger-600">The AI analysis could not be loaded or run.</span>
            )}
            {status === 'NO_TEXT' && (
                <span className="text-danger-600">
                    The AI could not write this one. Check the AI credit balance.
                </span>
            )}
            {filtered && (
                <span>The AI covers all assessments in these dates, not only the filtered ones.</span>
            )}
            {ai.earlier && (
                <div className="flex flex-col gap-2 border-b border-neutral-200 pb-3">
                    <span>
                        The last one was written on {day(ai.earlier.generatedAt)} and covers{' '}
                        {day(ai.earlier.start)} to {day(ai.earlier.end)}.
                    </span>
                    <MyButton buttonType="secondary" scale="small" onClick={ai.pickEarlier}>
                        Use this one, free
                    </MyButton>
                </div>
            )}
            {(status !== 'READY' || again) && (
                <>
                    <AiEstimateNote instituteId={instituteId} learners={1} />
                    <MyButton scale="small" onClick={ai.run}>
                        <Sparkle className="size-3.5" />
                        Run AI analysis
                    </MyButton>
                </>
            )}
        </div>
    );
};

const COMMENT_LABELS: Record<string, string> = {
    academics: 'Assessments',
    subject_marks: 'Marks by subject',
    learning_insights: 'Topics and thinking skills',
    doubts_and_engagement: 'Doubts',
};
const commentLabel = (key: string) => {
    const words = key.replace(/_/g, ' ');
    return COMMENT_LABELS[key] ?? words.charAt(0).toUpperCase() + words.slice(1);
};

const MEDIUM = { rank: 1, label: 'Medium', color: REPORT_COLORS.warn as string };
const PRIORITY: Record<string, typeof MEDIUM> = {
    HIGH: { rank: 0, label: 'High', color: REPORT_COLORS.bad },
    MEDIUM,
    LOW: { rank: 2, label: 'Low', color: REPORT_COLORS.good },
};
const priorityOf = (p?: string | null) => PRIORITY[(p ?? '').trim().toUpperCase()] ?? MEDIUM;

const NARRATIVE: { key: keyof NonNullable<V2ReportData['narrative']>; title: string }[] = [
    { key: 'learning_frequency', title: 'Learning frequency' },
    { key: 'progress', title: 'Progress' },
    { key: 'student_efforts', title: 'Effort and results' },
    { key: 'topics_of_improvement', title: 'Topics improving' },
    { key: 'topics_of_degradation', title: 'Topics needing attention' },
    { key: 'remedial_points', title: 'Action list' },
];

/** Cut before each Markdown heading so a long analysis can break across pages. */
const narrativeParts = (md?: string | null) =>
    (md ?? '')
        // A heading that opens a bullet ("- ## Mathematics:") would render as a heading in the list.
        .replace(/^(\s*[-*]\s+)#{1,6}\s*/gm, '$1')
        .split(/\n(?=#{1,6}\s)/)
        .map((part) => part.trim())
        .filter(Boolean);

/** Not the props of one element: the library types every override as any HTML element. */
interface MdProps {
    children?: ReactNode;
    className?: string;
}

const MdHeading = ({ children }: MdProps) => (
    <h4 className="mb-1 font-semibold text-neutral-800">{children}</h4>
);

const Markdown = ({ text }: { text: string }) => (
    <div className="text-sm leading-relaxed text-neutral-700">
        <ReactMarkdown
            remarkPlugins={[remarkGfm, remarkBreaks]}
            components={{
                h1: MdHeading,
                h2: MdHeading,
                h3: MdHeading,
                h4: MdHeading,
                p: ({ children }: MdProps) => <p className="mb-2 last:mb-0">{children}</p>,
                // An action list has its own checkboxes, so it takes no bullets.
                ul: ({ children, className }: MdProps) => (
                    <ul
                        className={
                            className?.includes('contains-task-list')
                                ? 'mb-2 flex flex-col gap-1 last:mb-0'
                                : 'mb-2 list-disc pl-5 last:mb-0'
                        }
                    >
                        {children}
                    </ul>
                ),
                ol: ({ children }: MdProps) => (
                    <ol className="mb-2 list-decimal pl-5 last:mb-0">{children}</ol>
                ),
                table: ({ children }: MdProps) => (
                    <table className="mb-2 w-full border-collapse text-xs last:mb-0">
                        {children}
                    </table>
                ),
                th: ({ children }: MdProps) => (
                    <th className="border border-neutral-200 bg-neutral-50 px-2 py-1 text-left font-semibold">
                        {children}
                    </th>
                ),
                td: ({ children }: MdProps) => (
                    <td className="border border-neutral-200 px-2 py-1">{children}</td>
                ),
            }}
        >
            {text}
        </ReactMarkdown>
    </div>
);

const StrengthList = ({
    title,
    rows,
    color,
}: {
    title: string;
    rows: V2Strength[];
    color: string;
}) =>
    rows.length === 0 ? null : (
        <div className="flex flex-col gap-2">
            <span className="text-sm font-semibold text-neutral-700">{title}</span>
            {rows.map((r) => (
                <div key={r.topic} className="flex flex-col gap-1">
                    <div className="flex justify-between gap-2 text-xs text-neutral-700">
                        <span>{r.topic}</span>
                        <span className="text-neutral-500">{Math.round(r.confidence)}%</span>
                    </div>
                    <div className="h-1.5 w-full rounded-full bg-neutral-100">
                        <div
                            className="h-full rounded-full"
                            style={{
                                width: `${Math.max(3, Math.min(100, r.confidence))}%`,
                                background: color,
                            }}
                        />
                    </div>
                </div>
            ))}
        </div>
    );

/** Says which dates the analysis covers, when they are not the dates of the report. */
export const aiPeriodNote = (
    data: V2ReportData,
    range: { start: string; end: string }
): ReportFlowItem[] => {
    const start = data.period?.start_date;
    const end = data.period?.end_date;
    if (!start || !end || (start === range.start && end === range.end)) return [];
    return [
        {
            key: 'AI_PERIOD',
            node: (
                <p className="text-xs text-neutral-500">
                    The AI analysis below covers {day(start)} to {day(end)}.
                </p>
            ),
        },
    ];
};

/** The printable blocks of each AI section; a section the AI left empty has none. */
export const buildAiBlocks = (
    data: V2ReportData,
    brand: string
): Record<AiReportSection, ReportFlowItem[]> => {
    const ai = data.ai_insights;
    const when = (key: AiReportSection, show: boolean, node: ReactNode): ReportFlowItem[] =>
        show ? [{ key, node }] : [];

    const paragraphs = [data.parent_summary, ai?.summary].filter((p): p is string => !!p?.trim());
    const insights = (ai?.cross_domain_insights ?? []).filter((i) => i?.trim());
    const strengths = data.strengths ?? [];
    const areas = data.areas_to_improve ?? [];
    const steps = [...(ai?.recommendations ?? [])].sort(
        (a, b) => priorityOf(a.priority).rank - priorityOf(b.priority).rank
    );
    const comments = Object.entries(ai?.section_commentary ?? {}).filter(([, text]) =>
        text?.trim()
    );

    return {
        AI_SUMMARY: when(
            'AI_SUMMARY',
            true,
            <section
                className="flex gap-3 rounded-xl px-4 py-4"
                style={{ background: tint(brand, 0.92) }}
            >
                <Sparkle className="size-6 shrink-0" weight="fill" style={{ color: brand }} />
                <div className="flex flex-col gap-1.5">
                    <span
                        className="text-2xs font-semibold uppercase tracking-wider"
                        style={{ color: brand }}
                    >
                        AI summary
                    </span>
                    <h3 className="text-base font-semibold leading-snug text-neutral-800">
                        {data.overview.one_line}
                    </h3>
                    {paragraphs.map((p) => (
                        <p key={p} className="text-sm leading-relaxed text-neutral-700">
                            {p}
                        </p>
                    ))}
                </div>
            </section>
        ),
        AI_INSIGHTS: when(
            'AI_INSIGHTS',
            insights.length > 0,
            <ReportBlock brand={brand} tag="AI insights" title="What we noticed">
                <ul className="flex flex-col gap-2">
                    {insights.map((text) => (
                        <li
                            key={text}
                            className="flex gap-2 text-sm leading-relaxed text-neutral-700"
                        >
                            <Lightbulb
                                className="mt-0.5 size-4 shrink-0"
                                weight="fill"
                                style={{ color: brand }}
                            />
                            {text}
                        </li>
                    ))}
                </ul>
            </ReportBlock>
        ),
        AI_STRENGTHS: when(
            'AI_STRENGTHS',
            strengths.length + areas.length > 0,
            <ReportBlock brand={brand} tag="AI insights" title="Strengths and focus areas">
                <div
                    className={
                        strengths.length > 0 && areas.length > 0 ? 'grid grid-cols-2 gap-6' : ''
                    }
                >
                    <StrengthList title="Going well" rows={strengths} color={REPORT_COLORS.good} />
                    <StrengthList title="Needs work" rows={areas} color={REPORT_COLORS.warn} />
                </div>
            </ReportBlock>
        ),
        AI_NEXT_STEPS: when(
            'AI_NEXT_STEPS',
            steps.length > 0,
            <ReportBlock brand={brand} tag="AI insights" title="Recommended next steps">
                <ol className="flex flex-col gap-2.5">
                    {steps.map((s, i) => {
                        const priority = priorityOf(s.priority);
                        return (
                            <li key={`${s.area}-${i}`} className="flex gap-3">
                                <span
                                    className="flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-bold text-white"
                                    style={{ background: brand }}
                                >
                                    {i + 1}
                                </span>
                                <div className="flex min-w-0 flex-1 flex-col">
                                    <span className="text-sm font-semibold text-neutral-800">
                                        {s.area}
                                    </span>
                                    <span className="text-sm leading-relaxed text-neutral-600">
                                        {s.suggestion}
                                    </span>
                                </div>
                                <span
                                    className="shrink-0 text-xs font-semibold"
                                    style={{ color: priority.color }}
                                >
                                    {priority.label}
                                </span>
                            </li>
                        );
                    })}
                </ol>
            </ReportBlock>
        ),
        AI_COMMENTS: when(
            'AI_COMMENTS',
            comments.length > 0,
            <ReportBlock brand={brand} tag="AI insights" title="Comments by area">
                <dl className="flex flex-col gap-2.5">
                    {comments.map(([key, text]) => (
                        <div key={key} className="flex flex-col">
                            <dt className="text-sm font-semibold text-neutral-800">
                                {commentLabel(key)}
                            </dt>
                            <dd className="text-sm leading-relaxed text-neutral-600">{text}</dd>
                        </div>
                    ))}
                </dl>
            </ReportBlock>
        ),
        AI_DETAIL: NARRATIVE.flatMap(({ key, title }) =>
            narrativeParts(data.narrative?.[key]).map((part, i) => ({
                key: `AI_DETAIL-${key}-${i}`,
                node: (
                    <section className="flex flex-col gap-2">
                        {i === 0 && (
                            <h3
                                className="border-b border-neutral-200 pb-1 text-base font-semibold"
                                style={{ color: brand }}
                            >
                                {title}
                            </h3>
                        )}
                        <Markdown text={part} />
                    </section>
                ),
            }))
        ),
    };
};
