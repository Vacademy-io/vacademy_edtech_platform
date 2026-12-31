import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { format } from 'date-fns';
import { toast } from 'sonner';
import { DownloadSimple, FileText, Quotes } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { Switch } from '@/components/ui/switch';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { exportReportPdf, safeFileName } from '@/components/common/report-visuals/export-pdf';
import { tint } from '@/components/common/report-visuals/palette';
import type { StudentReportSnapshot } from '@/services/student-report-snapshot';
import type { V2ReportData } from '@/types/student-analysis';
import { buildLearnerReport, type LearnerReportModel } from './learner-report-model';
import {
    AttendanceBlock,
    LearnerHero,
    LearnerTiles,
    MistakesBlock,
    ProgressBlock,
    SubjectsBlock,
    ThinkingBlock,
    TopicsBlock,
    TrendBlock,
} from './LearnerReportBlocks';
import {
    AI_REPORT_SECTIONS,
    AI_REPORT_SECTION_META,
    LearnerAiStatusCard,
    aiPeriodNote,
    buildAiBlocks,
    type AiReportSection,
} from './LearnerAiReport';
import { LearnerDailyTimeBlock, LearnerJourneyBlock, LearnerPointsBlock } from './LearnerJourneyBlocks';
import { useLearnerAiReport } from './use-learner-ai-report';
import {
    ReportBand,
    ReportFlowPages,
    ReportSectionPicker,
    type ReportFlowItem,
    type ReportSectionMeta,
} from './report-pages';

export const LEARNER_REPORT_SECTIONS = [
    'OVERVIEW',
    'SUBJECTS',
    'TREND',
    'TOPICS',
    'ATTENDANCE',
    'PROGRESS',
    'MISTAKES',
    'THINKING',
    'DAILY_TIME',
    'JOURNEY',
    'POINTS',
] as const;
export type LearnerReportSection = (typeof LEARNER_REPORT_SECTIONS)[number];

export const LEARNER_REPORT_SECTION_META: Record<LearnerReportSection, ReportSectionMeta> = {
    OVERVIEW: { label: 'Result and summary', description: 'Headline result, tiles and the summary.' },
    SUBJECTS: { label: 'Marks by subject', description: 'Score in each subject against the class.' },
    TREND: { label: 'Score trend', description: 'Each assessment in order, with the class average.' },
    TOPICS: { label: 'Strengths and weaknesses', description: 'Topics mastered and topics to work on.' },
    ATTENDANCE: { label: 'Live class attendance', description: 'Classes attended and the weekly trend.' },
    PROGRESS: { label: 'Course progress', description: 'Completion and time in each subject.' },
    MISTAKES: { label: 'What to practise', description: 'Mistakes from assessments and how to fix them.' },
    THINKING: { label: 'Thinking skills', description: 'Bloom levels and answer confidence.' },
    DAILY_TIME: { label: 'Daily time spent', description: 'Minutes learning each day.' },
    JOURNEY: { label: 'Learning journey', description: 'Assessments, classes and badges by date.' },
    POINTS: { label: 'Points and badges', description: 'Level, streak and badges earned.' },
};

const SummaryNote = ({ m, brand }: { m: LearnerReportModel; brand: string }) =>
    m.summary ? (
        <div className="flex gap-3 rounded-xl px-4 py-3" style={{ background: tint(brand, 0.94) }}>
            <Quotes className="size-6 shrink-0" weight="fill" style={{ color: brand }} />
            <div className="flex flex-col gap-0.5">
                <span className="text-caption font-medium text-neutral-500">
                    Summary
                </span>
                <p className="text-sm leading-relaxed text-neutral-700">{m.summary}</p>
            </div>
        </div>
    ) : null;

/**
 * The printable learner report: an institute band on every page, then the picked sections laid
 * out on A4 pages. "Download PDF" captures the pages client-side.
 */
export const LearnerReportDocument = ({
    userId,
    instituteId,
    packageSessionIds,
    snapshot,
    brand,
    fallbackName,
    batchName,
    range,
    sections = [...LEARNER_REPORT_SECTIONS],
    aiData,
    aiSections = [],
}: {
    userId: string;
    instituteId: string;
    /** The picked batch, or all of the learner batches. */
    packageSessionIds: string[];
    snapshot: StudentReportSnapshot;
    brand: string;
    fallbackName?: string | null;
    batchName?: string;
    range: { start: string; end: string };
    sections?: LearnerReportSection[];
    /** The finished AI analysis; its picked sections follow the others. */
    aiData?: V2ReportData | null;
    aiSections?: AiReportSection[];
}) => {
    const m = buildLearnerReport(snapshot, fallbackName);
    const periodLabel = `${format(new Date(range.start), 'd MMM yyyy')} – ${format(new Date(range.end), 'd MMM yyyy')}`;
    const footer = `${m.studentName} · ${periodLabel}`;
    const props = { m, brand, animate: false };
    const on = (s: LearnerReportSection) => sections.includes(s);
    const band = (
        <ReportBand
            brand={brand}
            instituteName={snapshot.institute?.name ?? ''}
            logoUrl={snapshot.institute?.logo_url}
            subtitle={`Progress report · ${periodLabel}`}
            learnerName={m.studentName}
            learnerLine={[
                snapshot.student?.enrollment_no && `Enrollment no. ${snapshot.student.enrollment_no}`,
                batchName || snapshot.student?.batch,
            ]
                .filter(Boolean)
                .join(' · ')}
        />
    );

    const blocks: Record<LearnerReportSection, ReactNode> = {
        OVERVIEW: (
            <div className="flex flex-col gap-4">
                <LearnerHero {...props} />
                <LearnerTiles {...props} />
                <SummaryNote m={m} brand={brand} />
            </div>
        ),
        SUBJECTS: <SubjectsBlock {...props} />,
        TREND: <TrendBlock {...props} />,
        TOPICS: <TopicsBlock {...props} />,
        ATTENDANCE: <AttendanceBlock {...props} />,
        PROGRESS: <ProgressBlock {...props} />,
        MISTAKES: <MistakesBlock {...props} max={3} />,
        THINKING: <ThinkingBlock {...props} />,
        DAILY_TIME: (
            <LearnerDailyTimeBlock
                userId={userId}
                packageSessionIds={packageSessionIds}
                brand={brand}
                range={range}
                firstName={m.firstName}
                animate={false}
            />
        ),
        JOURNEY: (
            <LearnerJourneyBlock userId={userId} brand={brand} range={range} snapshot={snapshot} />
        ),
        POINTS: <LearnerPointsBlock userId={userId} instituteId={instituteId} brand={brand} />,
    };
    const items = LEARNER_REPORT_SECTIONS.filter(on).flatMap((s): ReportFlowItem[] => {
        // Attendance and course progress are short, so they sit side by side.
        if (on('ATTENDANCE') && on('PROGRESS')) {
            if (s === 'PROGRESS') return [];
            if (s === 'ATTENDANCE') {
                return [
                    {
                        key: 'ATTENDANCE_PROGRESS',
                        node: (
                            <div className="grid grid-cols-2 gap-3">
                                {blocks.ATTENDANCE}
                                {blocks.PROGRESS}
                            </div>
                        ),
                    },
                ];
            }
        }
        return [{ key: s, node: blocks[s] }];
    });
    if (!m.hasAnything && sections.length > 0) {
        items.splice(1, 0, {
            key: 'NOTHING_RECORDED',
            node: (
                <p className="py-10 text-center text-sm text-neutral-500">
                    No assessments, attendance or progress were recorded in these dates.
                </p>
            ),
        });
    }
    if (aiData) {
        const aiBlocks = buildAiBlocks(aiData, brand);
        const picked = aiSections.flatMap((s) => aiBlocks[s]);
        if (picked.length > 0) items.push(...aiPeriodNote(aiData, range), ...picked);
    }

    return <ReportFlowPages band={band} footer={footer} items={items} />;
};

/**
 * "Generate report": pick the sections, preview the printable report and download it. Every
 * section starts ticked, the AI ones too; turning "Include AI analysis" off hides those.
 */
export const LearnerReportDialog = ({
    userId,
    instituteId,
    batchId,
    packageSessionIds,
    snapshot,
    brand,
    fallbackName,
    batchName,
    range,
    filtered = false,
    onAiFinished,
}: {
    userId: string;
    instituteId: string;
    /** The picked batch; none means all of the learner batches. */
    batchId?: string;
    packageSessionIds: string[];
    snapshot: StudentReportSnapshot | undefined;
    brand: string;
    fallbackName?: string | null;
    batchName?: string;
    range: { start: string; end: string } | null;
    /** Only some assessments or classes are picked; the AI analysis still covers all of them. */
    filtered?: boolean;
    /** An AI analysis started here has completed or failed. */
    onAiFinished?: () => void;
}) => {
    const [open, setOpen] = useState(false);
    const [saving, setSaving] = useState(false);
    const [sections, setSections] = useState<LearnerReportSection[]>([...LEARNER_REPORT_SECTIONS]);
    const [aiOn, setAiOn] = useState(true);
    const [aiPicked, setAiPicked] = useState<AiReportSection[]>([...AI_REPORT_SECTIONS]);
    const ai = useLearnerAiReport(
        { userId, instituteId, batchId, range },
        open && aiOn,
        onAiFinished
    );
    const aiData = aiOn ? ai.data : null;
    // Once the analysis is in, sections the AI left empty are not offered.
    const aiAvailable = useMemo(() => {
        if (!aiData) return [...AI_REPORT_SECTIONS];
        const blocks = buildAiBlocks(aiData, brand);
        return AI_REPORT_SECTIONS.filter((s) => blocks[s].length > 0);
    }, [aiData, brand]);
    const aiSections = aiAvailable.filter((s) => aiPicked.includes(s));
    const isEmpty = sections.length === 0 && (!aiData || aiSections.length === 0);
    // The AI options open at the top of the section list, which may be scrolled away.
    const aiRef = useRef<HTMLDivElement>(null);
    useEffect(() => {
        if (aiOn) aiRef.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    }, [aiOn]);
    const ref = useRef<HTMLDivElement>(null);
    const name = snapshot?.student?.name || fallbackName || 'learner';

    const download = async () => {
        if (!ref.current || !range) return;
        setSaving(true);
        try {
            await exportReportPdf(ref.current, `${safeFileName(name)}-report-${range.start}`);
        } catch (e) {
            console.error(e);
            toast.error('Could not create the PDF');
        } finally {
            setSaving(false);
        }
    };

    return (
        <MyDialog
            open={open}
            onOpenChange={setOpen}
            heading={`Report: ${name}`}
            dialogWidth="w-full max-w-[1140px]"
            trigger={
                <MyButton scale="small" disabled={!snapshot || !range}>
                    <FileText className="size-3.5" />
                    Generate report
                </MyButton>
            }
            footerLeft={
                <span className="text-xs text-neutral-500">
                    {aiOn && !aiData
                        ? 'The AI sections are not in the report yet.'
                        : 'Share this with parents as a PDF.'}
                </span>
            }
            footer={
                <>
                    <label className="flex cursor-pointer items-center gap-2.5 rounded-lg border border-primary-300 bg-primary-50 px-3 py-2">
                        <AiMark className="size-5 text-primary-500" weight="fill" />
                        <span className="text-sm font-semibold text-neutral-800">
                            Include AI analysis
                        </span>
                        <Switch checked={aiOn} onCheckedChange={setAiOn} />
                    </label>
                    <MyButton onClick={download} disabled={saving || isEmpty}>
                        <DownloadSimple className="size-4" />
                        {saving ? 'Preparing PDF…' : 'Download PDF'}
                    </MyButton>
                </>
            }
        >
            {snapshot && range && (
                <div className="flex flex-col gap-4 lg:flex-row">
                    <div className="flex flex-col gap-4 lg:w-64 lg:shrink-0">
                        {aiOn && (
                            <div ref={aiRef} className="flex flex-col gap-4">
                                <LearnerAiStatusCard
                                    ai={ai}
                                    instituteId={instituteId}
                                    filtered={filtered}
                                />
                                <ReportSectionPicker
                                    title="AI sections"
                                    order={aiAvailable}
                                    meta={AI_REPORT_SECTION_META}
                                    selected={aiSections}
                                    onChange={setAiPicked}
                                />
                            </div>
                        )}
                        <ReportSectionPicker
                            order={LEARNER_REPORT_SECTIONS}
                            meta={LEARNER_REPORT_SECTION_META}
                            selected={sections}
                            onChange={setSections}
                        />
                    </div>
                    <div ref={ref} className="max-h-[70vh] flex-1 overflow-auto rounded-md">
                        {!isEmpty ? (
                            <LearnerReportDocument
                                userId={userId}
                                instituteId={instituteId}
                                packageSessionIds={batchId ? [batchId] : packageSessionIds}
                                snapshot={snapshot}
                                brand={brand}
                                fallbackName={fallbackName}
                                batchName={batchName}
                                range={range}
                                sections={sections}
                                aiData={aiData}
                                aiSections={aiSections}
                            />
                        ) : (
                            <p className="py-16 text-center text-sm text-neutral-500">
                                Pick at least one section.
                            </p>
                        )}
                    </div>
                </div>
            )}
        </MyDialog>
    );
};
