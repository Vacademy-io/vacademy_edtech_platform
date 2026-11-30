/**
 * Bottom-right panel following the bulk emails this browser sent: queue position, live count, time
 * left, and how it ended. Mounted once at the app root so it stays while the admin moves around.
 *
 * It polls only while a followed send is unfinished, and never when nothing is followed.
 */
import { useEffect } from 'react';
import axios from 'axios';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { CheckCircle, Clock, PauseCircle, PaperPlaneTilt, WarningCircle, X } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Progress } from '@/components/ui/progress';
import { cn } from '@/lib/utils';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    getRecentBulkSends,
    UNFINISHED_SEND_STATUSES,
    type BulkSendProgress,
} from '@/services/unified-send-service';
import { forgetBulkSend, useWatchedBulkSends, type WatchedBulkSend } from './bulk-send-watch';

const POLL_MS = 5_000;
/** After a failed check, try again this much later rather than every few seconds. */
const ERROR_POLL_MS = 60_000;
/** A followed send the server does not list yet (its first part is still being stored). */
const NOT_LISTED_GRACE_MS = 2 * 60 * 1000;

/** The server has no progress for us (not deployed yet, or not allowed): stop asking and hide. */
const progressUnavailable = (error: unknown) => {
    const status = axios.isAxiosError(error) ? error.response?.status : undefined;
    return status === 403 || status === 404 || status === 405;
};

export function formatDuration(seconds: number, t: TFunction): string {
    if (seconds < 60) return t('time.underAMinute');
    const minutes = Math.ceil(seconds / 60);
    if (minutes < 60) return t('time.minutes', { count: minutes });
    const hours = Math.floor(minutes / 60);
    const rest = minutes % 60;
    return rest === 0
        ? t('time.hours', { count: hours })
        : t('time.hoursMinutes', { hours, minutes: rest });
}

const isUnfinished = (send?: BulkSendProgress) =>
    !!send && UNFINISHED_SEND_STATUSES.includes(send.status);

export const BulkSendProgressPanel = () => {
    const watched = useWatchedBulkSends();
    const instituteId = getCurrentInstituteId();
    const mine = watched.filter((w) => w.instituteId === instituteId);

    const { data: sends, error } = useQuery({
        queryKey: ['bulk-send-progress', instituteId],
        queryFn: () => getRecentBulkSends(instituteId as string),
        enabled: !!instituteId && mine.length > 0,
        retry: (failures, failure) => !progressUnavailable(failure) && failures < 3,
        refetchInterval: (query) => {
            if (query.state.status === 'error') {
                return progressUnavailable(query.state.error) ? false : ERROR_POLL_MS;
            }
            const byId = new Map((query.state.data ?? []).map((s) => [s.sendId, s]));
            // Keep polling while any followed send is unfinished or not listed yet.
            return mine.some((w) => !byId.has(w.sendId) || isUnfinished(byId.get(w.sendId)))
                ? POLL_MS
                : false;
        },
        refetchOnWindowFocus: true,
    });

    // A followed send the server no longer lists (finished more than half an hour ago) is dropped.
    useEffect(() => {
        if (!sends) return;
        const listed = new Set(sends.map((s) => s.sendId));
        mine.forEach((w) => {
            if (!listed.has(w.sendId) && Date.now() - w.queuedAt > NOT_LISTED_GRACE_MS) {
                forgetBulkSend(w.sendId);
            }
        });
    }, [sends, mine]);

    if (mine.length === 0 || progressUnavailable(error)) return null;
    const byId = new Map((sends ?? []).map((s) => [s.sendId, s]));

    return (
        <div
            className="fixed inset-x-4 bottom-4 z-50 flex flex-col gap-2 sm:left-auto sm:w-96"
            role="status"
            aria-live="polite"
        >
            {mine
                .slice(-3)
                .reverse()
                .map((w) => (
                    <SendCard key={w.sendId} watched={w} send={byId.get(w.sendId)} />
                ))}
        </div>
    );
};

const SendCard = ({ watched, send }: { watched: WatchedBulkSend; send?: BulkSendProgress }) => {
    const { t } = useTranslation('bulkSendProgress');
    const total = Math.max(send?.total ?? 0, watched.total);
    const done = (send?.sent ?? 0) + (send?.failed ?? 0);
    const percent = total > 0 ? Math.min(100, Math.round((done / total) * 100)) : 0;
    const status = send?.status ?? 'QUEUED';
    const finished = !!send && !isUnfinished(send);
    const failedBadly = status === 'STOPPED' || status === 'FAILED';

    const Icon =
        status === 'COMPLETED'
            ? CheckCircle
            : failedBadly || status === 'PARTIAL'
              ? WarningCircle
              : status === 'PAUSED'
                ? PauseCircle
                : status === 'QUEUED'
                  ? Clock
                  : PaperPlaneTilt;

    return (
        <div className="rounded-lg border border-neutral-200 bg-white p-3 shadow-lg">
            <div className="flex items-start gap-2">
                <Icon
                    className={cn(
                        'mt-0.5 size-5 shrink-0',
                        status === 'COMPLETED' && 'text-success-600',
                        (failedBadly || status === 'PARTIAL') && 'text-warning-600',
                        !finished && 'text-primary-500'
                    )}
                    weight="fill"
                />
                <div className="min-w-0 flex-1">
                    <p className="text-subtitle font-semibold text-neutral-700">
                        {t(`status.${status}`)}
                        <span className="font-normal text-neutral-500">
                            {' · '}
                            {t('recipients', { count: total, formatted: total.toLocaleString() })}
                        </span>
                    </p>
                    <p className="text-caption text-neutral-600">
                        {t('counts', {
                            sent: (send?.sent ?? 0).toLocaleString(),
                            total: total.toLocaleString(),
                        })}
                        {(send?.failed ?? 0) > 0 &&
                            ` · ${t('failed', { count: send?.failed, formatted: send?.failed.toLocaleString() })}`}
                    </p>
                </div>
                {finished && (
                    <MyButton
                        type="button"
                        buttonType="text"
                        layoutVariant="icon"
                        scale="small"
                        onClick={() => forgetBulkSend(watched.sendId)}
                        aria-label={t('dismiss')}
                    >
                        <X className="size-4" />
                    </MyButton>
                )}
            </div>

            {!finished && <Progress value={percent} className="mt-2 h-2 !bg-neutral-100" />}

            <SendDetail send={send} t={t} />
        </div>
    );
};

const SendDetail = ({ send, t }: { send?: BulkSendProgress; t: TFunction }) => {
    if (!send) {
        return <p className="mt-2 text-caption text-neutral-500">{t('queuing')}</p>;
    }
    const lines: string[] = [];
    switch (send.status) {
        case 'QUEUED':
            lines.push(
                send.startsInSeconds && send.startsInSeconds >= 60
                    ? t('startsIn', { time: formatDuration(send.startsInSeconds, t) })
                    : t('startsNow')
            );
            break;
        case 'SENDING':
            if (send.finishInSeconds != null) {
                lines.push(t('timeLeft', { time: formatDuration(send.finishInSeconds, t) }));
            }
            break;
        case 'PAUSED':
            lines.push(
                t('paused', { time: formatDuration(send.resumesInSeconds ?? 0, t) })
            );
            break;
        case 'STOPPED':
        case 'FAILED':
            lines.push(send.message || t('stopped'));
            break;
        default:
            break;
    }
    if ((send.status === 'SENDING' || send.status === 'QUEUED') && send.ratePerMinute) {
        lines.push(
            send.platformBusy && send.otherInstitutesSending > 0
                ? t('speedShared', {
                      rate: send.ratePerMinute.toLocaleString(),
                      count: send.otherInstitutesSending,
                  })
                : t('speed', { rate: send.ratePerMinute.toLocaleString() })
        );
    }
    if (isUnfinished(send)) {
        lines.push(t('closeSafely'));
    }
    if (lines.length === 0) return null;
    return (
        <div className="mt-2 space-y-0.5">
            {lines.map((line) => (
                <p key={line} className="text-caption text-neutral-500">
                    {line}
                </p>
            ))}
        </div>
    );
};
