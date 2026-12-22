import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { buildTimezoneOptions } from '@/routes/study-library/live-session/schedule/-constants/options';
import { EstimateLine, WriteOptionsFields } from './WriteOptionsFields';
import { ContextModePicker, ContextSourcesEditor } from './ContextSourcesEditor';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, CircleNotch, Robot } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { useToast } from '@/hooks/use-toast';
import { getInstituteId } from '@/constants/helper';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import {
    apiError,
    getEngine,
    isNotAvailable,
    runEngine,
    saveEngine,
    type EngineGroup,
    type EngineRepeat,
    type EngineSchedule,
    type EngineRun,
    type EngineSettings,
} from '../../-services/blog-topics-api';

/**
 * Website → Blog engine (a page of its own): autopilot (blog generator spec,
 * "Scheduler: autopilot"). On a schedule it finds the topic most likely to
 * make the institute money, writes the post and saves it as a draft for a
 * person to approve (or publishes it, when auto-publish is on). Each run uses
 * AI credits; a monthly limit stops it. Admins change the settings.
 */

const GROUPS: Array<{ key: EngineGroup; label: string; hint: string }> = [
    {
        key: 'compare',
        label: 'Comparisons and alternatives',
        hint: 'Readers choosing between options',
    },
    { key: 'lists', label: 'Best-of lists', hint: '“Best … for …” shortlists' },
    {
        key: 'guides',
        label: 'Guides, trends and case studies',
        hint: 'How-to, news reactions, results',
    },
];
const REPEATS: Array<{ key: EngineRepeat; label: string }> = [
    { key: 'DAILY', label: 'Daily' },
    { key: 'WEEKLY', label: 'Weekly' },
    { key: 'BIWEEKLY', label: 'Every 2 weeks' },
    { key: 'MONTHLY', label: 'Monthly' },
    { key: 'CUSTOM', label: 'Custom' },
];
const ISO_DAYS = [1, 2, 3, 4, 5, 6, 7];
/** Every 30 minutes, as the engagement engine offers send times. */
const TIME_OPTIONS = Array.from({ length: 48 }, (_, i) => {
    const h = Math.floor(i / 2);
    const m = i % 2 ? 30 : 0;
    const value = `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
    const label = `${h % 12 === 0 ? 12 : h % 12}:${String(m).padStart(2, '0')} ${h < 12 ? 'AM' : 'PM'}`;
    return { value, label };
});
const selectCls =
    'h-9 w-full rounded-md border border-neutral-200 bg-white px-2 text-sm disabled:opacity-60';

const STATUS: Record<EngineRun['status'], { label: string; cls: string }> = {
    drafted: { label: 'Draft to review', cls: 'bg-amber-50 text-amber-700' },
    published: { label: 'Published', cls: 'bg-emerald-50 text-emerald-700' },
    skipped: { label: 'Skipped', cls: 'bg-neutral-100 text-neutral-600' },
    failed: { label: 'Failed', cls: 'bg-rose-50 text-rose-700' },
};

const ordinal = (n: number) =>
    n === 31
        ? 'last day'
        : `${n}${n % 10 === 1 && n !== 11 ? 'st' : n % 10 === 2 && n !== 12 ? 'nd' : n % 10 === 3 && n !== 13 ? 'rd' : 'th'}`;

const when = (iso: string) => {
    const d = new Date(iso);
    return Number.isNaN(d.getTime())
        ? iso
        : d.toLocaleString(undefined, {
              day: 'numeric',
              month: 'short',
              hour: 'numeric',
              minute: '2-digit',
          });
};

const Card = ({ title, children }: { title: string; children: ReactNode }) => (
    <section className="rounded-xl border border-neutral-200 bg-white p-5">
        <h2 className="text-sm font-semibold text-neutral-800">{title}</h2>
        <div className="mt-4 space-y-4">{children}</div>
    </section>
);

interface BlogEnginePanelProps {
    /** Shows a "← Blog" link when set. */
    onBack?: () => void;
    onOpenPost: (postId: string) => void;
    /** A website's engine; none = the institute's own. */
    engineId?: string | null;
    /** The website this engine writes for (shown in the description). */
    websiteName?: string | null;
}

export const BlogEnginePanel = ({ onBack, onOpenPost, engineId = null, websiteName = null }: BlogEnginePanelProps) => {
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const canManage = isAdminForInstitute(getInstituteId());
    const { t: tDays } = useTranslation('engagementEnginesConstants');
    const { t: tOptions } = useTranslation('studyLibraryOptions');
    const tzOptions = useMemo(
        () =>
            buildTimezoneOptions(tOptions).map((o: { label: string; value: string }) => ({
                label: o.label,
                value: o.value,
            })),
        [tOptions]
    );
    const [draft, setDraft] = useState<EngineSettings | null>(null);
    const [emails, setEmails] = useState('');
    const [contextError, setContextError] = useState<string | null>(null);

    const engine = useQuery({
        queryKey: ['blog-engine', engineId ?? 'own'],
        queryFn: () => getEngine(engineId),
        refetchInterval: (q) => (q.state.data?.running ? 4000 : false),
    });

    useEffect(() => {
        if (engine.data && !draft) {
            setDraft(engine.data.settings);
            setEmails(engine.data.settings.reviewer_emails.join(', '));
        }
    }, [engine.data, draft]);

    const save = useMutation({
        mutationFn: (s: EngineSettings) => saveEngine(s, engineId),
        onSuccess: (state) => {
            queryClient.setQueryData(['blog-engine', engineId ?? 'own'], state);
            queryClient.invalidateQueries({ queryKey: ['blog-engines'] });
            setDraft(state.settings);
            toast({
                title: 'Saved',
                description: state.settings.enabled
                    ? 'The blog engine will write the next post at the time you chose.'
                    : 'The blog engine is off.',
            });
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: apiError(err).message || 'Could not save the settings',
                variant: 'destructive',
            }),
    });

    const run = useMutation({
        mutationFn: () => runEngine(engineId),
        onSuccess: () => {
            toast({
                title: 'Running',
                description: 'Finding a topic and writing the post. It takes a few minutes.',
            });
            setTimeout(() => queryClient.invalidateQueries({ queryKey: ['blog-engine', engineId ?? 'own'] }), 1500);
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: apiError(err).message || 'Could not start the blog engine',
                variant: 'destructive',
            }),
    });

    if (engine.isError) {
        return (
            <div className="p-6 text-sm text-neutral-500">
                {isNotAvailable(engine.error)
                    ? 'The blog engine is not available for your institute.'
                    : 'The blog engine could not be loaded. Please try again.'}
            </div>
        );
    }
    if (engine.isLoading || !engine.data || !draft) {
        return <div className="p-6 text-sm text-neutral-500">Loading…</div>;
    }
    const state = engine.data;
    const set = <K extends keyof EngineSettings>(k: K, v: EngineSettings[K]) =>
        setDraft((d) => (d ? { ...d, [k]: v } : d));
    const sched = draft.schedule;
    const setSched = (patch: Partial<EngineSchedule>) => set('schedule', { ...sched, ...patch });
    const usesDays =
        sched.repeat === 'WEEKLY' ||
        sched.repeat === 'BIWEEKLY' ||
        (sched.repeat === 'CUSTOM' && sched.unit === 'WEEK');
    const toggleDay = (d: number) =>
        setSched({
            weekdays: sched.weekdays.includes(d)
                ? sched.weekdays.filter((x) => x !== d)
                : [...sched.weekdays, d].sort((a, b) => a - b),
        });
    const mixTotal = GROUPS.reduce((sum, g) => sum + (draft.mix[g.key] || 0), 0);
    // what was read belongs to the saved sources; once they are edited it no longer applies
    const sourceKey = (list: EngineSettings['context_sources']) =>
        JSON.stringify(list.map((c) => [c.kind, c.value]));
    const contextUnchanged =
        sourceKey(draft.context_sources) === sourceKey(state.settings.context_sources);
    const onSave = () =>
        save.mutate({
            ...draft,
            reviewer_emails: emails
                .split(/[,\s]+/)
                .map((e) => e.trim())
                .filter((e) => e.includes('@')),
        });

    return (
        <div className="animate-fadeIn flex flex-col gap-6 p-6 lg:p-8">
            <div className="flex flex-wrap items-center justify-between gap-4">
                <div>
                    {onBack && (
                        <button
                            type="button"
                            onClick={onBack}
                            className="flex items-center gap-1 text-sm text-neutral-500 hover:text-neutral-700"
                        >
                            <ArrowLeft className="size-4" /> Blog
                        </button>
                    )}
                    <h1 className="mt-1 flex items-center gap-2 text-xl font-semibold text-neutral-800">
                        <Robot className="size-6 text-primary-500" /> Blog engine
                        <span
                            className={`rounded-full px-2 py-0.5 text-xs font-medium ${
                                state.settings.enabled
                                    ? 'bg-emerald-50 text-emerald-700'
                                    : 'bg-neutral-100 text-neutral-600'
                            }`}
                        >
                            {state.settings.enabled ? 'On' : 'Off'}
                        </span>
                    </h1>
                    <p className="mt-0.5 max-w-2xl text-sm text-neutral-500">
                        {engineId
                            ? `For ${websiteName || 'this website'}: on a schedule it finds what this website's buyers search for, writes an SEO post about its product from the website's own pages and the context below, and the post goes to this website only. Each post uses AI credits.`
                            : 'On a schedule it finds the topic most likely to bring you paying students, writes the post and saves it as a draft for you to approve. Each post uses AI credits.'}
                    </p>
                </div>
                {canManage && (
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        disable={state.running || run.isPending}
                        onClick={() => run.mutate()}
                    >
                        {state.running ? (
                            <>
                                <CircleNotch className="size-4 animate-spin" /> Writing a post…
                            </>
                        ) : (
                            'Run now'
                        )}
                    </MyButton>
                )}
            </div>

            <div className="grid gap-6 lg:grid-cols-2">
                <Card title="Schedule">
                    <div className="flex items-center justify-between gap-4">
                        <div>
                            <Label htmlFor="engine-on" className="text-sm font-medium">
                                Write posts automatically
                            </Label>
                            <p className="text-xs text-neutral-500">
                                Nothing happens while this is off.
                            </p>
                        </div>
                        <Switch
                            id="engine-on"
                            checked={draft.enabled}
                            disabled={!canManage}
                            onCheckedChange={(v) => set('enabled', v)}
                        />
                    </div>
                    <div className="space-y-1.5">
                        <span className="text-sm font-medium text-neutral-800">Repeat</span>
                        <div className="flex flex-wrap gap-2" role="radiogroup" aria-label="Repeat">
                            {REPEATS.map((r) => (
                                <button
                                    key={r.key}
                                    type="button"
                                    role="radio"
                                    aria-checked={sched.repeat === r.key}
                                    disabled={!canManage}
                                    onClick={() => setSched({ repeat: r.key })}
                                    className={cn(
                                        'rounded-lg border px-3 py-1.5 text-sm font-medium transition-colors disabled:opacity-60',
                                        sched.repeat === r.key
                                            ? 'border-primary-400 bg-primary-50 text-primary-600'
                                            : 'border-neutral-200 text-neutral-600 hover:bg-neutral-50'
                                    )}
                                >
                                    {r.label}
                                </button>
                            ))}
                        </div>
                    </div>
                    {sched.repeat === 'CUSTOM' && (
                        <div className="flex flex-wrap items-center gap-2 text-sm text-neutral-700">
                            <span>Every</span>
                            <Input
                                type="number"
                                min={1}
                                max={90}
                                className="w-20"
                                aria-label="Every how many"
                                value={sched.every}
                                disabled={!canManage}
                                onChange={(e) =>
                                    setSched({ every: Math.max(1, Number(e.target.value) || 1) })
                                }
                            />
                            <select
                                className={cn(selectCls, 'w-28')}
                                aria-label="Unit"
                                value={sched.unit}
                                disabled={!canManage}
                                onChange={(e) =>
                                    setSched({ unit: e.target.value as EngineSchedule['unit'] })
                                }
                            >
                                <option value="DAY">days</option>
                                <option value="WEEK">weeks</option>
                            </select>
                        </div>
                    )}
                    {usesDays && (
                        <div className="space-y-1.5">
                            <span className="text-sm font-medium text-neutral-800">On</span>
                            <div className="flex flex-wrap gap-2">
                                {ISO_DAYS.map((d) => {
                                    const on = sched.weekdays.includes(d);
                                    const label = tDays(`schedule.day.${d}`);
                                    return (
                                        <button
                                            key={d}
                                            type="button"
                                            aria-pressed={on}
                                            aria-label={label}
                                            disabled={!canManage}
                                            onClick={() => toggleDay(d)}
                                            className={cn(
                                                'min-w-12 rounded-lg border px-3 py-1.5 text-xs font-medium transition-colors disabled:opacity-60',
                                                on
                                                    ? 'border-primary-400 bg-primary-50 text-primary-600'
                                                    : 'border-neutral-200 text-neutral-500 hover:bg-neutral-50'
                                            )}
                                        >
                                            {label}
                                        </button>
                                    );
                                })}
                            </div>
                            {sched.weekdays.length === 0 && (
                                <p className="text-xs text-rose-600">Pick at least one day.</p>
                            )}
                        </div>
                    )}
                    {sched.repeat === 'MONTHLY' && (
                        <div className="space-y-1.5">
                            <Label htmlFor="engine-dom">On the</Label>
                            <select
                                id="engine-dom"
                                className={cn(selectCls, 'w-40')}
                                value={sched.day_of_month}
                                disabled={!canManage}
                                onChange={(e) => setSched({ day_of_month: Number(e.target.value) })}
                            >
                                {Array.from({ length: 31 }, (_, i) => i + 1).map((n) => (
                                    <option key={n} value={n}>
                                        {ordinal(n)} of the month
                                    </option>
                                ))}
                            </select>
                        </div>
                    )}
                    <div className="grid gap-3 sm:grid-cols-2">
                        <div className="space-y-1.5">
                            <Label htmlFor="engine-time">At</Label>
                            <select
                                id="engine-time"
                                className={selectCls}
                                value={sched.time}
                                disabled={!canManage}
                                onChange={(e) => setSched({ time: e.target.value })}
                            >
                                {TIME_OPTIONS.map((o) => (
                                    <option key={o.value} value={o.value}>
                                        {o.label}
                                    </option>
                                ))}
                            </select>
                        </div>
                        <div className="space-y-1.5">
                            <span className="text-sm font-medium text-neutral-800">Time zone</span>
                            <SearchableSelect
                                options={tzOptions}
                                value={sched.tz ?? state.tz}
                                onChange={(v) => setSched({ tz: v })}
                                placeholder={state.tz}
                            />
                        </div>
                    </div>
                    {(sched.repeat === 'BIWEEKLY' || sched.repeat === 'CUSTOM') && (
                        <div className="space-y-1.5 sm:w-1/2">
                            <Label htmlFor="engine-start">Starting from</Label>
                            <Input
                                id="engine-start"
                                type="date"
                                value={sched.start_date ?? ''}
                                disabled={!canManage}
                                onChange={(e) => setSched({ start_date: e.target.value || null })}
                            />
                        </div>
                    )}
                    <p className="text-xs text-neutral-600">
                        {state.next_run_at
                            ? `Next post: ${new Date(state.next_run_at).toLocaleString(undefined, {
                                  weekday: 'short',
                                  day: 'numeric',
                                  month: 'short',
                                  hour: 'numeric',
                                  minute: '2-digit',
                              })} (saved schedule).`
                            : 'Turn it on and save to schedule the next post.'}
                    </p>
                </Card>

                <Card title="Posts">
                    <WriteOptionsFields
                        value={{ length: draft.length, images: draft.images }}
                        onChange={(o) =>
                            setDraft((d) => (d ? { ...d, length: o.length, images: o.images } : d))
                        }
                        disabled={!canManage}
                        idPrefix="engine"
                    />
                    <EstimateLine estimate={state.per_post} />
                </Card>

                <Card title="Context">
                    <p className="text-sm text-neutral-600">
                        Optional: what the posts should be about beyond your courses — a page, a
                        document, a video, your notes. Every post is found and written around it.
                    </p>
                    <ContextSourcesEditor
                        sources={draft.context_sources}
                        onChange={(sources) =>
                            setDraft((d) => (d ? { ...d, context_sources: sources } : d))
                        }
                        results={
                            contextUnchanged && state.context.set ? state.context.sources : null
                        }
                        editable={canManage}
                        onError={setContextError}
                    />
                    {contextError && <p className="text-sm text-rose-600">{contextError}</p>}
                    {draft.context_sources.length > 0 && (
                        <ContextModePicker
                            mode={draft.context_mode}
                            setMode={(m) => setDraft((d) => (d ? { ...d, context_mode: m } : d))}
                            disabled={!canManage}
                        />
                    )}
                    {contextUnchanged && state.context.set && state.context.read ? (
                        <div className="rounded-lg bg-neutral-50 p-3 text-sm text-neutral-700">
                            <p className="font-medium text-neutral-800">
                                What we read
                                {state.context.read_at && (
                                    <span className="font-normal text-neutral-500">
                                        {' '}
                                        · {when(state.context.read_at)}
                                    </span>
                                )}
                            </p>
                            {state.context.summary && (
                                <p className="mt-1">{state.context.summary}</p>
                            )}
                        </div>
                    ) : (
                        draft.context_sources.length > 0 && (
                            <p className="text-xs text-neutral-500">
                                {contextUnchanged && state.context.set
                                    ? `Read on the next post, about ${state.context.read_credits} AI credits, then reused until you change the sources.`
                                    : 'Save to see what reading these sources costs. They are read once, on the next post, and reused until you change them.'}
                            </p>
                        )
                    )}
                </Card>

                <Card title="Topic mix">
                    {GROUPS.map((g) => (
                        <div key={g.key} className="flex items-center justify-between gap-4">
                            <div>
                                <p className="text-sm text-neutral-800">{g.label}</p>
                                <p className="text-xs text-neutral-500">{g.hint}</p>
                            </div>
                            <div className="flex items-center gap-1">
                                <Input
                                    type="number"
                                    min={0}
                                    max={100}
                                    className="w-20"
                                    aria-label={`${g.label} share`}
                                    value={draft.mix[g.key] ?? 0}
                                    disabled={!canManage}
                                    onChange={(e) =>
                                        set('mix', {
                                            ...draft.mix,
                                            [g.key]: Math.max(0, Number(e.target.value) || 0),
                                        })
                                    }
                                />
                                <span className="text-sm text-neutral-500">%</span>
                            </div>
                        </div>
                    ))}
                    <p
                        className={`text-xs ${mixTotal === 100 ? 'text-neutral-500' : 'text-amber-700'}`}
                    >
                        Total {mixTotal}%
                        {mixTotal === 100 ? '' : ' (shares are used in proportion)'}. Next post:{' '}
                        {GROUPS.find((g) => g.key === state.next_group)?.label.toLowerCase()}.
                    </p>
                </Card>

                <Card title="Publishing">
                    <div className="space-y-2">
                        {(
                            [
                                {
                                    key: 'REVIEW',
                                    label: 'A person approves every post (recommended)',
                                    hint: 'Posts are saved as drafts; you check and press Publish.',
                                },
                                {
                                    key: 'AUTO_PUBLISH',
                                    label: 'Publish automatically',
                                    hint: 'Only posts that pass the fact check; the rest stay drafts.',
                                },
                            ] as const
                        ).map((o) => (
                            <label key={o.key} className="flex cursor-pointer items-start gap-2">
                                <input
                                    type="radio"
                                    name="engine-approval"
                                    className="mt-1"
                                    checked={draft.approval === o.key}
                                    disabled={!canManage}
                                    onChange={() => set('approval', o.key)}
                                />
                                <span>
                                    <span className="block text-sm text-neutral-800">
                                        {o.label}
                                    </span>
                                    <span className="block text-xs text-neutral-500">{o.hint}</span>
                                </span>
                            </label>
                        ))}
                    </div>
                    <div className="space-y-1.5">
                        <Label htmlFor="engine-emails">Email the reviewers</Label>
                        <Input
                            id="engine-emails"
                            placeholder="name@institute.com, another@institute.com"
                            value={emails}
                            disabled={!canManage}
                            onChange={(e) => setEmails(e.target.value)}
                        />
                        <p className="text-xs text-neutral-500">
                            The person who saves these settings also gets a bell alert for every
                            post.
                        </p>
                    </div>
                    <div className="space-y-1.5">
                        <Label htmlFor="engine-author">Author name on posts</Label>
                        <Input
                            id="engine-author"
                            placeholder="e.g. The Sharma Academy team"
                            value={draft.author_name ?? ''}
                            disabled={!canManage}
                            onChange={(e) => set('author_name', e.target.value || null)}
                        />
                    </div>
                </Card>

                <Card title="AI credits">
                    <div className="space-y-1.5">
                        <Label htmlFor="engine-limit">Monthly limit for the blog engine</Label>
                        <Input
                            id="engine-limit"
                            type="number"
                            min={0}
                            placeholder="No limit"
                            value={draft.monthly_credit_limit ?? ''}
                            disabled={!canManage}
                            onChange={(e) =>
                                set(
                                    'monthly_credit_limit',
                                    e.target.value === '' ? null : Number(e.target.value)
                                )
                            }
                        />
                        <p className="text-xs text-neutral-500">
                            Used this month: {state.credits_this_month} credits. When the limit is
                            reached the engine waits for next month.
                        </p>
                    </div>
                </Card>
            </div>

            {canManage && (
                <div className="flex justify-end">
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={save.isPending}
                        onClick={onSave}
                    >
                        Save settings
                    </MyButton>
                </div>
            )}

            <section>
                <h2 className="text-sm font-semibold text-neutral-800">Recent runs</h2>
                {state.runs.length === 0 ? (
                    <p className="mt-2 text-sm text-neutral-500">
                        No runs yet. Turn the engine on, or press Run now to write the first post.
                    </p>
                ) : (
                    <div className="mt-3 space-y-2">
                        {state.runs.map((r) => (
                            <div
                                key={r.id}
                                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-neutral-200 bg-white px-4 py-3"
                            >
                                <div className="min-w-0">
                                    <p className="truncate text-sm font-medium text-neutral-800">
                                        {r.post_title || r.topic_title || 'No post'}
                                    </p>
                                    <p className="text-xs text-neutral-500">
                                        {when(r.at)} ·{' '}
                                        {r.by === 'schedule' ? 'on schedule' : 'run now'}
                                        {r.credits ? ` · ${r.credits} credits` : ''}
                                        {r.reason ? ` · ${r.reason}` : ''}
                                        {r.needs_review
                                            ? ' · the fact check flagged a few things'
                                            : ''}
                                    </p>
                                </div>
                                <div className="flex items-center gap-2">
                                    <span
                                        className={`rounded-full px-2 py-0.5 text-xs font-medium ${STATUS[r.status].cls}`}
                                    >
                                        {STATUS[r.status].label}
                                    </span>
                                    {r.post_id && (
                                        <MyButton
                                            buttonType="secondary"
                                            scale="small"
                                            onClick={() => onOpenPost(r.post_id as string)}
                                        >
                                            Open
                                        </MyButton>
                                    )}
                                </div>
                            </div>
                        ))}
                    </div>
                )}
            </section>
        </div>
    );
};
