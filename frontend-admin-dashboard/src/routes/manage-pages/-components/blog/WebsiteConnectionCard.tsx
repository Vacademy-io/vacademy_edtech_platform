import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { formatDistanceToNow } from 'date-fns';
import { ArrowClockwise, ArrowSquareOut, Globe, PencilSimple, PlugsConnected, Trash } from '@phosphor-icons/react';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { useToast } from '@/hooks/use-toast';
import { cn } from '@/lib/utils';
import { getInstituteId } from '@/constants/helper';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import {
    blogFeedUrl,
    deleteBlogDestination,
    listBlogDestinations,
    rebuildBlogDestination,
    updateBlogDestination,
    type BlogDestination,
    type BlogDestinationInput,
} from '../../-services/blog-destinations-service';
import { removeEngine } from '../../-services/blog-topics-api';
import { ConnectWebsiteGuide } from './ConnectWebsiteGuide';

/**
 * Blog engine → a website's tab → "Website connection": is the website
 * connected, when was it last updated, and the actions around it (connect,
 * update now, edit, remove). The website (Blog → Websites before) and its
 * engine are managed in one place.
 */

export const errorText = (err: unknown, fallback: string) =>
    (err as { response?: { data?: { ex?: string; message?: string } } })?.response?.data?.ex ??
    (err as { response?: { data?: { message?: string } } })?.response?.data?.message ??
    fallback;

const ago = (iso?: string | null) => {
    if (!iso) return null;
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? null : formatDistanceToNow(d, { addSuffix: true });
};

type Status = { tone: 'neutral' | 'info' | 'success' | 'danger'; label: string; hint: string };

export const connectionStatus = (d: BlogDestination): Status => {
    if (!d.has_hook) {
        return {
            tone: 'neutral',
            label: 'Not connected yet',
            hint: 'Finish the one-time setup so your posts appear on the website.',
        };
    }
    if (d.status === 'PAUSED') {
        return { tone: 'neutral', label: 'Paused', hint: 'Posts are saved, but the website is not updated.' };
    }
    if (d.pending) return { tone: 'info', label: 'Updating soon', hint: 'About a minute after the last change.' };
    if (!d.last_result) return { tone: 'success', label: 'Connected', hint: 'Not updated yet.' };
    const when = ago(d.last_triggered_at) ?? '';
    if (d.last_result === 'OK') {
        return { tone: 'success', label: 'Connected', hint: `Last update started ${when}. It takes 3 to 5 minutes.` };
    }
    return {
        tone: 'danger',
        label: 'Last update failed',
        hint: `${when}: ${d.last_error ?? 'unknown error'}. Check the deploy hook with Edit.`,
    };
};

const TONE: Record<Status['tone'], string> = {
    neutral: 'bg-neutral-100 text-neutral-700',
    info: 'bg-primary-50 text-primary-700',
    success: 'bg-success-50 text-success-700',
    danger: 'bg-danger-50 text-danger-700',
};

interface FormState {
    name: string;
    blogUrl: string;
    hook: string;
    removeHook: boolean;
    secret: string;
    removeSecret: boolean;
    categories: string;
    paused: boolean;
}

const toForm = (d: BlogDestination): FormState => ({
    name: d.name,
    blogUrl: d.blog_url,
    hook: '',
    removeHook: false,
    secret: '',
    removeSecret: false,
    categories: d.categories.join(', '),
    paused: d.status === 'PAUSED',
});

/** A blank hook/secret keeps what is saved; "remove" clears it. */
const toInput = (f: FormState): BlogDestinationInput => ({
    name: f.name.trim(),
    blog_url: f.blogUrl.trim(),
    hook_url: f.removeHook ? '' : f.hook.trim() || undefined,
    hook_secret: f.removeSecret ? '' : f.secret.trim() || undefined,
    categories: f.categories
        .split(',')
        .map((c) => c.trim())
        .filter(Boolean),
    status: f.paused ? 'PAUSED' : 'ACTIVE',
});

interface WebsiteConnectionCardProps {
    destinationId: string;
    engineId: string;
    /** After the website (and its engine) is removed. */
    onRemoved: () => void;
    /** Open the "Connect your website" guide straight away (a website just added). */
    openGuide?: boolean;
    onGuideClosed?: () => void;
}

export const WebsiteConnectionCard = ({
    destinationId,
    engineId,
    onRemoved,
    openGuide = false,
    onGuideClosed,
}: WebsiteConnectionCardProps) => {
    const instituteId = getInstituteId();
    const canManage = isAdminForInstitute(instituteId);
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const [guide, setGuide] = useState(openGuide);
    const [form, setForm] = useState<FormState | null>(null);
    const [advanced, setAdvanced] = useState(false);

    const queryKey = ['catalogue-blog-destinations', instituteId];
    const websites = useQuery({
        queryKey,
        queryFn: () => listBlogDestinations(instituteId!),
        enabled: !!instituteId,
        refetchInterval: (q) => (Array.isArray(q.state.data) && q.state.data.some((d) => d.pending) ? 15000 : false),
    });
    const site = (Array.isArray(websites.data) ? websites.data : []).find((d) => d.id === destinationId);
    const refresh = () => queryClient.invalidateQueries({ queryKey });

    const update = useMutation({
        mutationFn: () => rebuildBlogDestination(instituteId!, destinationId),
        onSuccess: (d) => {
            toast(
                d.last_result === 'OK'
                    ? { title: 'Updating your website', description: 'Your posts will be on it in 3 to 5 minutes.' }
                    : { title: 'The update failed', description: d.last_error ?? undefined, variant: 'destructive' }
            );
            refresh();
        },
        onError: (err) => toast({ title: 'Could not update', description: errorText(err, 'Please try again'), variant: 'destructive' }),
    });

    const save = useMutation({
        mutationFn: (f: FormState) => updateBlogDestination(instituteId!, destinationId, toInput(f)),
        onSuccess: () => {
            toast({ title: 'Saved' });
            setForm(null);
            refresh();
            queryClient.invalidateQueries({ queryKey: ['blog-engines'] });
        },
        onError: (err) => toast({ title: 'Could not save', description: errorText(err, 'Please check the details'), variant: 'destructive' }),
    });

    const remove = useMutation({
        mutationFn: async () => {
            await removeEngine(engineId);
            await deleteBlogDestination(instituteId!, destinationId);
        },
        onSuccess: () => {
            toast({ title: 'Website removed', description: 'Its posts stay in your Blog list.' });
            refresh();
            queryClient.invalidateQueries({ queryKey: ['blog-engines'] });
            onRemoved();
        },
        onError: (err) => toast({ title: 'Could not remove', description: errorText(err, 'Please try again'), variant: 'destructive' }),
    });

    if (!site) return null;
    const status = connectionStatus(site);
    const set = <K extends keyof FormState>(k: K, v: FormState[K]) => setForm((f) => (f ? { ...f, [k]: v } : f));
    const closeGuide = () => {
        setGuide(false);
        onGuideClosed?.();
    };

    return (
        <section className="rounded-xl border border-neutral-200 bg-white p-4">
            <div className="flex flex-wrap items-start justify-between gap-4">
                <div className="min-w-0">
                    <p className="flex items-center gap-2 text-caption font-medium text-neutral-600">
                        <Globe className="size-4" /> Website connection
                    </p>
                    <a
                        href={site.blog_url}
                        target="_blank"
                        rel="noreferrer"
                        className="mt-1 inline-flex items-center gap-1 text-base font-semibold text-neutral-800 hover:underline"
                    >
                        {site.blog_url} <ArrowSquareOut className="size-4 text-neutral-400" />
                    </a>
                    <div className="mt-2 flex flex-wrap items-center gap-2">
                        <span className={cn('rounded-full px-2 py-0.5 text-caption font-medium', TONE[status.tone])}>{status.label}</span>
                        <span className="text-xs text-neutral-500">{status.hint}</span>
                    </div>
                </div>
                {canManage && (
                    <div className="flex flex-wrap items-center gap-2">
                        {!site.has_hook ? (
                            <MyButton buttonType="primary" scale="medium" onClick={() => setGuide(true)}>
                                <PlugsConnected className="size-4" /> Connect your website
                            </MyButton>
                        ) : (
                            <>
                                <MyButton
                                    buttonType="secondary"
                                    scale="medium"
                                    disable={update.isPending || site.status === 'PAUSED'}
                                    onClick={() => update.mutate()}
                                >
                                    <ArrowClockwise className="size-4" /> Update website now
                                </MyButton>
                                <MyButton buttonType="secondary" scale="medium" onClick={() => setGuide(true)}>
                                    <PlugsConnected className="size-4" /> Setup guide
                                </MyButton>
                            </>
                        )}
                        <button
                            type="button"
                            aria-label="Edit website"
                            className="rounded-md p-2 text-neutral-500 hover:bg-neutral-100"
                            onClick={() => {
                                setAdvanced(false);
                                setForm(toForm(site));
                            }}
                        >
                            <PencilSimple className="size-4" />
                        </button>
                        <button
                            type="button"
                            aria-label="Remove website"
                            className="rounded-md p-2 text-neutral-500 hover:bg-neutral-100 hover:text-red-600"
                            onClick={() => {
                                if (
                                    window.confirm(
                                        `Remove ${site.name}? Its blog engine stops and the website is no longer updated. Posts already written stay in your Blog list.`
                                    )
                                ) {
                                    remove.mutate();
                                }
                            }}
                        >
                            <Trash className="size-4" />
                        </button>
                    </div>
                )}
            </div>

            <Dialog open={guide} onOpenChange={(o) => !o && closeGuide()}>
                <DialogContent className="flex max-h-[90vh] w-[94vw] max-w-2xl flex-col gap-4 overflow-hidden">
                    <DialogHeader>
                        <DialogTitle>Connect {site.name}</DialogTitle>
                        <DialogDescription>So the posts you publish here appear on {site.blog_url}.</DialogDescription>
                    </DialogHeader>
                    <div className="min-h-0 flex-1 overflow-y-auto pr-1">
                        <ConnectWebsiteGuide
                            websiteName={site.name}
                            blogUrl={site.blog_url}
                            feedUrl={blogFeedUrl(site)}
                            hasHook={site.has_hook}
                            onAddHook={() => {
                                closeGuide();
                                setAdvanced(false);
                                setForm(toForm(site));
                            }}
                        />
                    </div>
                </DialogContent>
            </Dialog>

            <Dialog open={!!form} onOpenChange={(o) => !o && setForm(null)}>
                <DialogContent className="flex max-h-[90vh] w-[94vw] max-w-lg flex-col gap-4 overflow-hidden">
                    <DialogHeader>
                        <DialogTitle>Edit {site.name}</DialogTitle>
                    </DialogHeader>
                    {form && (
                        <form
                            className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto pr-1"
                            onSubmit={(e) => {
                                e.preventDefault();
                                save.mutate(form);
                            }}
                        >
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="wc-name">Website name</Label>
                                <Input id="wc-name" value={form.name} onChange={(e) => set('name', e.target.value)} required />
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="wc-url">Blog address</Label>
                                <Input
                                    id="wc-url"
                                    value={form.blogUrl}
                                    onChange={(e) => set('blogUrl', e.target.value)}
                                    placeholder="https://yourdomain.com/blog"
                                    required
                                />
                            </div>
                            <div className="flex flex-col gap-1.5">
                                <Label htmlFor="wc-hook">Deploy hook</Label>
                                <Input
                                    id="wc-hook"
                                    type="password"
                                    autoComplete="off"
                                    value={form.hook}
                                    disabled={form.removeHook}
                                    onChange={(e) => set('hook', e.target.value)}
                                    placeholder={
                                        site.has_hook
                                            ? `Saved (${site.hook_host ?? 'hidden'}). Leave empty to keep it`
                                            : 'The private link from your website hosting'
                                    }
                                />
                                <p className="text-xs text-neutral-500">
                                    The private link that tells your website to update itself. Your developer or whoever has the
                                    hosting login creates it (see the setup guide).
                                </p>
                                {site.has_hook && (
                                    <label className="flex items-center gap-2 text-xs text-neutral-600">
                                        <input type="checkbox" checked={form.removeHook} onChange={(e) => set('removeHook', e.target.checked)} />
                                        Remove the saved deploy hook
                                    </label>
                                )}
                            </div>
                            <div className="flex items-center justify-between rounded-lg border border-neutral-200 px-3 py-2">
                                <div>
                                    <p className="text-sm font-medium text-neutral-700">Pause website updates</p>
                                    <p className="text-xs text-neutral-500">Posts are still saved; the website is not updated.</p>
                                </div>
                                <Switch aria-label="Pause website updates" checked={form.paused} onCheckedChange={(v) => set('paused', v)} />
                            </div>
                            <button
                                type="button"
                                className="self-start text-xs font-medium text-primary-500"
                                onClick={() => setAdvanced((v) => !v)}
                            >
                                {advanced ? 'Hide advanced' : 'Advanced'}
                            </button>
                            {advanced && (
                                <>
                                    <div className="flex flex-col gap-1.5">
                                        <Label htmlFor="wc-secret">Signing secret (optional)</Label>
                                        <Input
                                            id="wc-secret"
                                            type="password"
                                            autoComplete="off"
                                            value={form.secret}
                                            disabled={form.removeSecret}
                                            onChange={(e) => set('secret', e.target.value)}
                                            placeholder={site.has_secret ? 'Saved. Leave empty to keep it' : 'Only if your developer asks for one'}
                                        />
                                        {site.has_secret && (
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
                                        <Label htmlFor="wc-cats">Only these categories (optional)</Label>
                                        <Input
                                            id="wc-cats"
                                            value={form.categories}
                                            onChange={(e) => set('categories', e.target.value)}
                                            placeholder="e.g. Guides, News"
                                        />
                                        <p className="text-xs text-neutral-500">Comma separated. Empty shows every post for this website.</p>
                                    </div>
                                </>
                            )}
                            <div className="flex justify-end gap-2 pt-1">
                                <MyButton type="button" buttonType="secondary" scale="medium" onClick={() => setForm(null)}>
                                    Cancel
                                </MyButton>
                                <MyButton type="submit" buttonType="primary" scale="medium" disable={save.isPending}>
                                    {save.isPending ? 'Saving…' : 'Save'}
                                </MyButton>
                            </div>
                        </form>
                    )}
                </DialogContent>
            </Dialog>
        </section>
    );
};
