import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { AICenterProvider } from '../-contexts/useAICenterContext';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useEffect, useMemo, useState } from 'react';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { handleQueryGetListIndividualTopics } from '../-services/ai-center-service';
import { FileAudio, FileImage, FilePdf, FileText, type Icon } from '@phosphor-icons/react';
import { AITaskIndividualListInterface } from '@/types/ai/generate-assessment/generate-complete-assessment';
import {
    FileFamily,
    buildSourceLabel,
    classifyFile,
    isHistoryTask,
    isQuestionTask,
    relativeTime,
    routeForTask,
    statusLabel,
    statusTone,
    taskDisplayName,
} from '../-utils/format';
import { RecentWorkDialog } from '../-components/RecentWorkDialog';
import AIQuestionsPreview from '../-components/AIQuestionsPreview';
import { AiToolCards } from '../-components/AiToolCards';
import { PageHeader } from '@/components/design-system/page-header';
import { StatusPill } from '@/components/design-system/status-chips';
import { SectionCard } from '@/components/design-system/section-card';
import { CardLink } from '@/components/design-system/card-link';

const FAMILY_ICON: Record<FileFamily, Icon> = {
    pdf: FilePdf,
    audio: FileAudio,
    image: FileImage,
    doc: FileText,
    none: FileText,
};

export const Route = createLazyFileRoute('/ai-center/ai-tools/')({
    component: () => (
        <LayoutContainer>
            <AICenterProvider>
                <RouteComponent />
            </AICenterProvider>
        </LayoutContainer>
    ),
});

function RouteComponent() {
    const { t } = useTranslation('aiCenterAiToolsIndex');
    const { t: tFormat } = useTranslation('aiCenterFormat');
    const { setNavHeading } = useNavHeadingStore();
    const navigate = useNavigate();
    const [openAllWork, setOpenAllWork] = useState(false);
    const [previewTask, setPreviewTask] = useState<AITaskIndividualListInterface | null>(null);
    const [previewOpen, setPreviewOpen] = useState(false);

    const openTaskFromCard = (task: AITaskIndividualListInterface) => {
        if (isQuestionTask(task) && task.status === 'COMPLETED') {
            setPreviewTask(task);
            setPreviewOpen(true);
            return;
        }
        navigate({ to: routeForTask(task) });
    };

    useEffect(() => {
        setNavHeading(t('navHeading'));
    }, [setNavHeading, t]);

    const { data: recentTasksData } = useQuery({
        ...handleQueryGetListIndividualTopics(),
        staleTime: 60 * 1000,
    });

    const historyTasks = useMemo(() => {
        const list: AITaskIndividualListInterface[] = Array.isArray(recentTasksData)
            ? recentTasksData
            : [];
        return list.filter(isHistoryTask);
    }, [recentTasksData]);

    const continueItems = useMemo(
        () => [...historyTasks].sort((a, b) => (a.updated_at < b.updated_at ? 1 : -1)).slice(0, 3),
        [historyTasks]
    );

    const sourceLabel = useMemo(() => buildSourceLabel(tFormat), [tFormat]);

    return (
        <div className="flex w-full flex-col gap-8 pb-12">
            <PageHeader title={t('navHeading')} description={t('headerSubtitle')} />

            <AiToolCards />

            {continueItems.length > 0 && (
                <SectionCard
                    flush
                    title={t('recentWorkHeading')}
                    actions={
                        <CardLink onClick={() => setOpenAllWork(true)}>{t('viewAll')}</CardLink>
                    }
                >
                    <ul className="divide-y divide-neutral-200">
                        {continueItems.map((task) => {
                            const family = classifyFile(task.file_detail?.file_type);
                            const TaskIcon = FAMILY_ICON[family];
                            return (
                                <li key={task.id}>
                                    <button
                                        type="button"
                                        onClick={() => openTaskFromCard(task)}
                                        className="flex w-full items-center gap-3 px-4 py-3 text-start transition-colors hover:bg-neutral-50 md:px-5"
                                    >
                                        <TaskIcon
                                            size={20}
                                            aria-hidden
                                            className="shrink-0 text-neutral-500"
                                        />
                                        <span className="min-w-0 flex-1">
                                            <span className="block truncate text-body font-medium text-neutral-900">
                                                {taskDisplayName(
                                                    task,
                                                    tFormat,
                                                    t('topicBasedQuestionsFallback')
                                                )}
                                            </span>
                                            <span className="block text-caption text-neutral-600">
                                                {sourceLabel[family]} ·{' '}
                                                {relativeTime(task.updated_at, tFormat)}
                                            </span>
                                        </span>
                                        <StatusPill
                                            tone={statusTone(task.status)}
                                            className="shrink-0"
                                        >
                                            {statusLabel(task.status, tFormat)}
                                        </StatusPill>
                                    </button>
                                </li>
                            );
                        })}
                    </ul>
                </SectionCard>
            )}

            <RecentWorkDialog
                open={openAllWork}
                onOpenChange={setOpenAllWork}
                tasks={historyTasks}
                onPreviewTask={(task) => {
                    setOpenAllWork(false);
                    setPreviewTask(task);
                    setPreviewOpen(true);
                }}
            />

            {previewTask && (
                <AIQuestionsPreview
                    key={previewTask.id}
                    task={previewTask}
                    openQuestionsPreview={previewOpen}
                    setOpenQuestionsPreview={(open) => {
                        const next = typeof open === 'function' ? open(previewOpen) : open;
                        setPreviewOpen(next);
                        if (!next) {
                            setTimeout(() => setPreviewTask(null), 200);
                        }
                    }}
                    hideTrigger
                />
            )}
        </div>
    );
}
