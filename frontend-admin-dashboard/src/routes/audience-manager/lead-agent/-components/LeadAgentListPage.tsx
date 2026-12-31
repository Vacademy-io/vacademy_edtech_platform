import { useEffect, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { EmptyState, ErrorState } from '@/routes/manage-pages/site-assistant/-components/TabStates';
import type { LeadAgent } from '../-types';
import { MODE_LABEL } from '../-utils/lead-agent-options';
import { useLeadAgents } from '../-hooks/use-lead-agent';
import { apiErrorMessage, apiErrorStatus } from '../-services/lead-agent-api';
import { AgentStatusSwitch, WorkersOnline } from './AgentStatusControls';
import { CreateAgentDialog } from './CreateAgentDialog';
import { PageHeader } from '@/components/design-system/page-header';

const WHAT_IT_DOES =
    'It reads what you sell and who buys it, finds organisations on the web, scores how well they fit and looks for a way to reach the right person. The best ones go into your lead list every day, up to your daily limit.';

function AgentCard({ agent }: { agent: LeadAgent }) {
    const delivered = agent.today?.delivered ?? 0;
    const review = agent.review_waiting ?? agent.today?.review;
    return (
        <article className="relative flex min-w-0 flex-col gap-4 rounded-xl border border-neutral-200 bg-card p-4 transition-colors hover:border-neutral-300 md:p-5">
            <header className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                    <h2 className="text-title text-neutral-900">
                        <Link
                            to="/audience-manager/lead-agent/$agentId"
                            params={{ agentId: agent.id }}
                            className="outline-none after:absolute after:inset-0 after:rounded-xl focus-visible:after:ring-2 focus-visible:after:ring-ring"
                        >
                            {agent.name}
                        </Link>
                    </h2>
                    <p className="mt-0.5 truncate text-caption text-neutral-600">
                        List: {agent.audience_name || 'Unnamed list'}
                    </p>
                </div>
                <div className="relative">
                    <AgentStatusSwitch agent={agent} />
                </div>
            </header>
            <dl className="grid grid-cols-3 gap-4">
                {[
                    { label: 'Delivered today', value: `${delivered} of ${agent.daily_quota}` },
                    {
                        label:
                            agent.review_waiting !== undefined
                                ? 'Waiting for approval'
                                : 'To approve today',
                        value: review === undefined ? '—' : String(review),
                    },
                    { label: 'Runs on', value: MODE_LABEL[agent.mode] },
                ].map((fact) => (
                    <div key={fact.label} className="min-w-0">
                        <dt className="text-caption text-neutral-600">{fact.label}</dt>
                        <dd className="text-body font-semibold tabular-nums text-neutral-900">
                            {fact.value}
                        </dd>
                    </div>
                ))}
            </dl>
            {agent.mode !== 'REMOTE' && <WorkersOnline count={agent.workers_online} />}
            {agent.last_error && (
                <p className="line-clamp-2 text-caption text-danger-600">
                    Last problem: {agent.last_error}
                </p>
            )}
        </article>
    );
}

/** /audience-manager/lead-agent: every agent of the institute, plus "New Lead Agent". */
export function LeadAgentListPage() {
    const { setNavHeading } = useNavHeadingStore();
    const [createOpen, setCreateOpen] = useState(false);
    const agentsQuery = useLeadAgents();
    const agents = (agentsQuery.data ?? []).filter((a) => a.status !== 'ARCHIVED');

    useEffect(() => {
        setNavHeading('Lead Agent');
    }, [setNavHeading]);

    const notEnabled = [403, 404].includes(apiErrorStatus(agentsQuery.error) ?? 0);

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title="Lead Agent"
                description="Finds organisations that fit what you sell and puts the good ones into a lead list every day."
                actions={
                    !notEnabled && (
                        <MyButton
                            type="button"
                            buttonType="primary"
                            onClick={() => setCreateOpen(true)}
                            disable={agentsQuery.isLoading}
                            className="shrink-0"
                        >
                            <Plus className="size-4" /> New Lead Agent
                        </MyButton>
                    )
                }
            />

            {agentsQuery.isLoading ? (
                <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                    <Skeleton className="h-40 w-full rounded-xl" />
                    <Skeleton className="h-40 w-full rounded-xl" />
                </div>
            ) : agentsQuery.isError ? (
                notEnabled ? (
                    <EmptyState title="Lead Agent is not on for your institute yet">
                        {WHAT_IT_DOES} Ask your account manager to turn it on.
                    </EmptyState>
                ) : (
                    <ErrorState
                        message={apiErrorMessage(agentsQuery.error, 'Could not load your agents.')}
                        onRetry={() => void agentsQuery.refetch()}
                    />
                )
            ) : agents.length === 0 ? (
                <EmptyState title="No Lead Agent yet">{WHAT_IT_DOES}</EmptyState>
            ) : (
                <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                    {agents.map((a) => (
                        <AgentCard key={a.id} agent={a} />
                    ))}
                </div>
            )}

            <CreateAgentDialog
                open={createOpen}
                onOpenChange={setCreateOpen}
                agents={agentsQuery.data}
            />
        </div>
    );
}
