import { useEffect, useState } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowLeft, DownloadSimple, EyeSlash, PencilSimple, WarningCircle } from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { MyButton } from '@/components/design-system/button';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Progress } from '@/components/ui/progress';
import { Skeleton } from '@/components/ui/skeleton';
import {
    Accordion,
    AccordionContent,
    AccordionItem,
    AccordionTrigger,
} from '@/components/ui/accordion';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { downloadSurveyCsv } from '../-services/survey-service';
import { useSurveyResults } from '../-hooks/use-surveys';
import type {
    BreakdownResult,
    QuestionResult,
    SectionResult,
    SurveyResults,
} from '../-types/survey-types';
import { surveyErrorMessage } from '../-utils/survey-errors';
import { SurveySplitTable } from './survey-split-table';

const TEXTS_SHOWN = 20;

const pct = (n: number | null | undefined) => (n == null ? '—' : `${Math.round(n)}%`);
const mean = (n: number | null | undefined) => (n == null ? '—' : n.toFixed(2));

export function SurveyResultsPage({ surveyId }: { surveyId: string }) {
    const { t } = useTranslation('survey');
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();
    const query = useSurveyResults(surveyId);
    const results = query.data;

    useEffect(() => {
        setNavHeading(<h1 className="font-medium">{t('results.heading')}</h1>);
    }, [setNavHeading, t]);

    const exportCsv = async () => {
        try {
            await downloadSurveyCsv(
                getCurrentInstituteId() || '',
                surveyId,
                `${(results?.title || 'survey').replace(/[^\w-]+/g, '-')}-responses.csv`
            );
        } catch (e) {
            toast.error(surveyErrorMessage(e, t('results.exportFailed')));
        }
    };

    const back = () => void navigate({ to: '/surveys' });

    if (query.isLoading) {
        return (
            <LayoutContainer>
                <div className="flex flex-col gap-3" aria-busy="true">
                    <Skeleton className="h-10 w-64" />
                    <Skeleton className="h-28 w-full" />
                    <Skeleton className="h-64 w-full" />
                </div>
            </LayoutContainer>
        );
    }

    if (query.isError || !results) {
        return (
            <LayoutContainer>
                <Alert variant="destructive">
                    <WarningCircle className="size-4" />
                    <AlertTitle>{t('results.errorTitle')}</AlertTitle>
                    <AlertDescription className="flex flex-wrap items-center gap-3">
                        {surveyErrorMessage(query.error, t('results.errorBody'))}
                        <MyButton buttonType="secondary" scale="small" onClick={() => void query.refetch()}>
                            {t('common.retry')}
                        </MyButton>
                        <MyButton buttonType="secondary" scale="small" onClick={back}>
                            {t('builder.back')}
                        </MyButton>
                    </AlertDescription>
                </Alert>
            </LayoutContainer>
        );
    }

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-5">
                <div className="flex flex-wrap items-center gap-3">
                    <MyButton buttonType="text" scale="medium" onClick={back}>
                        <ArrowLeft className="me-1 size-4" />
                        {t('builder.back')}
                    </MyButton>
                    <span className="flex-1" />
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() =>
                            void navigate({ to: '/surveys/$surveyId', params: { surveyId } })
                        }
                    >
                        <PencilSimple className="me-1 size-4" />
                        {t('list.edit')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={!results.shown || results.responses === 0}
                        onAsyncClick={exportCsv}
                        loadingText={t('results.exporting')}
                    >
                        <DownloadSimple className="me-1 size-4" />
                        {t('results.export')}
                    </MyButton>
                </div>

                <div>
                    <h2 className="text-h3 font-semibold text-neutral-900">{results.title}</h2>
                    <p className="text-body text-neutral-500">
                        {results.anonymous ? t('results.anonymous') : t('results.named')}
                    </p>
                </div>

                <Summary results={results} />

                {!results.shown ? (
                    <div className="flex flex-col items-center gap-2 rounded-lg border border-dashed border-neutral-300 bg-white px-6 py-10 text-center">
                        <EyeSlash size={36} className="text-neutral-400" />
                        <p className="text-subtitle font-semibold text-neutral-900">
                            {t('results.hiddenTitle')}
                        </p>
                        <p className="max-w-lg text-body text-neutral-500">
                            {t('results.hiddenBody', {
                                min: results.min_group_size,
                                count: results.responses,
                            })}
                        </p>
                    </div>
                ) : results.responses === 0 ? (
                    <div className="rounded-lg border border-dashed border-neutral-300 bg-white px-6 py-10 text-center text-body text-neutral-500">
                        {t('results.none')}
                    </div>
                ) : (
                    <>
                        <SectionScores sections={results.sections ?? []} />
                        {(results.breakdowns ?? []).map((b) => (
                            <Breakdown
                                key={b.question_id}
                                breakdown={b}
                                sections={results.sections ?? []}
                                minGroup={results.min_group_size}
                                anonymous={results.anonymous}
                            />
                        ))}
                        <Details sections={results.sections ?? []} />
                    </>
                )}
            </div>
        </LayoutContainer>
    );
}

function Kpi({ label, value, hint }: { label: string; value: string; hint?: string }) {
    return (
        <div className="flex flex-col gap-1 rounded-lg border border-neutral-200 bg-white p-4">
            <span className="text-caption text-neutral-500">{label}</span>
            <span className="text-h2 font-semibold tabular-nums text-neutral-900">{value}</span>
            {hint ? <span className="text-caption text-neutral-500">{hint}</span> : null}
        </div>
    );
}

/** Response count, and the survey-wide average of the section scores. */
function Summary({ results }: { results: SurveyResults }) {
    const { t } = useTranslation('survey');
    const scored = (results.sections ?? []).filter((s) => s.mean != null);
    const avg = (pick: (s: SectionResult) => number | null | undefined) => {
        const vals = scored.map(pick).filter((v): v is number => v != null);
        return vals.length ? vals.reduce((a, b) => a + b, 0) / vals.length : null;
    };
    return (
        <div className="grid gap-3 sm:grid-cols-3">
            <Kpi label={t('results.responses')} value={String(results.responses)} />
            {results.shown && scored.length > 0 ? (
                <>
                    <Kpi
                        label={t('results.overallFavourable')}
                        value={pct(avg((s) => s.favourable_percent))}
                        hint={t('results.favourableHint')}
                    />
                    <Kpi label={t('results.overallMean')} value={mean(avg((s) => s.mean))} />
                </>
            ) : null}
        </div>
    );
}

function SectionScores({ sections }: { sections: SectionResult[] }) {
    const { t } = useTranslation('survey');
    const scored = sections.filter((s) => s.mean != null);
    if (scored.length === 0) return null;
    return (
        <section className="flex flex-col gap-3">
            <h3 className="text-subtitle font-semibold text-neutral-900">{t('results.sectionScores')}</h3>
            <div className="grid gap-3 md:grid-cols-2">
                {scored.map((s) => (
                    <div
                        key={s.section_id}
                        className="flex flex-col gap-2 rounded-lg border border-neutral-200 bg-white p-4"
                    >
                        <div className="flex items-baseline justify-between gap-3">
                            <span className="text-body font-medium text-neutral-900">{s.title}</span>
                            <span className="text-caption text-neutral-500">
                                {t('results.meanShort', { value: mean(s.mean) })}
                            </span>
                        </div>
                        <Progress value={s.favourable_percent ?? 0} aria-label={s.title} />
                        <span className="text-caption text-neutral-600">
                            {t('results.favourableOf', { value: pct(s.favourable_percent) })}
                        </span>
                    </div>
                ))}
            </div>
        </section>
    );
}

function Breakdown({
    breakdown,
    sections,
    minGroup,
    anonymous,
}: {
    breakdown: BreakdownResult;
    sections: SectionResult[];
    minGroup: number;
    anonymous: boolean;
}) {
    const { t } = useTranslation('survey');
    const scoredSections = sections.filter((s) => s.mean != null);

    return (
        <section className="flex flex-col gap-3">
            <div>
                <h3 className="text-subtitle font-semibold text-neutral-900">
                    {t('results.byGroup', { title: breakdown.title })}
                </h3>
                {anonymous ? (
                    <p className="text-caption text-neutral-500">{t('results.byGroupNote', { min: minGroup })}</p>
                ) : null}
            </div>
            <SurveySplitTable breakdown={breakdown} sections={scoredSections} />
        </section>
    );
}

function Details({ sections }: { sections: SectionResult[] }) {
    const { t } = useTranslation('survey');
    if (sections.length === 0) return null;
    return (
        <section className="flex flex-col gap-3">
            <h3 className="text-subtitle font-semibold text-neutral-900">{t('results.byQuestion')}</h3>
            <Accordion type="multiple" className="rounded-lg border border-neutral-200 bg-white px-4">
                {sections.map((s) => (
                    <AccordionItem key={s.section_id} value={s.section_id}>
                        <AccordionTrigger>
                            <span className="text-start text-body font-medium text-neutral-900">{s.title}</span>
                        </AccordionTrigger>
                        <AccordionContent>
                            <div className="flex flex-col gap-6 pb-2">
                                {s.questions.map((q) => (
                                    <QuestionBlock key={q.question_id} q={q} />
                                ))}
                            </div>
                        </AccordionContent>
                    </AccordionItem>
                ))}
            </Accordion>
        </section>
    );
}

function QuestionBlock({ q }: { q: QuestionResult }) {
    const { t } = useTranslation('survey');
    const [allTexts, setAllTexts] = useState(false);
    const texts = q.texts ?? [];
    const visibleTexts = allTexts ? texts : texts.slice(0, TEXTS_SHOWN);
    return (
        <div className="flex flex-col gap-2">
            <div className="flex flex-wrap items-baseline justify-between gap-2">
                <span className="text-body font-medium text-neutral-900">{q.title}</span>
                <span className="text-caption text-neutral-500">
                    {t('results.answered', { count: q.answered })}
                </span>
            </div>
            {q.mean != null ? (
                <p className="text-caption text-neutral-600">
                    {t('results.meanShort', { value: mean(q.mean) })}
                    {q.favourable_percent != null
                        ? ` · ${t('results.favourableOf', { value: pct(q.favourable_percent) })}`
                        : ''}
                </p>
            ) : null}
            {(q.options ?? []).map((o) => (
                <div key={o.option_id} className="flex items-center gap-3">
                    <span className="w-40 shrink-0 truncate text-caption text-neutral-700 sm:w-56">
                        {o.label}
                    </span>
                    <Progress value={o.percent} className="flex-1" aria-label={o.label} />
                    <span className="w-24 shrink-0 text-end text-caption tabular-nums text-neutral-600">
                        {o.count} · {pct(o.percent)}
                    </span>
                </div>
            ))}
            {texts.length > 0 ? (
                <ul className="flex flex-col gap-2">
                    {visibleTexts.map((text, i) => (
                        <li
                            key={i}
                            className="whitespace-pre-line rounded-md bg-neutral-50 px-3 py-2 text-body text-neutral-800"
                        >
                            {text}
                        </li>
                    ))}
                    {texts.length > TEXTS_SHOWN && !allTexts ? (
                        <li>
                            <MyButton buttonType="text" scale="small" onClick={() => setAllTexts(true)}>
                                {t('results.showAll', { count: texts.length })}
                            </MyButton>
                        </li>
                    ) : null}
                </ul>
            ) : null}
            {q.answered > 0 && (q.options ?? []).length === 0 && texts.length === 0 && q.mean == null ? (
                <p className="text-caption text-neutral-400">{t('results.noDetail')}</p>
            ) : null}
        </div>
    );
}
