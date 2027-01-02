import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useEffect, useMemo, useState } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import { BookOpen, FileText, Plus, Spinner, WarningCircle } from '@phosphor-icons/react';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { MyButton } from '@/components/design-system/button';
import { Card } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { StatusChip, StatusPill } from '@/components/design-system/status-chips';
import { buildLanguageLabel, buildPurposeOptions } from './-constants';
import { useKnowledgeBases } from './-hooks';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { CreateKbDialog } from './-components/CreateKbDialog';
import { LibraryBrowser } from './-components/library/LibraryBrowser';
import { ownOnly } from './-components/curriculum/curriculum';
import type { KnowledgeBase } from './-types';
import { EmptyState as EmptyStateBase } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/knowledge-base/')({
    component: KnowledgeBaseListPage,
});

const formatCount = (n: number) => new Intl.NumberFormat('en-IN').format(n);

function KbCard({ kb }: { kb: KnowledgeBase }) {
    const navigate = useNavigate();
    const { t: tConstants } = useTranslation('knowledgeBaseConstants');
    const { t } = useTranslation('knowledgeBaseIndex');
    const purposeOptions = useMemo(() => buildPurposeOptions(tConstants), [tConstants]);
    const languageLabel = useMemo(() => buildLanguageLabel(tConstants), [tConstants]);
    const open = () => navigate({ to: '/knowledge-base/$kbId', params: { kbId: kb.id } });
    const purposeLabel =
        purposeOptions.find((p) => p.value === kb.purpose)?.label ??
        (kb.purpose === 'institute_info'
            ? t('purpose.instituteInfo')
            : t('purpose.generalReference'));
    const pages = kb.stats?.pages ?? 0;
    const figures = kb.stats?.figures ?? 0;

    return (
        <Card
            role="button"
            tabIndex={0}
            onClick={open}
            onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    open();
                }
            }}
            className="flex cursor-pointer flex-col gap-3 p-4 transition-colors hover:border-primary-200"
        >
            <div className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                    <p className="truncate text-body font-semibold text-neutral-900">{kb.name}</p>
                    <p className="text-caption text-neutral-600">{purposeLabel}</p>
                </div>
                {kb.owner_type === 'PLATFORM' && (
                    <StatusPill dot={false} className="shrink-0 whitespace-nowrap">
                        {t('kbCard.sharedLibrary')}
                    </StatusPill>
                )}
            </div>

            {kb.description && (
                <p className="line-clamp-2 text-body text-neutral-500">{kb.description}</p>
            )}

            <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-caption text-neutral-500">
                <span className="flex items-center gap-1">
                    <FileText className="size-4 text-neutral-400" />
                    {t('kbCard.sources', {
                        count: kb.source_count,
                        formatted: formatCount(kb.source_count),
                    })}
                </span>
                {pages > 0 && (
                    <span className="flex items-center gap-1">
                        <BookOpen className="size-4 text-neutral-400" />
                        {t('kbCard.pages', { count: pages, formatted: formatCount(pages) })}
                    </span>
                )}
                {figures > 0 && (
                    <span>
                        {t('kbCard.figures', { count: figures, formatted: formatCount(figures) })}
                    </span>
                )}
                {kb.language_hint && (
                    <span>{languageLabel[kb.language_hint] ?? kb.language_hint}</span>
                )}
            </div>

            <div className="flex flex-wrap items-center gap-2">
                {kb.processing_count > 0 ? (
                    <span className="flex items-center gap-1.5 text-caption text-primary-500">
                        <Spinner className="size-4 animate-spin" />
                        {t('kbCard.reading', {
                            count: kb.processing_count,
                            formatted: formatCount(kb.processing_count),
                        })}
                    </span>
                ) : kb.source_count === 0 ? (
                    <span className="text-caption text-neutral-500">
                        {t('kbCard.nothingAdded')}
                    </span>
                ) : (
                    <StatusChip
                        status="SUCCESS"
                        text={t('kbCard.readyToUse')}
                        textSize="text-caption"
                        showIcon={false}
                    />
                )}
                {kb.review_pages > 0 && (
                    <span className="flex items-center gap-1 text-caption text-warning-600">
                        <WarningCircle className="size-4" />
                        {t('kbCard.reviewPages', {
                            count: kb.review_pages,
                            formatted: formatCount(kb.review_pages),
                        })}
                    </span>
                )}
            </div>
        </Card>
    );
}

function EmptyState({ onCreate }: { onCreate: () => void }) {
    const { t } = useTranslation('knowledgeBaseIndex');
    const examples = [
        {
            key: 'science',
            title: t('emptyState.examples.science.title'),
            body: t('emptyState.examples.science.body'),
        },
        {
            key: 'jee',
            title: t('emptyState.examples.jee.title'),
            body: t('emptyState.examples.jee.body'),
        },
        {
            key: 'instituteInfo',
            title: t('emptyState.examples.instituteInfo.title'),
            body: t('emptyState.examples.instituteInfo.body'),
        },
    ];

    return (
        <EmptyStateBase
            title={t('emptyState.heading')}
            description={t('emptyState.description')}
            action={
                <MyButton buttonType="secondary" scale="medium" onClick={onCreate}>
                    <Plus className="size-4" />
                    {t('emptyState.createFirst')}
                </MyButton>
            }
        >
            <dl className="mt-6 grid w-full max-w-3xl gap-px overflow-hidden rounded-xl border border-neutral-200 bg-neutral-200 text-start sm:grid-cols-3">
                {examples.map((example) => (
                    <div key={example.key} className="flex flex-col gap-1 bg-card p-4">
                        <dt className="text-body font-semibold text-neutral-900">
                            {example.title}
                        </dt>
                        <dd className="text-caption text-neutral-600">{example.body}</dd>
                    </div>
                ))}
            </dl>
        </EmptyStateBase>
    );
}

function KnowledgeBaseListPage() {
    const { t } = useTranslation('knowledgeBaseIndex');
    const { setNavHeading } = useNavHeadingStore();
    const navigate = useNavigate();
    const [createOpen, setCreateOpen] = useState(false);
    // Their own bases stay the landing view: the library is an offer, not an
    // interruption to what they came here to do.
    const [tab, setTab] = useState<'mine' | 'library'>('mine');
    const { data: allBases, isLoading, isError, refetch } = useKnowledgeBases();
    const bases = useMemo(() => ownOnly(allBases), [allBases]);

    useEffect(() => {
        setNavHeading(t('navHeading'));
    }, [setNavHeading, t]);

    return (
        <LayoutContainer>
            <Helmet>
                <title>{t('meta.title')}</title>
                <meta name="description" content={t('meta.description')} />
            </Helmet>

            <PageHeader
                title={t('navHeading')}
                description={t('mine.description')}
                actions={
                    tab === 'mine' &&
                    (bases?.length ?? 0) > 0 && (
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            onClick={() => setCreateOpen(true)}
                        >
                            <Plus className="size-4" />
                            {t('mine.newButton')}
                        </MyButton>
                    )
                }
            />
            <Tabs
                value={tab}
                onValueChange={(v) => setTab(v as 'mine' | 'library')}
                className="mt-4"
            >
                <TabsList variant="line" className="mb-5">
                    <TabsTrigger value="mine">{t('tabs.mine')}</TabsTrigger>
                    <TabsTrigger value="library">{t('tabs.library')}</TabsTrigger>
                </TabsList>
            </Tabs>

            {tab === 'library' && (
                <LibraryBrowser
                    onAddOwn={() => {
                        setTab('mine');
                        setCreateOpen(true);
                    }}
                />
            )}

            <div className={tab === 'mine' ? 'flex flex-col gap-5' : 'hidden'}>
                {isLoading && (
                    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
                        {[0, 1, 2].map((i) => (
                            <Skeleton key={i} className="h-40 w-full rounded-lg" />
                        ))}
                    </div>
                )}

                {isError && (
                    <EmptyStateBase
                        tone="danger"
                        title={t('mine.loadError')}
                        action={
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => refetch()}
                            >
                                {t('mine.tryAgain')}
                            </MyButton>
                        }
                    />
                )}

                {!isLoading && !isError && (bases?.length ?? 0) === 0 && (
                    <EmptyState onCreate={() => setCreateOpen(true)} />
                )}

                {!isLoading && !isError && (bases?.length ?? 0) > 0 && (
                    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
                        {bases?.map((kb) => <KbCard key={kb.id} kb={kb} />)}
                    </div>
                )}

                {!isLoading && !isError && (bases?.length ?? 0) > 0 && (
                    <p className="max-w-prose text-body text-neutral-600">
                        <Trans i18nKey="knowledgeBaseIndex:mine.tip">
                            <strong className="font-medium text-neutral-900">
                                Ask this knowledge base
                            </strong>
                        </Trans>
                    </p>
                )}
            </div>

            <CreateKbDialog
                open={createOpen}
                onOpenChange={setCreateOpen}
                onCreated={(kbId) => navigate({ to: '/knowledge-base/$kbId', params: { kbId } })}
            />
        </LayoutContainer>
    );
}
