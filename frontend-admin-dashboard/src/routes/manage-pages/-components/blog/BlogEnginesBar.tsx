import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Buildings, Globe, Plus } from '@phosphor-icons/react';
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
    connected: 'bg-emerald-50 text-emerald-700',
    updating: 'bg-amber-50 text-amber-700',
    hook_failed: 'bg-rose-50 text-rose-700',
    not_showing: 'bg-rose-50 text-rose-700',
    no_hook: 'bg-amber-50 text-amber-700',
    waiting: 'bg-neutral-100 text-neutral-600',
    paused: 'bg-neutral-100 text-neutral-600',
};

/** Whether the website really shows the posts, next to its tab (checked on the website itself). */
const ConnectionPill = ({ c }: { c: WebsiteConnection }) => (
    <span className={cn('rounded-full px-1.5 py-0.5 text-[11px] font-medium', PILL[c.state])} title={c.detail}>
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
        <div className="flex flex-col gap-2 px-6 pt-6 lg:px-8 lg:pt-8">
            <div className="flex flex-wrap items-center gap-2" role="tablist" aria-label="Blogs">
                {list.map((e) => {
                    const active = e.destination_id ? e.id === selectedId : selectedId === null;
                    return (
                        <button
                            key={e.id}
                            type="button"
                            role="tab"
                            aria-selected={active}
                            onClick={() => onSelect(e.destination_id ? e : null)}
                            className={cn(
                                'flex items-center gap-2 rounded-lg border px-3 py-1.5 text-sm transition',
                                active
                                    ? 'border-primary-500 bg-primary-50 text-primary-700'
                                    : 'border-neutral-200 bg-white text-neutral-700 hover:border-neutral-300'
                            )}
                        >
                            {e.destination_id ? <Globe className="size-4" /> : <Buildings className="size-4" />}
                            {engineLabel(e)}
                            {e.connection && <ConnectionPill c={e.connection} />}
                            <span
                                className={cn('size-2 rounded-full', e.enabled ? 'bg-emerald-500' : 'bg-neutral-300')}
                                aria-label={e.enabled ? 'Writing on schedule' : 'Off'}
                            />
                        </button>
                    );
                })}
                {canManage &&
                    withoutEngine.map((w) => (
                        <button
                            key={w.id}
                            type="button"
                            disabled={enable.isPending}
                            onClick={() => enable.mutate(w.id)}
                            className="flex items-center gap-2 rounded-lg border border-dashed border-neutral-300 bg-white px-3 py-1.5 text-sm text-neutral-600 hover:border-neutral-400"
                        >
                            <Globe className="size-4" /> Set up {w.name}
                        </button>
                    ))}
                {canManage && (
                    <button
                        type="button"
                        onClick={() => setAdding(true)}
                        className="flex items-center gap-1.5 rounded-lg border border-dashed border-primary-300 bg-white px-3 py-1.5 text-sm font-medium text-primary-600 hover:bg-primary-50"
                    >
                        <Plus className="size-4" /> Add website
                    </button>
                )}
            </div>
            {(() => {
                const sel = list.find((e) => e.destination_id && e.id === selectedId);
                return sel?.connection ? (
                    <p className="text-xs text-neutral-500">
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
                <p className="text-xs text-neutral-500">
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
