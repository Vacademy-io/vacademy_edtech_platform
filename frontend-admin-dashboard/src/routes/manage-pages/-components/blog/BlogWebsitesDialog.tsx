import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { formatDistanceToNow } from 'date-fns';
import {
    ArrowClockwise,
    ArrowSquareOut,
    CaretDown,
    CaretUp,
    Code,
    Copy,
    Globe,
    PencilSimple,
    Plus,
    Trash,
} from '@phosphor-icons/react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { useToast } from '@/hooks/use-toast';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { useCataloguePermissions } from '../../-hooks/use-catalogue-permissions';
import {
    blogFeedUrl,
    createBlogDestination,
    deleteBlogDestination,
    listBlogDestinations,
    rebuildBlogDestination,
    updateBlogDestination,
    type BlogDestination,
    type BlogDestinationInput,
} from '../../-services/blog-destinations-service';
import { WebsiteSetupCode } from './WebsiteSetupCode';

/**
 * Blog → Websites: external sites (telleo.ai, evalezy.com, a client's own
 * site) that show these posts. Each site reads its feed when it builds; when a
 * live post is published, edited or taken down, the site's deploy hook is
 * called about a minute later so it rebuilds with the change.
 */

const errorText = (err: unknown, fallback: string) =>
    (err as { response?: { data?: { ex?: string; message?: string } } })?.response?.data?.ex ??
    (err as { response?: { data?: { message?: string } } })?.response?.data?.message ??
    fallback;

const ago = (iso?: string | null) => {
    if (!iso) return null;
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? null : formatDistanceToNow(d, { addSuffix: true });
};

const lastRebuildLine = (d: BlogDestination) => {
    if (!d.has_hook) return { tone: 'text-neutral-500', text: 'No deploy hook: the site picks up posts on its next build' };
    if (d.status === 'PAUSED') return { tone: 'text-neutral-500', text: 'Paused: posts are in the feed, the site is not rebuilt' };
    if (d.pending) return { tone: 'text-primary-600', text: 'Rebuild queued, about a minute after the last change' };
    if (!d.last_result) return { tone: 'text-neutral-500', text: 'Not rebuilt yet' };
    const when = ago(d.last_triggered_at);
    if (d.last_result === 'OK') return { tone: 'text-success-600', text: `Rebuild started ${when ?? ''}`.trim() };
    return {
        tone: 'text-danger-600',
        text: `Rebuild failed ${when ?? ''}: ${d.last_error ?? 'unknown error'}`,
    };
};

interface FormState {
    name: string;
    blog_url: string;
    hook_url: string;
    hook_secret: string;
    categories: string;
    paused: boolean;
    removeHook: boolean;
    removeSecret: boolean;
}

const emptyForm: FormState = {
    name: '',
    blog_url: '',
    hook_url: '',
    hook_secret: '',
    categories: '',
    paused: false,
    removeHook: false,
    removeSecret: false,
};

const toForm = (d: BlogDestination): FormState => ({
    ...emptyForm,
    name: d.name,
    blog_url: d.blog_url,
    categories: d.categories.join(', '),
    paused: d.status === 'PAUSED',
});

/** Undefined hook/secret = keep what is stored; '' = remove it. */
const toInput = (f: FormState): BlogDestinationInput => ({
    name: f.name.trim(),
    blog_url: f.blog_url.trim(),
    hook_url: f.removeHook ? '' : f.hook_url.trim() || undefined,
    hook_secret: f.removeSecret ? '' : f.hook_secret.trim() || undefined,
    categories: f.categories
        .split(',')
        .map((c) => c.trim())
        .filter(Boolean),
    status: f.paused ? 'PAUSED' : 'ACTIVE',
});

interface BlogWebsitesDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
}

export const BlogWebsitesDialog = ({ open, onOpenChange }: BlogWebsitesDialogProps) => {
    const instituteId = getCurrentInstituteId();
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const { canPublish } = useCataloguePermissions();
    // null = the list; 'new' = add form; an id = edit form.
    const [editing, setEditing] = useState<string | null>(null);
    const [form, setForm] = useState<FormState>(emptyForm);
    // The website whose setup code is open; a website just added opens it.
    const [codeFor, setCodeFor] = useState<string | null>(null);

    const queryKey = ['catalogue-blog-destinations', instituteId];
    const { data, isLoading } = useQuery({
        queryKey,
        queryFn: () => listBlogDestinations(instituteId!),
        enabled: open && !!instituteId,
        // While a rebuild is queued, refresh so the line moves on by itself.
        refetchInterval: (q) => (Array.isArray(q.state.data) && q.state.data.some((d) => d.pending) ? 15000 : false),
    });
    const sites: BlogDestination[] = Array.isArray(data) ? data : [];
    const invalidate = () => queryClient.invalidateQueries({ queryKey });
    const current = editing && editing !== 'new' ? sites.find((s) => s.id === editing) : undefined;

    const save = useMutation({
        mutationFn: (f: FormState) =>
            editing === 'new'
                ? createBlogDestination(instituteId!, toInput(f))
                : updateBlogDestination(instituteId!, editing!, toInput(f)),
        onSuccess: (saved) => {
            toast({ title: editing === 'new' ? 'Website added' : 'Website saved' });
            if (editing === 'new' && saved?.id) setCodeFor(saved.id);
            setEditing(null);
            invalidate();
        },
        onError: (err) =>
            toast({ title: 'Could not save', description: errorText(err, 'Please check the details'), variant: 'destructive' }),
    });

    const rebuild = useMutation({
        mutationFn: (id: string) => rebuildBlogDestination(instituteId!, id),
        onSuccess: (d) => {
            toast(
                d.last_result === 'OK'
                    ? { title: 'Rebuild started', description: `${d.name} is rebuilding with the latest posts.` }
                    : { title: 'Rebuild failed', description: d.last_error ?? undefined, variant: 'destructive' }
            );
            invalidate();
        },
        onError: (err) =>
            toast({ title: 'Could not rebuild', description: errorText(err, 'Please try again'), variant: 'destructive' }),
    });

    const remove = useMutation({
        mutationFn: (id: string) => deleteBlogDestination(instituteId!, id),
        onSuccess: () => {
            toast({ title: 'Website removed' });
            invalidate();
        },
        onError: (err) =>
            toast({ title: 'Could not remove', description: errorText(err, 'Please try again'), variant: 'destructive' }),
    });

    const copyFeed = async (d: BlogDestination) => {
        try {
            await navigator.clipboard.writeText(blogFeedUrl(d));
            toast({ title: 'Feed address copied' });
        } catch {
            toast({ title: 'Could not copy', description: blogFeedUrl(d), variant: 'destructive' });
        }
    };

    const startEdit = (d?: BlogDestination) => {
        setForm(d ? toForm(d) : emptyForm);
        setEditing(d ? d.id : 'new');
    };

    const set = <K extends keyof FormState>(key: K, value: FormState[K]) => setForm((f) => ({ ...f, [key]: value }));

    return (
        <Dialog
            open={open}
            onOpenChange={(o) => {
                if (!o) setEditing(null);
                onOpenChange(o);
            }}
        >
            <DialogContent className="flex max-h-[88vh] w-[94vw] max-w-2xl flex-col gap-4 overflow-hidden">
                <DialogHeader>
                    <DialogTitle className="flex items-center gap-2">
                        <Globe className="size-5" /> Websites
                    </DialogTitle>
                    <DialogDescription>
                        Show these posts on websites outside the platform. The site reads its feed when it builds, and
                        is rebuilt automatically a minute after a live post is published, edited or taken down.
                    </DialogDescription>
                </DialogHeader>

                <div className="min-h-0 flex-1 overflow-y-auto pr-1">
                    {editing ? (
                        <form
                            className="flex flex-col gap-4"
                            onSubmit={(e) => {
                                e.preventDefault();
                                save.mutate(form);
                            }}
                        >
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="bw-name">Name</Label>
                                <Input
                                    id="bw-name"
                                    value={form.name}
                                    onChange={(e) => set('name', e.target.value)}
                                    placeholder="Telleo.ai website"
                                    required
                                />
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="bw-url">Blog address</Label>
                                <Input
                                    id="bw-url"
                                    value={form.blog_url}
                                    onChange={(e) => set('blog_url', e.target.value)}
                                    placeholder="https://telleo.ai/blog"
                                    required
                                />
                                <p className="text-xs text-neutral-500">
                                    Where the site shows a post. A post&apos;s link is this address followed by its slug.
                                </p>
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="bw-hook">Deploy hook</Label>
                                <Input
                                    id="bw-hook"
                                    type="password"
                                    autoComplete="off"
                                    value={form.hook_url}
                                    disabled={form.removeHook}
                                    onChange={(e) => set('hook_url', e.target.value)}
                                    placeholder={
                                        current?.has_hook
                                            ? `Saved (${current.hook_host ?? 'hidden'}). Leave empty to keep it`
                                            : 'https://api.cloudflare.com/client/v4/pages/webhooks/deploy_hooks/...'
                                    }
                                />
                                <p className="text-xs text-neutral-500">
                                    From the site&apos;s hosting: Cloudflare Pages, Vercel or Netlify (Settings, Deploy
                                    hooks), or the site&apos;s own rebuild URL. Leave empty to use the feed only.
                                </p>
                                {current?.has_hook && (
                                    <label className="flex items-center gap-2 text-xs text-neutral-600">
                                        <input
                                            type="checkbox"
                                            checked={form.removeHook}
                                            onChange={(e) => set('removeHook', e.target.checked)}
                                        />
                                        Remove the saved deploy hook
                                    </label>
                                )}
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="bw-secret">Signing secret (optional)</Label>
                                <Input
                                    id="bw-secret"
                                    type="password"
                                    autoComplete="off"
                                    value={form.hook_secret}
                                    disabled={form.removeSecret}
                                    onChange={(e) => set('hook_secret', e.target.value)}
                                    placeholder={current?.has_secret ? 'Saved. Leave empty to keep it' : 'Only for a custom rebuild URL'}
                                />
                                <p className="text-xs text-neutral-500">
                                    When set, each call carries an X-Vacademy-Signature header (HMAC-SHA256 of the body)
                                    so the site can check it came from us.
                                </p>
                                {current?.has_secret && (
                                    <label className="flex items-center gap-2 text-xs text-neutral-600">
                                        <input
                                            type="checkbox"
                                            checked={form.removeSecret}
                                            onChange={(e) => set('removeSecret', e.target.checked)}
                                        />
                                        Remove the saved secret
                                    </label>
                                )}
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="bw-cats">Only these categories (optional)</Label>
                                <Input
                                    id="bw-cats"
                                    value={form.categories}
                                    onChange={(e) => set('categories', e.target.value)}
                                    placeholder="AI calling, Voice agents"
                                />
                                <p className="text-xs text-neutral-500">
                                    Comma separated. Empty sends every published post. Use it when one institute writes
                                    for more than one website.
                                </p>
                            </div>
                            <div className="flex items-center justify-between rounded-lg border border-neutral-200 px-3 py-2">
                                <div>
                                    <p className="text-sm font-medium text-neutral-700">Pause rebuilds</p>
                                    <p className="text-xs text-neutral-500">The feed keeps working; the site is not rebuilt.</p>
                                </div>
                                <Switch checked={form.paused} onCheckedChange={(v) => set('paused', v)} />
                            </div>
                            <div className="flex justify-end gap-2">
                                <MyButton type="button" buttonType="secondary" scale="medium" onClick={() => setEditing(null)}>
                                    Cancel
                                </MyButton>
                                <MyButton type="submit" buttonType="primary" scale="medium" disable={save.isPending}>
                                    {save.isPending ? 'Saving…' : 'Save'}
                                </MyButton>
                            </div>
                        </form>
                    ) : isLoading ? (
                        <div className="h-24 animate-pulse rounded-xl bg-neutral-100" />
                    ) : (
                        <div className="flex flex-col gap-3">
                            {sites.length === 0 && (
                                <div className="rounded-xl border border-dashed border-neutral-300 px-6 py-10 text-center">
                                    <p className="text-sm font-medium text-neutral-700">No websites yet</p>
                                    <p className="mt-1 text-xs text-neutral-500">
                                        Add a website to get its feed address and connect its deploy hook.
                                    </p>
                                </div>
                            )}
                            {sites.map((d) => {
                                const line = lastRebuildLine(d);
                                return (
                                    <div key={d.id} className="rounded-xl border border-neutral-200 bg-white px-4 py-3">
                                        <div className="flex items-start justify-between gap-3">
                                            <div className="min-w-0">
                                                <div className="flex items-center gap-2">
                                                    <p className="truncate text-sm font-semibold text-neutral-800">{d.name}</p>
                                                    {d.status === 'PAUSED' ? (
                                                        <StatusChip text="Paused" textSize="text-xs" status="INFO" showIcon={false} />
                                                    ) : (
                                                        <StatusChip text="Active" textSize="text-xs" status="SUCCESS" showIcon={false} />
                                                    )}
                                                </div>
                                                <a
                                                    href={d.blog_url}
                                                    target="_blank"
                                                    rel="noreferrer"
                                                    className="mt-0.5 inline-flex items-center gap-1 text-xs text-primary-500 hover:underline"
                                                >
                                                    {d.blog_url} <ArrowSquareOut className="size-3" />
                                                </a>
                                                {d.categories.length > 0 && (
                                                    <p className="mt-0.5 text-xs text-neutral-500">
                                                        Categories: {d.categories.join(', ')}
                                                    </p>
                                                )}
                                            </div>
                                            {canPublish && (
                                                <div className="flex shrink-0 items-center gap-1">
                                                    {d.has_hook && d.status === 'ACTIVE' && (
                                                        <MyButton
                                                            buttonType="secondary"
                                                            scale="small"
                                                            disable={rebuild.isPending}
                                                            onClick={() => rebuild.mutate(d.id)}
                                                        >
                                                            <ArrowClockwise className="size-4" /> Rebuild now
                                                        </MyButton>
                                                    )}
                                                    <button
                                                        type="button"
                                                        aria-label="Edit website"
                                                        className="rounded-md p-1.5 text-neutral-500 hover:bg-neutral-100"
                                                        onClick={() => startEdit(d)}
                                                    >
                                                        <PencilSimple className="size-4" />
                                                    </button>
                                                    <button
                                                        type="button"
                                                        aria-label="Remove website"
                                                        className="rounded-md p-1.5 text-neutral-500 hover:bg-neutral-100 hover:text-danger-600"
                                                        onClick={() => {
                                                            if (window.confirm(`Remove ${d.name}? Its feed address stops working.`)) {
                                                                remove.mutate(d.id);
                                                            }
                                                        }}
                                                    >
                                                        <Trash className="size-4" />
                                                    </button>
                                                </div>
                                            )}
                                        </div>
                                        <div className="mt-3 flex items-center gap-2 rounded-lg bg-neutral-50 px-3 py-2">
                                            <span className="shrink-0 text-xs font-medium text-neutral-500">Feed</span>
                                            <code className="min-w-0 flex-1 truncate text-xs text-neutral-700">{blogFeedUrl(d)}</code>
                                            <button
                                                type="button"
                                                aria-label="Copy feed address"
                                                className="rounded-md p-1 text-neutral-500 hover:bg-neutral-200"
                                                onClick={() => copyFeed(d)}
                                            >
                                                <Copy className="size-4" />
                                            </button>
                                        </div>
                                        <div className="mt-2 flex items-center justify-between gap-3">
                                            <p className={`text-xs ${line.tone}`}>{line.text}</p>
                                            <button
                                                type="button"
                                                aria-expanded={codeFor === d.id}
                                                className="flex shrink-0 items-center gap-1 rounded-md px-2 py-1 text-xs font-medium text-primary-500 hover:bg-primary-50"
                                                onClick={() => setCodeFor(codeFor === d.id ? null : d.id)}
                                            >
                                                <Code className="size-4" /> Setup code
                                                {codeFor === d.id ? (
                                                    <CaretUp className="size-3" />
                                                ) : (
                                                    <CaretDown className="size-3" />
                                                )}
                                            </button>
                                        </div>
                                        {codeFor === d.id && (
                                            <div className="mt-3">
                                                <WebsiteSetupCode feedUrl={blogFeedUrl(d)} blogUrl={d.blog_url} />
                                            </div>
                                        )}
                                    </div>
                                );
                            })}
                            {canPublish && (
                                <div>
                                    <MyButton buttonType="secondary" scale="medium" onClick={() => startEdit()}>
                                        <Plus className="size-4" /> Add website
                                    </MyButton>
                                </div>
                            )}
                        </div>
                    )}
                </div>
            </DialogContent>
        </Dialog>
    );
};
