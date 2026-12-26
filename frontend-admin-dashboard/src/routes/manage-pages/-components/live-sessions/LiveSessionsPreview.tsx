import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { Broadcast } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { LIVE_SESSION_CATALOGUE_QUERY_KEY, listCatalogueLiveSessions } from '@/services/live-session-catalogue';

const COLS: Record<number, string> = { 2: 'grid-cols-2', 3: 'grid-cols-3', 4: 'grid-cols-4' };

const when = (iso: string, timezone: string) => {
    try {
        return new Intl.DateTimeFormat(undefined, {
            dateStyle: 'medium',
            timeStyle: 'short',
            timeZone: timezone || undefined,
        }).format(new Date(iso));
    } catch {
        return new Date(iso).toLocaleString();
    }
};

/** Builder canvas preview of `liveSessions`: the published classes the live section will show. */
export const LiveSessionsPreview: React.FC<{ props: any }> = ({ props }) => {
    const { data = [], isLoading } = useQuery({
        queryKey: LIVE_SESSION_CATALOGUE_QUERY_KEY,
        queryFn: () => listCatalogueLiveSessions(),
        staleTime: 60_000,
    });
    const limit = Math.min(24, Math.max(1, Number(props.limit) || 6));
    const shown = data.slice(0, limit);
    const cols = COLS[Number(props.columns) || 3] ?? COLS[3];

    return (
        <div className="p-6">
            {props.title && <h2 className="text-xl font-semibold">{props.title}</h2>}
            {props.subtitle && <p className="mb-4 text-sm text-neutral-500">{props.subtitle}</p>}
            {isLoading ? (
                <p className="text-sm text-neutral-400">Loading live classes…</p>
            ) : shown.length === 0 ? (
                <div className="rounded-md border border-dashed p-6 text-center text-sm text-neutral-500">
                    No upcoming live classes are published yet. Schedule a Public Class and tick “Publish to Course
                    Catalogue”. Visitors will not see this section until one is published.
                </div>
            ) : (
                <div className={cn('grid gap-4', cols)}>
                    {shown.map((s) => (
                        <div key={s.schedule_id} className="overflow-hidden rounded-lg border">
                            {s.image_url ? (
                                <img src={s.image_url} alt="" className="aspect-video w-full object-cover" />
                            ) : (
                                <div className="flex aspect-video items-center justify-center bg-neutral-100">
                                    <Broadcast className="size-8 text-neutral-400" />
                                </div>
                            )}
                            <div className="flex flex-col gap-1 p-3">
                                <span className="font-medium">{s.title}</span>
                                <span className="text-xs text-neutral-500">{when(s.starts_at, s.timezone)}</span>
                                {props.showPrice !== false && (
                                    <span className="text-sm font-semibold">
                                        {s.is_paid ? `${s.currency ?? ''} ${s.price ?? ''}`.trim() : 'Free'}
                                    </span>
                                )}
                                <span className="text-xs font-medium text-primary-500">
                                    {props.cardLabel?.trim() || 'View details'}
                                </span>
                            </div>
                        </div>
                    ))}
                </div>
            )}
        </div>
    );
};
