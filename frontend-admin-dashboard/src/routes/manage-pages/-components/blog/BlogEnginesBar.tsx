import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Buildings, Globe, Plus, Trash } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { useToast } from '@/hooks/use-toast';
import { getInstituteId } from '@/constants/helper';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import {
    addEngine,
    apiError,
    listEngines,
    removeEngine,
    type BlogEngineSummary,
} from '../../-services/blog-topics-api';
import { listBlogDestinations } from '../../-services/blog-destinations-service';

/**
 * Blog engine page → which engine: the institute's own, or one per website
 * (Blog → Websites). An institute with several products (telleo.ai,
 * evalezy.com, ...) gives each website its own engine: it writes about that
 * website's product and its posts go to that website only.
 */

export const engineLabel = (e: BlogEngineSummary) =>
    e.destination_id ? e.website?.name || e.name || 'Website' : 'Your institute';

interface BlogEnginesBarProps {
    /** null = the institute's own engine. */
    selectedId: string | null;
    onSelect: (engine: BlogEngineSummary | null) => void;
}

export const BlogEnginesBar = ({ selectedId, onSelect }: BlogEnginesBarProps) => {
    const instituteId = getInstituteId();
    const canManage = isAdminForInstitute(instituteId);
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const [adding, setAdding] = useState('');

    const engines = useQuery({ queryKey: ['blog-engines'], queryFn: listEngines });
    const websites = useQuery({
        queryKey: ['catalogue-blog-destinations', instituteId],
        queryFn: () => listBlogDestinations(instituteId!),
        enabled: !!instituteId && canManage,
    });

    const list = Array.isArray(engines.data) ? engines.data : [];
    const withEngine = new Set(list.map((e) => e.destination_id).filter(Boolean));
    const free = (Array.isArray(websites.data) ? websites.data : []).filter((w) => !withEngine.has(w.id));

    const add = useMutation({
        mutationFn: (destinationId: string) => addEngine(destinationId),
        onSuccess: (engine) => {
            setAdding('');
            queryClient.invalidateQueries({ queryKey: ['blog-engines'] });
            onSelect(engine);
            toast({
                title: 'Engine added',
                description: `${engineLabel(engine)} has its own blog engine. Set what it writes about and when, then switch it on.`,
            });
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: apiError(err).message || 'Could not add the engine',
                variant: 'destructive',
            }),
    });

    const remove = useMutation({
        mutationFn: (id: string) => removeEngine(id),
        onSuccess: () => {
            queryClient.invalidateQueries({ queryKey: ['blog-engines'] });
            onSelect(null);
            toast({ title: 'Engine removed', description: 'Its posts stay as they are.' });
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: apiError(err).message || 'Could not remove the engine',
                variant: 'destructive',
            }),
    });

    if (!engines.data) return null;
    const selected = list.find((e) => e.id === selectedId) ?? null;

    return (
        <div className="flex flex-col gap-3 px-6 pt-6 lg:px-8 lg:pt-8">
            <div className="flex flex-wrap items-center gap-2">
                {list.map((e) => {
                    const active = e.destination_id ? e.id === selectedId : selectedId === null;
                    return (
                        <button
                            key={e.id}
                            type="button"
                            onClick={() => onSelect(e.destination_id ? e : null)}
                            className={cn(
                                'flex items-center gap-2 rounded-lg border px-3 py-1.5 text-sm transition',
                                active
                                    ? 'border-primary-500 bg-primary-50 text-primary-700'
                                    : 'border-neutral-200 bg-white text-neutral-700 hover:border-neutral-300'
                            )}
                        >
                            {e.destination_id ? (
                                <Globe className="size-4" />
                            ) : (
                                <Buildings className="size-4" />
                            )}
                            {engineLabel(e)}
                            <span
                                className={cn(
                                    'size-2 rounded-full',
                                    e.enabled ? 'bg-emerald-500' : 'bg-neutral-300'
                                )}
                                aria-label={e.enabled ? 'On' : 'Off'}
                            />
                        </button>
                    );
                })}
                {canManage && free.length > 0 && (
                    <label className="flex items-center gap-1 rounded-lg border border-dashed border-neutral-300 bg-white px-2 py-1 text-sm text-neutral-600">
                        <Plus className="size-4" />
                        <select
                            aria-label="Add an engine for a website"
                            className="bg-transparent text-sm outline-none"
                            value={adding}
                            disabled={add.isPending}
                            onChange={(ev) => {
                                setAdding(ev.target.value);
                                if (ev.target.value) add.mutate(ev.target.value);
                            }}
                        >
                            <option value="">Engine for a website…</option>
                            {free.map((w) => (
                                <option key={w.id} value={w.id}>
                                    {w.name}
                                </option>
                            ))}
                        </select>
                    </label>
                )}
                {canManage && selected?.destination_id && (
                    <button
                        type="button"
                        aria-label="Remove this website's engine"
                        className="ml-auto flex items-center gap-1 rounded-md px-2 py-1 text-xs text-neutral-500 hover:bg-neutral-100 hover:text-danger-600"
                        onClick={() => {
                            if (
                                window.confirm(
                                    `Remove the blog engine of ${engineLabel(selected)}? Its posts stay as they are.`
                                )
                            ) {
                                remove.mutate(selected.id);
                            }
                        }}
                    >
                        <Trash className="size-4" /> Remove engine
                    </button>
                )}
            </div>
            {canManage && list.length === 1 && free.length === 0 && (
                <p className="text-xs text-neutral-500">
                    Run several products? Add each website under Blog, Websites, then give it its own engine
                    here: it writes about that product and posts to that website only.
                </p>
            )}
        </div>
    );
};
