import { format } from 'date-fns';
import { useQuery } from '@tanstack/react-query';
import { ClockCounterClockwise } from '@phosphor-icons/react';
import { cn, parseHtmlToString } from '@/lib/utils';
import { fetchLeadFollowups, type LeadFollowup } from './complete-followup-popover';

const plain = (raw?: string | null): string =>
    raw ? (/<\/?[a-z][^>]*>/i.test(raw) ? parseHtmlToString(raw) : raw).trim() : '';

const when = (raw?: string | null): string =>
    raw ? format(new Date(raw), 'd MMM yyyy, h:mm a') : '';

const happenedAt = (f: LeadFollowup): number =>
    Date.parse(f.closed_at ?? f.schedule_time ?? f.created_at) || 0;

/**
 * What was said on the lead's earlier follow-ups, newest first, so a counsellor closing one and
 * booking the next reads the history in the same window. Shares the follow-ups cache with the
 * pop-up and the side panel. Renders nothing when the lead has no follow-up with anything written.
 */
export function PreviousFollowUps({
    audienceResponseId,
    enabled = true,
    className,
}: {
    audienceResponseId?: string;
    enabled?: boolean;
    className?: string;
}) {
    const { data } = useQuery({
        queryKey: ['lead-followups', audienceResponseId],
        queryFn: () => fetchLeadFollowups(audienceResponseId as string),
        enabled: enabled && !!audienceResponseId,
        staleTime: 60 * 1000,
    });
    const rows = (data ?? [])
        .map((f) => ({
            f,
            note: plain(f.content),
            closing: plain(f.closer_reason),
            response: plain(f.student_response),
        }))
        .filter((r) => r.note || r.closing || r.response)
        .sort((a, b) => happenedAt(b.f) - happenedAt(a.f));
    if (!enabled || rows.length === 0) return null;

    return (
        <section
            aria-label="Previous follow-ups"
            className={cn('rounded-lg border border-neutral-200 bg-neutral-50', className)}
        >
            <p className="flex items-center gap-1.5 px-2.5 pt-2 text-xs font-semibold text-neutral-700">
                <ClockCounterClockwise className="size-3.5 text-neutral-500" />
                Previous follow-ups ({rows.length})
            </p>
            <ul className="max-h-40 divide-y divide-neutral-200 overflow-y-auto px-2.5 pb-1">
                {rows.map(({ f, note, closing, response }) => (
                    <li key={f.id} className="py-1.5 text-xs text-neutral-700">
                        <p className="text-caption text-neutral-500">
                            {f.is_closed
                                ? `Completed ${when(f.closed_at)}`
                                : `Open, due ${when(f.schedule_time)}`}
                        </p>
                        {note && <p className="whitespace-pre-wrap break-words">{note}</p>}
                        {response && (
                            <p className="break-words">
                                <span className="text-neutral-500">Response:</span> {response}
                            </p>
                        )}
                        {closing && (
                            <p className="whitespace-pre-wrap break-words">
                                <span className="text-neutral-500">Closing note:</span> {closing}
                            </p>
                        )}
                    </li>
                ))}
            </ul>
        </section>
    );
}
