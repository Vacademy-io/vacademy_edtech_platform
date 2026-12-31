import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { X } from '@phosphor-icons/react';
import { Button } from '@/components/ui/button';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { useToast } from '@/hooks/use-toast';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useSitePlans } from '../../-hooks/use-site-plans';
import {
    PLOT_STATUSES,
    getSitePlan,
    updatePlots,
    type PlotChange,
    type PlotStatus,
    type SitePlanPlot,
} from '../../-services/site-plan-service';
import { PlotDetailsForm } from './PlotDetailsForm';
import { SitePlanMap } from './SitePlanMap';
import { PageHeader } from '@/components/design-system/page-header';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { SearchField } from '@/components/design-system/search-field';

const SWATCH: Record<PlotStatus, string> = {
    AVAILABLE: 'border-success-600 bg-success-100',
    HOLD: 'border-info-500 bg-info-100',
    ON_REQUEST: 'border-warning-500 bg-warning-100',
    BOOKED: 'border-neutral-500 bg-neutral-300',
};

/** "b12", "B 12" and "B-12" all find plot B-12. */
export const plotKey = (value: string) => value.toUpperCase().replace(/[^\p{L}\p{N}]/gu, '');

/**
 * Pick plots on the map, then press the status they now have. Saved at once,
 * for only those plots, and shown on the website without publishing it.
 */
export const SitePlanPage = ({ planId }: { planId?: string }) => {
    const { t } = useTranslation('sitePlans');
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const instituteId = getCurrentInstituteId();
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => setNavHeading(t('title')), [setNavHeading, t]);

    const { data: plans, isLoading: plansLoading, isError: plansFailed } = useSitePlans();
    const [chosen, setChosen] = useState<string | undefined>(planId);
    const activeId = chosen ?? plans?.[0]?.id;
    const queryKey = ['site-plan', instituteId, activeId];
    const { data: plan, isError } = useQuery({
        queryKey,
        queryFn: () => getSitePlan(instituteId!, activeId!),
        enabled: !!instituteId && !!activeId,
    });

    const [selected, setSelected] = useState<Set<string>>(new Set());
    const [filter, setFilter] = useState<PlotStatus | null>(null);
    const [search, setSearch] = useState('');
    const [note, setNote] = useState('');

    const plots = useMemo(() => new Map((plan?.units ?? []).map((u) => [u.code, u])), [plan]);
    const single = selected.size === 1 ? plots.get([...selected][0]!) : undefined;
    const savedNote = single?.note ?? '';
    // The box follows the picked plot, and what was saved for it.
    useEffect(() => setNote(savedNote), [single?.code, savedNote]);

    const save = useMutation({
        mutationFn: (changes: PlotChange[]) => updatePlots(instituteId!, activeId!, changes),
        onSuccess: (updated, changes) => {
            queryClient.setQueryData(queryKey, updated);
            const status = changes[0]?.status;
            const list = changes.map((c) => c.code).join(', ');
            toast({
                title: status
                    ? t('savedStatus', { plots: list, status: t(`status.${status}`) })
                    : t(changes[0]?.note !== undefined ? 'savedNote' : 'savedDetails', { plots: list }),
            });
        },
        onError: () => toast({ title: t('saveFailed'), variant: 'destructive' }),
    });

    const describe = (p: SitePlanPlot) =>
        [p.code, p.dimensions, p.area_sqft && t('sqft', { area: p.area_sqft }), t(`status.${p.status}`), p.note]
            .filter(Boolean)
            .join(' · ');

    const toggle = (code: string) =>
        setSelected((prev) => {
            const next = new Set(prev);
            if (!next.delete(code)) next.add(code);
            return next;
        });

    const pickSearched = () => {
        const hit = [...plots.keys()].find((c) => plotKey(c) === plotKey(search));
        if (!hit) {
            toast({ title: t('notFound', { plot: search }), variant: 'destructive' });
            return;
        }
        setSelected((prev) => new Set(prev).add(hit));
        setSearch('');
    };

    if (plansFailed || isError)
        return <ErrorState message={t('loadFailed')} />;
    if (!plansLoading && !activeId)
        return (
            <>
                <PageHeader title={t('title')} />
                <EmptyState title={t('none')} />
            </>
        );
    if (!plan) return <div className="h-96 animate-pulse rounded-lg bg-neutral-100" />;

    return (
        <div className="flex flex-col gap-4">
            <PageHeader title={plan.name} description={t('intro')} />
            {plans && plans.length > 1 && (
                <div className="flex flex-wrap gap-2">
                    {plans.map((p) => (
                        <Button
                            key={p.id}
                            variant={p.id === activeId ? 'default' : 'outline'}
                            onClick={() => {
                                setChosen(p.id);
                                setSelected(new Set());
                            }}
                        >
                            {p.name}
                        </Button>
                    ))}
                </div>
            )}
            <div className="flex flex-wrap items-center gap-2">
                {PLOT_STATUSES.map((s) => (
                    <button
                        key={s}
                        type="button"
                        aria-pressed={filter === s}
                        onClick={() => setFilter(filter === s ? null : s)}
                        className={cn(
                            'flex h-10 items-center gap-2 rounded-lg border px-3 text-body',
                            filter === s ? 'border-primary-300 bg-primary-50' : 'border-neutral-300 bg-white'
                        )}
                    >
                        <span className={cn('size-4 rounded border-2', SWATCH[s])} aria-hidden />
                        {t(`status.${s}`)}
                        <strong>{plan.units.filter((u) => u.status === s).length}</strong>
                    </button>
                ))}
                <form
                    className="flex items-center gap-2"
                    onSubmit={(e) => {
                        e.preventDefault();
                        if (plotKey(search)) pickSearched();
                    }}
                >
                    <SearchField
                        value={search}
                        onChange={(e) => setSearch(e.target.value)}
                        onClear={() => setSearch('')}
                        placeholder={t('searchPlaceholder')}
                        aria-label={t('searchPlaceholder')}
                        className="sm:w-56"
                    />
                    <Button type="submit" variant="outline">
                        {t('search')}
                    </Button>
                </form>
            </div>

            <div className="grid gap-4 lg:grid-cols-3">
                <div className="overflow-x-auto rounded-lg border border-neutral-200 bg-white p-2 lg:col-span-2">
                    <SitePlanMap
                        plan={plan}
                        selected={selected}
                        highlighted={(p) => !filter || p.status === filter}
                        onToggle={toggle}
                        describe={describe}
                    />
                </div>
                <div className="sticky bottom-2 h-fit max-h-96 overflow-y-auto rounded-lg border border-neutral-200 bg-white p-4 shadow-md lg:top-20 lg:max-h-none lg:shadow-none">
                    {selected.size === 0 ? (
                        <p className="text-body text-neutral-600">{t('pickHint')}</p>
                    ) : (
                        <div className="flex flex-col gap-3">
                            <div className="flex items-start justify-between gap-2">
                                <div>
                                    <p className="text-subtitle font-semibold text-neutral-900">
                                        {single ? single.code : t('selected', { total: selected.size })}
                                    </p>
                                    <p className="max-h-24 overflow-y-auto text-body text-neutral-600">
                                        {single ? describe(single) : [...selected].join(', ')}
                                    </p>
                                </div>
                                <Button
                                    variant="ghost"
                                    size="icon"
                                    aria-label={t('clear')}
                                    onClick={() => setSelected(new Set())}
                                >
                                    <X className="size-4" />
                                </Button>
                            </div>
                            <p className="text-body font-medium text-neutral-900">{t('markAs')}</p>
                            {PLOT_STATUSES.map((s) => (
                                <Button
                                    key={s}
                                    variant="outline"
                                    disabled={save.isPending || single?.status === s}
                                    className="justify-start gap-2"
                                    onClick={() =>
                                        save.mutate([...selected].map((code) => ({ code, status: s })))
                                    }
                                >
                                    <span className={cn('size-4 rounded border-2', SWATCH[s])} aria-hidden />
                                    {t(`status.${s}`)}
                                </Button>
                            ))}
                            <PlotDetailsForm
                                plots={[...selected].flatMap((code) => plots.get(code) ?? [])}
                                saving={save.isPending}
                                onSave={(changes) => save.mutate(changes)}
                            />
                            {single && (
                                <div className="flex flex-col gap-2 border-t border-neutral-200 pt-3">
                                    <Label htmlFor="plot-note">{t('note')}</Label>
                                    <Textarea
                                        id="plot-note"
                                        value={note}
                                        maxLength={500}
                                        rows={2}
                                        onChange={(e) => setNote(e.target.value)}
                                    />
                                    <p className="text-caption text-neutral-500">{t('noteHint')}</p>
                                    <Button
                                        disabled={save.isPending || note.trim() === savedNote}
                                        onClick={() => save.mutate([{ code: single.code, note: note.trim() }])}
                                    >
                                        {t('saveNote')}
                                    </Button>
                                </div>
                            )}
                        </div>
                    )}
                </div>
            </div>
        </div>
    );
};
