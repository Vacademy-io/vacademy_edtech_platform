import { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ChartBar, Info, WarningCircle } from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { MyButton } from '@/components/design-system/button';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Textarea } from '@/components/ui/textarea';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchInstituteDefaultFields } from '@/services/custom-field-mappings';
import { useSaveSurvey, useSetSurveyStatus, useSurvey } from '../-hooks/use-surveys';
import type { Survey, SurveyStatus } from '../-types/survey-types';
import {
    draftFromSurvey,
    draftProblems,
    emptyDraft,
    questionCount,
    toSurveyPayload,
    withDetailsSection,
    type DraftSurvey,
} from '../-utils/survey-draft';
import { surveyErrorMessage } from '../-utils/survey-errors';
import {
    DETAILS_SECTION_TITLE,
    builtInDetailQuestions,
    detailQuestionsFromInstitute,
    identifiesRespondent,
} from '../-utils/survey-fields';
import { SurveyInput } from './survey-bits';
import { SurveyQuestionsEditor } from './survey-questions-editor';
import { SurveySettingsForm } from './survey-settings-form';
import { SurveyShareCard } from './survey-share-card';
import { PageHeader } from '@/components/design-system/page-header';

const STATUS_CHIP: Record<SurveyStatus, StatusType> = {
    PUBLISHED: 'SUCCESS',
    DRAFT: 'WARNING',
    CLOSED: 'INFO',
};

/** Create (no id) or edit (with id) one survey. */
export function SurveyBuilderPage({ surveyId }: { surveyId?: string }) {
    const { t } = useTranslation('survey');
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();
    const query = useSurvey(surveyId);
    const save = useSaveSurvey();
    const changeStatus = useSetSurveyStatus();

    // A new survey starts with the registration form the other forms start with.
    const [blank] = useState(() =>
        withDetailsSection(emptyDraft(), DETAILS_SECTION_TITLE, builtInDetailQuestions())
    );
    const [draft, setDraft] = useState<DraftSurvey | null>(surveyId ? null : blank);
    const [savedJson, setSavedJson] = useState<string>(
        surveyId ? '' : JSON.stringify(toSurveyPayload(blank, true))
    );
    const instituteId = getCurrentInstituteId() || '';
    const instituteFields = useQuery({
        queryKey: ['survey-institute-fields', instituteId],
        queryFn: () => fetchInstituteDefaultFields(instituteId),
        enabled: !surveyId && !!instituteId,
        staleTime: 60 * 1000,
    });
    const seeded = useRef(false);
    const [attempted, setAttempted] = useState(false);
    const [tab, setTab] = useState('questions');
    const loadedFor = useRef<string | undefined>(undefined);
    // The id of a survey this page just created. Until the route moves on to that survey's own
    // page, `surveyId` is still empty, and a second Save or Publish in that gap would create the
    // survey a second time.
    const createdId = useRef<string | null>(null);

    useEffect(() => {
        setNavHeading(t('builder.heading'));
    }, [setNavHeading, t]);

    // Take the server's copy once; after that the draft is the admin's own.
    useEffect(() => {
        const s = query.data;
        if (!s || loadedFor.current === s.id) return;
        loadedFor.current = s.id;
        const d = withDetailsSection(draftFromSurvey(s), DETAILS_SECTION_TITLE, []);
        setDraft(d);
        setSavedJson(JSON.stringify(toSurveyPayload(d, true)));
    }, [query.data]);

    // Swap the starting trio for the institute's own default fields once they arrive, unless
    // the admin has already started on the survey.
    useEffect(() => {
        const own = instituteFields.data;
        if (!own || seeded.current || !draft) return;
        seeded.current = true;
        if (surveyId || JSON.stringify(toSurveyPayload(draft, true)) !== savedJson) return;
        const questions = detailQuestionsFromInstitute(own);
        const next = {
            ...draft,
            sections: draft.sections.map((s) => (s.kind === 'DETAILS' ? { ...s, questions } : s)),
        };
        setDraft(next);
        setSavedJson(JSON.stringify(toSurveyPayload(next, true)));
    }, [instituteFields.data, draft, savedJson, surveyId]);

    const server: Survey | undefined = query.data;
    const responseCount = server?.response_count ?? 0;
    const locked = responseCount > 0;
    const status: SurveyStatus = server?.status ?? 'DRAFT';

    const problems = useMemo(() => (draft ? draftProblems(draft, !locked) : []), [draft, locked]);
    const shownProblems = attempted ? problems : [];
    // In an anonymous survey, a question that asks who the person is defeats the point.
    const identifying = useMemo(
        () =>
            draft?.anonymous
                ? draft.sections
                      .flatMap((s) => s.questions)
                      .filter(identifiesRespondent)
                      .map((q) => q.title.trim())
                      .filter(Boolean)
                      .slice(0, 4)
                : [],
        [draft]
    );
    const dirty = draft ? JSON.stringify(toSurveyPayload(draft, true)) !== savedJson : false;

    // A save the browser would lose should not vanish silently.
    useEffect(() => {
        if (!dirty) return;
        const warn = (e: BeforeUnloadEvent) => {
            e.preventDefault();
        };
        window.addEventListener('beforeunload', warn);
        return () => window.removeEventListener('beforeunload', warn);
    }, [dirty]);

    const patch = (p: Partial<DraftSurvey>) => setDraft((d) => (d ? { ...d, ...p } : d));

    const goList = () => void navigate({ to: '/surveys' });

    /** Returns the saved survey, or null when something stopped it. */
    const saveDraft = async (): Promise<Survey | null> => {
        if (!draft) return null;
        setAttempted(true);
        if (problems.length > 0) {
            toast.error(t('builder.fixFirst'));
            if (problems.some((p) => p.sectionKey || p.questionKey)) setTab('questions');
            return null;
        }
        try {
            const saved = await save.mutateAsync({
                surveyId: surveyId ?? createdId.current ?? undefined,
                body: toSurveyPayload(draft, !locked),
            });
            setSavedJson(JSON.stringify(toSurveyPayload(draft, true)));
            toast.success(t('builder.saved'));
            if (!surveyId && saved.id) {
                createdId.current = saved.id;
                void navigate({
                    to: '/surveys/$surveyId',
                    params: { surveyId: saved.id },
                    replace: true,
                });
            } else {
                void query.refetch();
            }
            return saved;
        } catch (e) {
            toast.error(surveyErrorMessage(e, t('builder.saveFailed')));
            return null;
        }
    };

    const moveTo = async (next: SurveyStatus) => {
        let id = surveyId ?? createdId.current ?? undefined;
        // Publishing saves first, so what goes live is what the admin sees.
        if (next === 'PUBLISHED' && (dirty || !id)) {
            const saved = await saveDraft();
            if (!saved?.id) return;
            id = saved.id;
        }
        if (!id) return;
        try {
            await changeStatus.mutateAsync({ surveyId: id, status: next });
            toast.success(t(`list.statusChanged.${next}`));
            if (surveyId) void query.refetch();
        } catch (e) {
            toast.error(surveyErrorMessage(e, t('list.statusFailed')));
        }
    };

    if (surveyId && query.isLoading) {
        return (
            <LayoutContainer>
                <div className="flex flex-col gap-3" aria-busy="true">
                    <Skeleton className="h-10 w-64" />
                    <Skeleton className="h-40 w-full" />
                    <Skeleton className="h-64 w-full" />
                </div>
            </LayoutContainer>
        );
    }

    if (surveyId && (query.isError || !draft)) {
        return (
            <LayoutContainer>
                <Alert variant="destructive">
                    <WarningCircle className="size-4" />
                    <AlertTitle>{t('builder.loadErrorTitle')}</AlertTitle>
                    <AlertDescription className="flex flex-wrap items-center gap-3">
                        {surveyErrorMessage(query.error, t('builder.loadErrorBody'))}
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => void query.refetch()}
                        >
                            {t('common.retry')}
                        </MyButton>
                        <MyButton buttonType="secondary" scale="small" onClick={goList}>
                            {t('builder.back')}
                        </MyButton>
                    </AlertDescription>
                </Alert>
            </LayoutContainer>
        );
    }

    if (!draft) return null;

    const settingsProblems = {
        minGroupSize: shownProblems.some((p) => p.code === 'minGroupSize'),
        endBeforeStart: shownProblems.some((p) => p.code === 'endBeforeStart'),
    };
    const titleProblem = shownProblems.find(
        (p) => p.code === 'titleRequired' || p.code === 'titleTooLong'
    );
    const slug = server?.public_slug;

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-5">
                <PageHeader
                    title={draft.title.trim() || t('builder.heading')}
                    onBack={goList}
                    meta={
                        surveyId && (
                            <StatusChip
                                text={t(`status.${status}`)}
                                textSize="text-caption"
                                status={STATUS_CHIP[status]}
                            />
                        )
                    }
                    actions={
                        <>
                            {surveyId ? (
                                <>
                                    <MyButton
                                        buttonType="secondary"
                                        scale="medium"
                                        onClick={() =>
                                            void navigate({
                                                to: '/surveys/$surveyId/results',
                                                params: { surveyId },
                                            })
                                        }
                                    >
                                        <ChartBar className="size-4" />
                                        {t('list.results')}
                                    </MyButton>
                                </>
                            ) : null}
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                disable={!dirty && !!surveyId}
                                onAsyncClick={async () => {
                                    await saveDraft();
                                }}
                                loadingText={t('builder.saving')}
                            >
                                {t('builder.save')}
                            </MyButton>
                            {status === 'PUBLISHED' ? (
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    onAsyncClick={async () => {
                                        await moveTo('CLOSED');
                                    }}
                                >
                                    {t('list.close')}
                                </MyButton>
                            ) : (
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    onAsyncClick={async () => {
                                        await moveTo('PUBLISHED');
                                    }}
                                    loadingText={t('builder.publishing')}
                                >
                                    {status === 'CLOSED' ? t('list.reopen') : t('list.publish')}
                                </MyButton>
                            )}
                        </>
                    }
                />

                {attempted && problems.length > 0 ? (
                    <Alert variant="destructive">
                        <WarningCircle className="size-4" />
                        <AlertTitle>{t('builder.problemsTitle')}</AlertTitle>
                        <AlertDescription>
                            {t('builder.problemsBody', { count: problems.length })}
                        </AlertDescription>
                    </Alert>
                ) : null}

                <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-white p-5">
                    <SurveyInput
                        label={t('builder.title')}
                        input={draft.title}
                        onChangeFunction={(e) => patch({ title: e.target.value })}
                        inputPlaceholder={t('builder.titlePlaceholder')}
                        error={titleProblem ? t(`problems.${titleProblem.code}`) : undefined}
                        required
                        className="sm:w-full"
                    />
                    <div className="flex flex-col gap-1">
                        <label
                            htmlFor="survey-description"
                            className="text-body font-medium text-neutral-800"
                        >
                            {t('builder.description')}
                        </label>
                        <Textarea
                            id="survey-description"
                            value={draft.description}
                            onChange={(e) => patch({ description: e.target.value })}
                            rows={2}
                            placeholder={t('builder.descriptionPlaceholder')}
                        />
                    </div>
                </div>

                {identifying.length > 0 ? (
                    <Alert className="border-warning-500 bg-warning-50">
                        <WarningCircle className="size-4" />
                        <AlertTitle>{t('builder.identifyTitle')}</AlertTitle>
                        <AlertDescription>
                            {t('builder.identifyBody', { fields: identifying.join(', ') })}
                        </AlertDescription>
                    </Alert>
                ) : null}

                <Tabs value={tab} onValueChange={setTab}>
                    <TabsList>
                        <TabsTrigger value="questions">
                            {t('builder.tabQuestions')} ({questionCount(draft)})
                        </TabsTrigger>
                        <TabsTrigger value="settings">{t('builder.tabSettings')}</TabsTrigger>
                    </TabsList>

                    <TabsContent value="questions" className="mt-4">
                        {locked ? (
                            <Alert className="mb-4">
                                <Info className="size-4" />
                                <AlertTitle>{t('builder.lockedTitle')}</AlertTitle>
                                <AlertDescription>
                                    {t('builder.lockedBody', { count: responseCount })}
                                </AlertDescription>
                            </Alert>
                        ) : null}
                        {/* A disabled fieldset switches every control inside it off at once. */}
                        <fieldset disabled={locked} className="m-0 min-w-0 border-0 p-0">
                            <SurveyQuestionsEditor
                                sections={draft.sections}
                                onChange={(sections) => patch({ sections })}
                                problems={shownProblems}
                                totalQuestions={questionCount(draft)}
                            />
                        </fieldset>
                    </TabsContent>

                    <TabsContent value="settings" className="mt-4">
                        <div className="flex flex-col gap-4">
                            <SurveySettingsForm
                                draft={draft}
                                onChange={patch}
                                locked={locked}
                                problems={settingsProblems}
                            />
                            {draft.allowPublic && slug ? (
                                <SurveyShareCard slug={slug} published={status === 'PUBLISHED'} />
                            ) : draft.allowPublic ? (
                                <p className="text-caption text-neutral-500">
                                    {t('share.saveFirst')}
                                </p>
                            ) : null}
                        </div>
                    </TabsContent>
                </Tabs>
            </div>
        </LayoutContainer>
    );
}
