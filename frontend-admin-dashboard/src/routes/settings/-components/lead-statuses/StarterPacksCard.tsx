import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { CaretDown, CheckCircle, SquaresFour } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { Skeleton } from '@/components/ui/skeleton';
import {
    applyLeadStatusStarterPack,
    fetchLeadStatusStarterPacks,
    LEAD_STATUSES_QUERY_KEY,
} from '@/hooks/use-lead-statuses';
import { cn } from '@/lib/utils';
import { serverMessage } from './editor-model';

const PREVIEW_LIMIT = 6;

interface StarterPacksCardProps {
    /** Open by default (e.g. the institute only has the system statuses). */
    defaultOpen: boolean;
    /** Set while the editor has unsaved changes: applying a pack would reload the list. */
    blockedReason?: string | null;
}

/** "Start from a template": ready-made stage / sub-status sets. Idempotent on the server. */
export default function StarterPacksCard({ defaultOpen, blockedReason }: StarterPacksCardProps) {
    const { t } = useTranslation('settingsLeadStatusesManager');
    const queryClient = useQueryClient();
    const [open, setOpen] = useState(defaultOpen);

    // Under the lead-statuses prefix so every status refresh also refreshes the "Added" state.
    const packs = useQuery({
        queryKey: [...LEAD_STATUSES_QUERY_KEY, 'starter-packs'],
        queryFn: fetchLeadStatusStarterPacks,
        staleTime: 5 * 60 * 1000,
    });

    if (!packs.isLoading && !packs.isError && (packs.data ?? []).length === 0) return null;

    const apply = async (code: string, title: string) => {
        try {
            const res = await applyLeadStatusStarterPack(code);
            await queryClient.invalidateQueries({ queryKey: LEAD_STATUSES_QUERY_KEY });
            toast.success(
                t('packs.applied', {
                    defaultValue: '{{title}}: {{created}} added, {{skipped}} already there',
                    title,
                    created: res?.created ?? 0,
                    skipped: res?.skipped ?? 0,
                })
            );
        } catch (error) {
            toast.error(
                serverMessage(error) ??
                    t('packs.applyError', { defaultValue: 'Couldn’t add this template' })
            );
        }
    };

    return (
        <Collapsible
            open={open}
            onOpenChange={setOpen}
            className="rounded-lg border border-neutral-200 bg-white"
        >
            <CollapsibleTrigger asChild>
                <button
                    type="button"
                    className="flex w-full items-center gap-3 rounded-lg px-4 py-3 text-start transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                >
                    <span className="flex size-8 shrink-0 items-center justify-center rounded-md bg-primary-50 text-primary-500">
                        <SquaresFour className="size-4" />
                    </span>
                    <span className="min-w-0 flex-1">
                        <span className="block text-sm font-medium text-neutral-800">
                            {t('packs.title', { defaultValue: 'Start from a template' })}
                        </span>
                        <span className="block text-xs text-muted-foreground">
                            {t('packs.subtitle', {
                                defaultValue:
                                    'Add a ready-made set of stages and sub-statuses. Statuses you already have are skipped.',
                            })}
                        </span>
                    </span>
                    <CaretDown
                        className={cn(
                            'size-4 shrink-0 text-neutral-400 transition-transform',
                            open && 'rotate-180'
                        )}
                    />
                </button>
            </CollapsibleTrigger>
            <CollapsibleContent>
                <div className="border-t border-neutral-100 p-4">
                    {packs.isLoading ? (
                        <div className="grid gap-3 sm:grid-cols-2">
                            <Skeleton className="h-28 w-full" />
                            <Skeleton className="h-28 w-full" />
                        </div>
                    ) : packs.isError ? (
                        <div className="flex items-center justify-between gap-3 text-sm text-muted-foreground">
                            <span>
                                {t('packs.loadError', {
                                    defaultValue: 'Couldn’t load templates.',
                                })}
                            </span>
                            <MyButton
                                buttonType="text"
                                scale="small"
                                onClick={() => packs.refetch()}
                            >
                                {t('packs.retry', { defaultValue: 'Retry' })}
                            </MyButton>
                        </div>
                    ) : (
                        <>
                            {blockedReason && (
                                <p className="mb-3 text-xs text-muted-foreground">{blockedReason}</p>
                            )}
                            <div className="grid gap-3 sm:grid-cols-2">
                                {(packs.data ?? []).map((pack) => {
                                    const added = pack.missing_count === 0;
                                    const extra = pack.labels.length - PREVIEW_LIMIT;
                                    return (
                                        <div
                                            key={pack.code}
                                            className="flex flex-col gap-2 rounded-lg border border-neutral-200 p-3"
                                        >
                                            <div>
                                                <p className="text-sm font-medium text-neutral-800">
                                                    {pack.title}
                                                </p>
                                                {pack.description && (
                                                    <p className="mt-0.5 text-xs text-muted-foreground">
                                                        {pack.description}
                                                    </p>
                                                )}
                                            </div>
                                            <div className="flex flex-wrap gap-1">
                                                {pack.labels.slice(0, PREVIEW_LIMIT).map((label) => (
                                                    <span
                                                        key={label}
                                                        className="rounded-full border border-neutral-200 bg-neutral-50 px-2 py-0.5 text-xs text-neutral-600"
                                                    >
                                                        {label}
                                                    </span>
                                                ))}
                                                {extra > 0 && (
                                                    <span className="px-1 py-0.5 text-xs text-muted-foreground">
                                                        {t('packs.more', {
                                                            defaultValue: '+{{n}} more',
                                                            n: extra,
                                                        })}
                                                    </span>
                                                )}
                                            </div>
                                            <div className="mt-auto flex justify-end pt-1">
                                                {added ? (
                                                    <span className="inline-flex items-center gap-1 text-xs font-medium text-success-600">
                                                        <CheckCircle className="size-4" weight="fill" />
                                                        {t('packs.added', { defaultValue: 'Added' })}
                                                    </span>
                                                ) : (
                                                    <MyButton
                                                        buttonType="secondary"
                                                        scale="small"
                                                        disable={blockedReason ? true : undefined}
                                                        onAsyncClick={() => apply(pack.code, pack.title)}
                                                        loadingText={t('packs.adding', {
                                                            defaultValue: 'Adding…',
                                                        })}
                                                    >
                                                        {pack.missing_count < pack.labels.length
                                                            ? t('packs.addMissing', {
                                                                  defaultValue: 'Add {{n}} missing',
                                                                  n: pack.missing_count,
                                                              })
                                                            : t('packs.add', { defaultValue: 'Add' })}
                                                    </MyButton>
                                                )}
                                            </div>
                                        </div>
                                    );
                                })}
                            </div>
                        </>
                    )}
                </div>
            </CollapsibleContent>
        </Collapsible>
    );
}
