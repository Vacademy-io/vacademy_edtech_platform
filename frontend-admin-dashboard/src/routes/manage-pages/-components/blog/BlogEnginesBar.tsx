import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { LINE_TABS } from '@/components/ui/tabs';
import { cn } from '@/lib/utils';
import { useToast } from '@/hooks/use-toast';
import { getInstituteId } from '@/constants/helper';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import {
    addEngine,
    apiError,
    listEngines,
    type BlogEngineSummary,
    type WebsiteConnection,
} from '../../-services/blog-topics-api';
import { listBlogDestinations } from '../../-services/blog-destinations-service';
import { AddWebsiteDialog } from './AddWebsiteDialog';

/**
 * Blog engine page → which blog: your institute's own, or one of your
 * websites. Each website has its own engine (what to write about, when) and
 * its own connection; "+ Add website" adds both in one step.
 */

const PILL: Record<WebsiteConnection['state'], string> = {
    connected: 'bg-success-50 text-success-700',
    updating: 'bg-warning-50 text-warning-700',
    hook_failed: 'bg-danger-50 text-danger-700',
    not_showing: 'bg-danger-50 text-danger-700',
    no_hook: 'bg-warning-50 text-warning-700',
    waiting: 'bg-neutral-100 text-neutral-700',
    paused: 'bg-neutral-100 text-neutral-700',
};

/** Whether the website really shows the posts, next to its tab (checked on the website itself). */
const ConnectionPill = ({ c }: { c: WebsiteConnection }) => (
    <span className={cn('rounded-full px-2 py-0.5 text-caption font-medium', PILL[c.state])} title={c.detail}>
        {c.label}
    </span>
);

/**
 * Tab order: websites whose posts are live first, then the other websites,
 * then the institute's own blog.
 */
const RANK: Record<WebsiteConnection['state'], number> = {
    connected: 0,
    updating: 1,
    no_hook: 2,
    waiting: 2,
    not_showing: 2,
    hook_failed: 2,
    paused: 3,
};
export const sortEngines = (list: BlogEngineSummary[]) =>
    [...list].sort((a, b) => {
        const rank = (e: BlogEngineSummary) => (e.destination_id ? RANK[e.connection?.state ?? 'waiting'] ?? 2 : 9);
        return rank(a) - rank(b);
    });

export const engineLabel = (e: BlogEngineSummary) =>
    e.destination_id ? e.website?.name || e.name || 'Website' : 'Your institute';

interface BlogEnginesBarProps {
    /** null = the institute's own engine; undefined = nothing chosen yet (opens the first tab). */
    selectedId: string | null | undefined;
    /** justAdded = a website added right now: its tab opens "Connect your website". */
    onSelect: (engine: BlogEngineSummary | null, justAdded?: boolean) => void;
}

export const BlogEnginesBar = ({ selectedId, onSelect }: BlogEnginesBarProps) => {
    const instituteId = getInstituteId();
    const canManage = isAdminForInstitute(instituteId);
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const [adding, setAdding] = useState(false);

    const engines = useQuery({
        queryKey: ['blog-engines'],
        queryFn: listEngines,
        // a website being rebuilt: check again until its post shows
        refetchInterval: (q) =>
            (Array.isArray(q.state.data) ? q.state.data : []).some((e) => e.connection?.state === 'updating')
                ? 60_000
                : false,
    });
    const websites = useQuery({
        queryKey: ['catalogue-blog-destinations', instituteId],
        queryFn: () => listBlogDestinations(instituteId!),
        enabled: !!instituteId && canManage,
    });

    const list = sortEngines(Array.isArray(engines.data) ? engines.data : []);
    const first = list[0];

    // nothing chosen yet: open the first tab (a live website when there is one)
    useEffect(() => {
        if (selectedId !== undefined || !engines.data) return;
        onSelect(first?.destination_id ? first : null);
    }, [selectedId, engines.data, first, onSelect]);
    const withEngine = new Set(list.map((e) => e.destination_id).filter(Boolean));
    // websites added before engines were per website: one click gives them theirs
    const withoutEngine = (Array.isArray(websites.data) ? websites.data : []).filter((w) => !withEngine.has(w.id));

    const enable = useMutation({
        mutationFn: (destinationId: string) => addEngine(destinationId),
        onSuccess: (engine) => {
            queryClient.invalidateQueries({ queryKey: ['blog-engines'] });
            onSelect(engine);
        },
        onError: (err) =>
            toast({ title: 'Error', description: apiError(err).message || 'Could not set up the website', variant: 'destructive' }),
    });

    if (!engines.data) return null;

    return (
        <div className="flex flex-col gap-3">
            <div className="flex flex-wrap items-end justify-between gap-x-6 gap-y-3">
                <div className={cn(LINE_TABS.list, 'min-w-0 flex-1')} role="tablist" aria-label="Blogs">
                    {list.map((e) => {
                        const active = e.destination_id ? e.id === selectedId : selectedId === null;
                        const state = e.enabled ? 'Writing on schedule' : 'Off';
                        return (
                            <button
                                key={e.id}
                                type="button"
                                role="tab"
                                aria-selected={active}
                                data-state={active ? 'active' : 'inactive'}
                                onClick={() => onSelect(e.destination_id ? e : null)}
                                className={cn(LINE_TABS.trigger, 'gap-2')}
                            >
                                {engineLabel(e)}
                                {e.connection && <ConnectionPill c={e.connection} />}
                                <span
                                    role="img"
                                    className={cn(
                                        'size-2 rounded-full',
                                        e.enabled ? 'bg-success-500' : 'bg-neutral-300'
                                    )}
                                    aria-label={state}
                                    title={state}
                                />
                            </button>
                        );
                    })}
                </div>
                {canManage && (
                    <div className="flex flex-wrap items-center gap-2">
                        {withoutEngine.map((w) => (
                            <MyButton
                                key={w.id}
                                buttonType="secondary"
                                scale="medium"
                                disable={enable.isPending}
                                onClick={() => enable.mutate(w.id)}
                            >
                                Set up {w.name}
                            </MyButton>
                        ))}
                        <MyButton buttonType="secondary" scale="medium" onClick={() => setAdding(true)}>
                            <Plus className="size-4" /> Add website
                        </MyButton>
                    </div>
                )}
            </div>
            {(() => {
                const sel = list.find((e) => e.destination_id && e.id === selectedId);
                return sel?.connection ? (
                    <p className="text-caption text-neutral-600">
                        <span className="font-medium text-neutral-700">{sel.connection.label}:</span> {sel.connection.detail}
                        {sel.connection.post_url && (
                            <>
                                {' '}
                                <a
                                    href={sel.connection.post_url}
                                    target="_blank"
                                    rel="noreferrer"
                                    className="font-medium text-primary-600 hover:underline"
                                >
                                    Open the newest post
                                </a>
                            </>
                        )}
                    </p>
                ) : null;
            })()}
            {canManage && list.length === 1 && withoutEngine.length === 0 && (
                <p className="text-caption text-neutral-600">
                    Have a website for a product or brand? Add it: it gets its own posts about what it sells, published on
                    that website only.
                </p>
            )}
            <AddWebsiteDialog
                open={adding}
                onOpenChange={setAdding}
                onAdded={(engine) => {
                    toast({ title: `${engineLabel(engine)} added`, description: 'Next: connect your website.' });
                    onSelect(engine, true);
                }}
            />
        </div>
    );
};
