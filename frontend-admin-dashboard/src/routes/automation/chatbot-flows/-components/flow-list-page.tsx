import { useEffect, useState } from 'react';
import { FlowsEnhancedCounts } from './FlowsEnhancedCounts';
import { useNavigate } from '@tanstack/react-router';
import {
    Plus,
    Copy,
    Trash,
    Play,
    Pause,
    ChartBar,
    Warning,
    type Icon,
} from '@phosphor-icons/react';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import {
    listChatbotFlows,
    deleteChatbotFlow,
    duplicateChatbotFlow,
    activateChatbotFlow,
    deactivateChatbotFlow,
    fetchChatbotFlowAiUsage,
} from '../-services/chatbot-flow-api';
import { ChatbotFlowDTO } from '@/types/chatbot-flow/chatbot-flow-types';
import { getInstituteId } from '@/constants/helper';
import { SessionViewer } from './session-viewer';
import { FlowAiUsagePanel } from './flow-ai-usage-panel';
import { PageHeader } from '@/components/design-system/page-header';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatDateTime } from '@/lib/formatters';

export function FlowListPage() {
    const { t } = useTranslation('automationFlowListPage');
    const { t: tCrm } = useTranslation('crmPages');
    const [flows, setFlows] = useState<ChatbotFlowDTO[]>([]);
    const [loading, setLoading] = useState(true);
    const [viewingSessionsFlow, setViewingSessionsFlow] = useState<ChatbotFlowDTO | null>(null);
    const [tab, setTab] = useState<'flows' | 'usage'>('flows');
    /**
     * Null = not known yet (or the check failed). Only an explicit `false` means the
     * institute is out of AI credits and the engine has stopped calling the model —
     * an unknown state must not render as a scary banner.
     */
    const [aiEnabled, setAiEnabled] = useState<boolean | null>(null);
    const navigate = useNavigate();
    const instituteId = getInstituteId() || '';

    const loadFlows = async () => {
        try {
            setLoading(true);
            const data = await listChatbotFlows(instituteId);
            setFlows(data);
        } catch (err) {
            toast.error(t('toast.loadFailed'));
        } finally {
            setLoading(false);
        }
    };

    useEffect(() => {
        loadFlows();
        // Funding state for the AI Reply steps. Best effort — if the credits service
        // can't be reached we say nothing rather than claiming the bot is broken.
        fetchChatbotFlowAiUsage()
            .then((usage) => setAiEnabled(usage.aiEnabled))
            .catch(() => setAiEnabled(null));
    }, []);

    const handleCreate = () => {
        navigate({ to: '/automation/chatbot-flows/new' as any });
    };

    const handleEdit = (flowId: string) => {
        navigate({ to: `/automation/chatbot-flows/${flowId}` });
    };

    const handleDuplicate = async (flowId: string) => {
        try {
            await duplicateChatbotFlow(flowId);
            toast.success(t('toast.duplicated'));
            loadFlows();
        } catch {
            toast.error(t('toast.duplicateFailed'));
        }
    };

    const handleDelete = async (flowId: string) => {
        if (!confirm(t('confirmArchive'))) return;
        try {
            await deleteChatbotFlow(flowId);
            toast.success(t('toast.archived'));
            loadFlows();
        } catch {
            toast.error(t('toast.archiveFailed'));
        }
    };

    const handleToggleStatus = async (flow: ChatbotFlowDTO) => {
        try {
            if (flow.status === 'ACTIVE') {
                await deactivateChatbotFlow(flow.id!);
                toast.success(t('toast.deactivated'));
            } else {
                await activateChatbotFlow(flow.id!);
                toast.success(t('toast.activated'));
            }
            loadFlows();
        } catch (err: unknown) {
            const msg = err instanceof Error ? err.message : t('toast.toggleFailed');
            toast.error(msg);
        }
    };

    const status: Record<string, { tone: StatusTone; label: string }> = {
        ACTIVE: { tone: 'success', label: tCrm('flows.active') },
        INACTIVE: { tone: 'warning', label: tCrm('flows.inactive') },
        ARCHIVED: { tone: 'danger', label: tCrm('flows.archived') },
        DRAFT: { tone: 'neutral', label: tCrm('flows.draft') },
    };

    // If viewing sessions for a flow, render the session viewer
    if (viewingSessionsFlow) {
        return (
            <SessionViewer
                flowId={viewingSessionsFlow.id!}
                flowName={viewingSessionsFlow.name}
                onBack={() => setViewingSessionsFlow(null)}
            />
        );
    }

    const newFlow = (
        <MyButton onClick={handleCreate}>
            <Plus size={16} />
            {t('newFlow')}
        </MyButton>
    );

    return (
        <div className="flex w-full flex-col gap-5">
            <PageHeader title={t('title')} description={t('subtitle')} actions={newFlow} />

            {aiEnabled === false && (
                <div className="flex items-start gap-2 rounded-lg border border-warning-200 bg-warning-50 p-3 text-body text-neutral-700">
                    <Warning size={18} className="mt-0.5 shrink-0 text-warning-600" />
                    <div>
                        <p className="font-medium text-neutral-900">{t('aiPaused.title')}</p>
                        <p className="mt-0.5">
                            {t('aiPaused.body')}{' '}
                            <button
                                type="button"
                                onClick={() => setTab('usage')}
                                className="font-medium text-primary-600 underline-offset-2 hover:underline"
                            >
                                {t('aiPaused.seeUsage')}
                            </button>
                        </p>
                    </div>
                </div>
            )}

            <Tabs value={tab} onValueChange={(value) => setTab(value as typeof tab)}>
                <TabsList variant="line">
                    <TabsTrigger value="flows">{t('tabs.flows')}</TabsTrigger>
                    <TabsTrigger value="usage">{t('tabs.usage')}</TabsTrigger>
                </TabsList>
            </Tabs>

            {tab !== 'usage' && !loading && (
                <FlowsEnhancedCounts statuses={flows.map((f) => f.status ?? 'DRAFT')} />
            )}

            {tab === 'usage' ? (
                <FlowAiUsagePanel />
            ) : loading ? (
                <div className="flex flex-col gap-2" role="status" aria-label={t('loading')}>
                    {[0, 1, 2].map((i) => (
                        <Skeleton key={i} className="h-16 w-full" />
                    ))}
                </div>
            ) : flows.length === 0 ? (
                <EmptyState title={t('empty.message')} description={t('empty.hint')} />
            ) : (
                <ul className="divide-y divide-neutral-200 rounded-lg border border-neutral-200 bg-card">
                    {flows.map((flow) => {
                        const state = status[flow.status ?? 'DRAFT'] ?? status.DRAFT!;
                        const active = flow.status === 'ACTIVE';
                        return (
                            <li
                                key={flow.id}
                                onClick={() => handleEdit(flow.id!)}
                                className="flex cursor-pointer items-center justify-between gap-3 px-4 py-3 transition-colors hover:bg-neutral-50"
                            >
                                <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                                    <div className="flex flex-wrap items-center gap-2">
                                        <button
                                            type="button"
                                            onClick={() => handleEdit(flow.id!)}
                                            className="text-start text-body font-semibold text-neutral-900 hover:underline"
                                        >
                                            {flow.name}
                                        </button>
                                        <StatusPill tone={state.tone}>{state.label}</StatusPill>
                                    </div>
                                    {flow.description && (
                                        <p className="text-body text-neutral-600">{flow.description}</p>
                                    )}
                                    <p className="text-caption text-neutral-500">
                                        {[
                                            flow.channelType && channelName(flow.channelType),
                                            t('updated', {
                                                date: flow.updatedAt
                                                    ? formatDateTime(flow.updatedAt)
                                                    : t('notAvailable'),
                                            }),
                                        ]
                                            .filter(Boolean)
                                            .join(' · ')}
                                    </p>
                                </div>
                                <div
                                    className="flex shrink-0 items-center gap-1"
                                    onClick={(e) => e.stopPropagation()}
                                >
                                    <RowAction
                                        label={
                                            active ? t('actions.deactivate') : t('actions.activate')
                                        }
                                        icon={active ? Pause : Play}
                                        onClick={() => handleToggleStatus(flow)}
                                    />
                                    <RowAction
                                        label={t('actions.sessionsAndAnalytics')}
                                        icon={ChartBar}
                                        onClick={() => setViewingSessionsFlow(flow)}
                                    />
                                    <RowAction
                                        label={t('actions.duplicate')}
                                        icon={Copy}
                                        onClick={() => handleDuplicate(flow.id!)}
                                    />
                                    <RowAction
                                        label={t('actions.archive')}
                                        icon={Trash}
                                        onClick={() => handleDelete(flow.id!)}
                                    />
                                </div>
                            </li>
                        );
                    })}
                </ul>
            )}
        </div>
    );
}

/** "WHATSAPP_META" is what the server stores; people read the name of the channel. */
const channelName = (channel: string): string => {
    const [app, provider] = channel.split('_');
    const name = app === 'WHATSAPP' ? 'WhatsApp' : app ?? '';
    const by: Record<string, string> = { META: 'Meta', WATI: 'WATI', COMBOT: 'Combot' };
    return provider ? `${name} (${by[provider] ?? provider})` : name;
};

const RowAction = ({
    label,
    icon: ActionIcon,
    onClick,
}: {
    label: string;
    icon: Icon;
    onClick: () => void;
}) => (
    <button
        type="button"
        onClick={onClick}
        title={label}
        aria-label={label}
        className="rounded-md p-2 text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-900"
    >
        <ActionIcon size={16} />
    </button>
);
