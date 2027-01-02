/**
 * CRM → Calling → AI Agents.
 *
 * The home for the institute's Vacademy AI personas: what exists today, what
 * each one sounds like, and the create/edit flow. Saving here also registers the
 * agent as a campaign server-side, so workflows and the IVR can pick it by name.
 */
import { AiAgentsEnhancedHeader } from './-components/AiAgentsEnhancedHeader';
import { useEffect, useMemo, useRef, useState } from 'react';
import { createLazyFileRoute, Link } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import {
    CaretDown,
    Copy,
    DotsThreeVertical,
    PencilSimple,
    Play,
    Plus,
    SpinnerGap,
    Stop,
    Trash,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { MyButton } from '@/components/design-system/button';
import { StatusPill } from '@/components/design-system/status-chips';
import { FilterSelect } from '@/components/design-system/filter-select';
import { Skeleton } from '@/components/ui/skeleton';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { AiAgentEditorDialog } from './-components/ai-agent-editor-dialog';
import { UseCaseGallery } from './-components/use-case-gallery';
import { UseCaseWizardDialog } from './-components/use-case-wizard-dialog';
import type { AgentUseCase } from './-constants/use-cases';
import {
    blankAgent,
    deleteAgent,
    fetchAgents,
    voicePreviewUrl,
    sampleTextFor,
    agentLanguageLabel,
    agentVoiceLabel,
    type AiAgent,
} from './-services/ai-agents';
import { PageHeader } from '@/components/design-system/page-header';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { SearchField } from '@/components/design-system/search-field';

export const Route = createLazyFileRoute('/calling/ai-agents/')({
    component: AiAgentsPage,
});

type StatusFilter = 'ALL' | 'ENABLED' | 'DISABLED';
type DirectionFilter = 'ALL' | 'OUTBOUND' | 'INBOUND' | 'BOTH';

const DIRECTION_LABEL: Record<string, string> = {
    OUTBOUND: 'Outbound',
    INBOUND: 'Inbound',
    BOTH: 'Inbound + outbound',
};

/**
 * First readable sentence of a prompt. Real prompts are markdown — headings,
 * rules, bold, code fences — which renders as literal "#" and "____" noise in a
 * one-line preview, so strip the syntax and take the first prose we find.
 */
function promptPreview(text?: string): string {
    if (!text) return '';
    for (const rawLine of text.split('\n')) {
        const line = rawLine
            .replace(/^\s*#{1,6}\s*/, '') // headings
            .replace(/^\s*[-*+]\s+/, '') // bullets
            .replace(/^\s*\d+[.)]\s+/, '') // numbered list
            .replace(/^\s*>\s?/, '') // quotes
            .replace(/[*_`]+/g, '') // emphasis / code
            .replace(/^[-=_—\s]+$/, '') // rules and dividers
            .trim();
        if (line.length > 2) return line;
    }
    return '';
}

function AgentCard({
    agent,
    onEdit,
    onDuplicate,
    onDelete,
    isPreviewing,
    previewLoading,
    onTogglePreview,
}: {
    agent: AiAgent;
    onEdit: () => void;
    onDuplicate: () => void;
    onDelete: () => void;
    isPreviewing: boolean;
    previewLoading: boolean;
    onTogglePreview: () => void;
}) {
    const enabled = agent.enabled !== false;
    const direction = agent.direction ?? 'OUTBOUND';
    const preview = agent.openingLine?.trim() || promptPreview(agent.systemPrompt);
    const questions = agent.extractionQuestions?.length ?? 0;
    const facts = [
        questions > 0 && `Asks ${questions} ${questions === 1 ? 'question' : 'questions'}`,
        (agent.handoffNumbers ?? []).length > 0 && 'hands over to a person',
        agent.bookingPageId && 'books meetings',
    ].filter(Boolean);
    return (
        <article className="relative flex min-w-0 flex-col gap-3 rounded-xl border border-neutral-200 bg-card p-4 transition-colors hover:border-neutral-300 md:p-5">
            <header className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                    <h2>
                        <button
                            type="button"
                            onClick={onEdit}
                            title={agent.name}
                            className="line-clamp-2 text-start text-title text-neutral-900 outline-none after:absolute after:inset-0 after:rounded-xl focus-visible:after:ring-2 focus-visible:after:ring-ring"
                        >
                            {agent.name || 'Untitled agent'}
                        </button>
                    </h2>
                    <p className="mt-0.5 text-caption text-neutral-600">
                        {DIRECTION_LABEL[direction] ?? direction} ·{' '}
                        {agentLanguageLabel(agent.language)} · {agentVoiceLabel(agent.voice)} voice
                        {agent.maxCallMinutes ? ` · max ${agent.maxCallMinutes} min` : ''}
                    </p>
                </div>
                <StatusPill tone={enabled ? 'success' : 'neutral'}>
                    {enabled ? 'Active' : 'Disabled'}
                </StatusPill>
            </header>

            <p className="line-clamp-3 text-pretty text-body text-neutral-700">
                {preview ? `“${preview}”` : 'No opening line yet. It uses the standard one.'}
            </p>

            <footer className="relative mt-auto flex items-center gap-2 pt-1">
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    disable={previewLoading}
                    onClick={onTogglePreview}
                >
                    {previewLoading ? (
                        <SpinnerGap className="size-4 shrink-0 animate-spin" />
                    ) : isPreviewing ? (
                        <Stop className="size-4 shrink-0" />
                    ) : (
                        <Play className="size-4 shrink-0" />
                    )}
                    {isPreviewing ? 'Stop' : 'Hear voice'}
                </MyButton>
                {facts.length > 0 && (
                    <span className="min-w-0 flex-1 truncate text-caption text-neutral-500">
                        {facts.join(' · ')}
                    </span>
                )}
                <DropdownMenu>
                    <DropdownMenuTrigger asChild>
                        <MyButton
                            buttonType="text"
                            scale="small"
                            layoutVariant="icon"
                            className="ms-auto shrink-0"
                            aria-label={`More for ${agent.name || 'this agent'}`}
                        >
                            <DotsThreeVertical className="size-4" />
                        </MyButton>
                    </DropdownMenuTrigger>
                    <DropdownMenuContent align="end">
                        <DropdownMenuItem onClick={onEdit}>
                            <PencilSimple className="size-4" /> Edit
                        </DropdownMenuItem>
                        <DropdownMenuItem onClick={onDuplicate}>
                            <Copy className="size-4" /> Duplicate
                        </DropdownMenuItem>
                        <DropdownMenuItem
                            onClick={onDelete}
                            className="text-danger-600 focus:text-danger-700"
                        >
                            <Trash className="size-4" /> Delete
                        </DropdownMenuItem>
                    </DropdownMenuContent>
                </DropdownMenu>
            </footer>
        </article>
    );
}

function AiAgentsPage() {
    const instituteId = getCurrentInstituteId() ?? '';
    const queryClient = useQueryClient();
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading('AI Agents');
    }, [setNavHeading]);

    const agentsQuery = useQuery({
        queryKey: ['ai-agents', instituteId],
        queryFn: () => fetchAgents(instituteId),
        enabled: !!instituteId,
    });

    const [search, setSearch] = useState('');
    const [status, setStatus] = useState<StatusFilter>('ALL');
    const [direction, setDirection] = useState<DirectionFilter>('ALL');
    const [editing, setEditing] = useState<AiAgent | null>(null);
    const [pendingDelete, setPendingDelete] = useState<AiAgent | null>(null);
    // Use-case flow: pick a template → answer a few questions → the wizard hands
    // back a populated draft, which opens in the normal editor for review.
    const [pickedUseCase, setPickedUseCase] = useState<AgentUseCase | null>(null);
    const [galleryOpen, setGalleryOpen] = useState(false);

    // One preview at a time, keyed by agent id (blank id = never previewed).
    const [previewId, setPreviewId] = useState<string | null>(null);
    const [previewState, setPreviewState] = useState<'idle' | 'loading' | 'playing'>('idle');
    const audioRef = useRef<HTMLAudioElement | null>(null);

    const stopPreview = () => {
        audioRef.current?.pause();
        audioRef.current = null;
        setPreviewId(null);
        setPreviewState('idle');
    };

    // Never leave a sample playing after the page unmounts.
    useEffect(() => () => audioRef.current?.pause(), []);

    const togglePreview = (agent: AiAgent) => {
        if (previewId === agent.id) {
            stopPreview();
            return;
        }
        stopPreview();
        const audio = new Audio(voicePreviewUrl(agent, sampleTextFor(agent)));
        audioRef.current = audio;
        setPreviewId(agent.id ?? null);
        setPreviewState('loading');
        audio.onplaying = () => setPreviewState('playing');
        audio.onended = stopPreview;
        audio.onerror = () => {
            stopPreview();
            toast.error('Could not synthesize the sample — try again in a moment');
        };
        void audio.play().catch(() => {
            stopPreview();
            toast.error('Could not play the sample');
        });
    };

    const deleteMutation = useMutation({
        mutationFn: (agentId: string) => deleteAgent(agentId, instituteId),
        onSuccess: () => {
            toast.success('Agent deleted');
            setPendingDelete(null);
            queryClient.invalidateQueries({ queryKey: ['ai-agents', instituteId] });
            queryClient.invalidateQueries({
                queryKey: ['ai-calling-campaign-options', instituteId],
            });
        },
        onError: () => toast.error('Failed to delete agent'),
    });

    const agents = useMemo(() => agentsQuery.data ?? [], [agentsQuery.data]);

    const visible = useMemo(() => {
        const q = search.trim().toLowerCase();
        return agents.filter((a) => {
            if (status === 'ENABLED' && a.enabled === false) return false;
            if (status === 'DISABLED' && a.enabled !== false) return false;
            if (direction !== 'ALL' && (a.direction ?? 'OUTBOUND') !== direction) return false;
            if (!q) return true;
            return [a.name, a.openingLine, a.systemPrompt, a.voice, a.language]
                .filter(Boolean)
                .some((v) => (v as string).toLowerCase().includes(q));
        });
    }, [agents, search, status, direction]);

    const activeCount = agents.filter((a) => a.enabled !== false).length;

    const openNew = () => setEditing(blankAgent(instituteId));
    const openEdit = (a: AiAgent) => setEditing({ ...blankAgent(instituteId), ...a });
    // Duplicating drops the id so the save creates a fresh registry row.
    const openDuplicate = (a: AiAgent) =>
        setEditing({ ...blankAgent(instituteId), ...a, id: undefined, name: `${a.name} (copy)` });

    return (
        <LayoutContainer>
            <Helmet>
                <title>AI Agents</title>
            </Helmet>
            <div className="flex flex-col gap-5">
                <PageHeader
                    title="AI Agents"
                    description="Who speaks when the AI calls: the prompt, the opening line, the voice, and what each call should find out."
                    actions={
                        <>
                            <MyButton asChild buttonType="secondary" scale="medium">
                                <Link to="/settings" search={{ selectedTab: 'aiCalling' }}>
                                    Calling settings
                                </Link>
                            </MyButton>
                            <MyButton buttonType="primary" scale="medium" onClick={openNew}>
                                <Plus className="size-4" /> New agent
                            </MyButton>
                        </>
                    }
                />

                <AiAgentsEnhancedHeader total={agents.length} active={activeCount} />

                {!agentsQuery.isLoading && !agentsQuery.isError && agents.length > 0 && (
                    <div className="flex flex-wrap items-center gap-2">
                        <SearchField
                            value={search}
                            placeholder="Search agents"
                            onChange={(e) => setSearch(e.target.value)}
                        />
                        <FilterSelect
                            label="Status"
                            allLabel="All statuses"
                            value={status === 'ALL' ? '' : status}
                            onChange={(v) => setStatus((v || 'ALL') as StatusFilter)}
                            options={[
                                { value: 'ENABLED', label: 'Active' },
                                { value: 'DISABLED', label: 'Disabled' },
                            ]}
                        />
                        <FilterSelect
                            label="Direction"
                            allLabel="All directions"
                            value={direction === 'ALL' ? '' : direction}
                            onChange={(v) => setDirection((v || 'ALL') as DirectionFilter)}
                            options={[
                                { value: 'OUTBOUND', label: 'Outbound' },
                                { value: 'INBOUND', label: 'Inbound' },
                                { value: 'BOTH', label: 'Both' },
                            ]}
                        />
                        {visible.length !== agents.length && (
                            <span className="ms-1 text-caption text-neutral-600">
                                {visible.length} of {agents.length}
                            </span>
                        )}
                    </div>
                )}

                {agentsQuery.isLoading && (
                    <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
                        {[0, 1, 2].map((i) => (
                            <Skeleton key={i} className="h-44 w-full rounded-xl" />
                        ))}
                    </div>
                )}

                {agentsQuery.isError && (
                    <ErrorState
                        title="Could not load the AI agents"
                        onRetry={() => void agentsQuery.refetch()}
                        retrying={agentsQuery.isFetching}
                    />
                )}

                {/* No agents yet: the gallery IS the empty state — picking a use
                    case is a far better first step than a blank prompt box. */}
                {!agentsQuery.isLoading && !agentsQuery.isError && agents.length === 0 && (
                    <div className="flex flex-col gap-4">
                        <UseCaseGallery
                            onPick={setPickedUseCase}
                            title="No agents yet. Start from a use case"
                        />
                    </div>
                )}

                {!agentsQuery.isLoading && agents.length > 0 && visible.length === 0 && (
                    <EmptyState title="No agents match these filters" />
                )}

                {visible.length > 0 && (
                    <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
                        {visible.map((a) => (
                            <AgentCard
                                key={a.id ?? a.name}
                                agent={a}
                                onEdit={() => openEdit(a)}
                                onDuplicate={() => openDuplicate(a)}
                                onDelete={() => setPendingDelete(a)}
                                isPreviewing={previewId === a.id && previewState === 'playing'}
                                previewLoading={previewId === a.id && previewState === 'loading'}
                                onTogglePreview={() => togglePreview(a)}
                            />
                        ))}
                    </div>
                )}

                {/* With agents already set up the gallery stays out of the way,
                    one click from adding the next kind of agent. */}
                {!agentsQuery.isLoading && !agentsQuery.isError && agents.length > 0 && (
                    <Collapsible open={galleryOpen} onOpenChange={setGalleryOpen}>
                        <CollapsibleTrigger asChild>
                            <button
                                type="button"
                                className="flex w-full items-center gap-3 rounded-xl border border-neutral-200 px-4 py-3 text-start transition-colors hover:border-neutral-300 hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring md:px-5"
                            >
                                <span className="min-w-0">
                                    <span className="block text-body font-semibold text-neutral-900">
                                        Add an agent from a use case
                                    </span>
                                    <span className="block text-caption text-neutral-600">
                                        Doubt solving, mentoring, parent updates, admissions, fees
                                    </span>
                                </span>
                                <CaretDown
                                    className={cn(
                                        'ms-auto size-4 shrink-0 text-neutral-500 transition-transform',
                                        galleryOpen && 'rotate-180'
                                    )}
                                />
                            </button>
                        </CollapsibleTrigger>
                        <CollapsibleContent className="pt-4">
                            <UseCaseGallery onPick={setPickedUseCase} title="" subtitle="" />
                        </CollapsibleContent>
                    </Collapsible>
                )}

                {/* Where saved agents are used — reference only. */}
                {!agentsQuery.isLoading && !agentsQuery.isError && agents.length > 0 && (
                    <div className="max-w-prose text-body text-neutral-600">
                        <h2 className="text-body font-semibold text-neutral-900">
                            Using an agent in a workflow
                        </h2>
                        <p className="mt-1">
                            The workflow step “AI call”, bulk AI calls and the phone menu step “Talk
                            to AI agent” list the agents on this page by name. A disabled agent
                            stays saved but cannot be picked. When the call ends, the next steps can
                            use{' '}
                            <code className="rounded bg-neutral-100 px-1 text-caption">
                                callOutcome
                            </code>
                            ,{' '}
                            <code className="rounded bg-neutral-100 px-1 text-caption">
                                callDisposition
                            </code>{' '}
                            and{' '}
                            <code className="rounded bg-neutral-100 px-1 text-caption">
                                callAnswers
                            </code>
                            .
                        </p>
                    </div>
                )}
            </div>

            <UseCaseWizardDialog
                useCase={pickedUseCase}
                open={!!pickedUseCase}
                onOpenChange={(open) => !open && setPickedUseCase(null)}
                onDrafted={(draft) => {
                    setPickedUseCase(null);
                    setEditing(draft);
                }}
            />

            <AiAgentEditorDialog
                agent={editing}
                open={!!editing}
                onOpenChange={(open) => !open && setEditing(null)}
            />

            <AlertDialog
                open={!!pendingDelete}
                onOpenChange={(open) => !open && setPendingDelete(null)}
            >
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>Delete “{pendingDelete?.name}”?</AlertDialogTitle>
                        <AlertDialogDescription>
                            The agent is removed from the registry and from the campaigns list, so
                            any workflow or IVR step still pointing at it will stop working. This
                            can&apos;t be undone.
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel disabled={deleteMutation.isPending}>
                            Cancel
                        </AlertDialogCancel>
                        <AlertDialogAction
                            className="bg-danger-600 text-white hover:bg-danger-700"
                            disabled={deleteMutation.isPending}
                            onClick={(e) => {
                                e.preventDefault();
                                if (pendingDelete?.id) deleteMutation.mutate(pendingDelete.id);
                            }}
                        >
                            {deleteMutation.isPending ? 'Deleting…' : 'Delete agent'}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </LayoutContainer>
    );
}
