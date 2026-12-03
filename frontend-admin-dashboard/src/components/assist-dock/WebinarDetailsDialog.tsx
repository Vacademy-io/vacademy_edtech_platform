import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowSquareOut, CalendarBlank, Clock } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Skeleton } from '@/components/ui/skeleton';
import { safeLink, useWebinarClass, webinarPhase, type WebinarDto } from '@/services/webinars';
import { LiveDot } from './LiveDot';
import { WebinarInviteShare } from './WebinarInviteShare';

const SECOND_MS = 1000;
const MINUTE_MS = 60 * SECOND_MS;
const HOUR_MS = 60 * MINUTE_MS;
const DAY_MS = 24 * HOUR_MS;

/** One tile of the countdown, as on the learner registration page. */
function TimeUnit({ value, label }: { value: string; label: string }) {
    return (
        <div className="flex flex-col items-center gap-1">
            <div className="flex size-14 items-center justify-center rounded-lg bg-primary-500 text-h2 font-semibold text-white shadow-sm sm:size-16">
                {value}
            </div>
            <span className="text-caption uppercase tracking-wide text-neutral-500">{label}</span>
        </div>
    );
}

function TimeSeparator() {
    return (
        <div className="flex flex-col gap-1 pb-6" aria-hidden>
            <span className="size-1.5 rounded-full bg-primary-300" />
            <span className="size-1.5 rounded-full bg-primary-300" />
        </div>
    );
}

/**
 * A webinar opened from the Assist Dock Webinars panel: the same countdown and cover image the
 * learner registration page shows, a Join that drops the admin straight into the class, and the
 * public registration link to invite their team. The countdown ticks every second only while the
 * dialog is open.
 */
export function WebinarDetailsDialog({
    webinar,
    onClose,
    canJoin,
    onJoin,
}: {
    webinar: WebinarDto;
    onClose: () => void;
    canJoin: boolean;
    onJoin: () => Promise<void>;
}) {
    const { t, i18n } = useTranslation('webinarsPanel');
    const [now, setNow] = useState(() => Date.now());
    useEffect(() => {
        const id = window.setInterval(() => setNow(Date.now()), SECOND_MS);
        return () => window.clearInterval(id);
    }, []);

    const classInfo = useWebinarClass(webinar.liveScheduleId);
    const phase = webinarPhase(webinar, now);
    // The class's own registration page; without a class, the public join link the super
    // admin entered.
    const classLink = classInfo.data?.registrationUrl ?? null;
    const inviteLink = classLink ?? safeLink(webinar.joinUrl);

    const locale = i18n.language;
    const time = (iso: string) =>
        new Date(iso).toLocaleTimeString(locale, { hour: 'numeric', minute: '2-digit' });
    const date = new Date(webinar.startsAt).toLocaleDateString(locale, {
        weekday: 'short',
        day: 'numeric',
        month: 'short',
        year: 'numeric',
    });

    const left = Math.max(0, Date.parse(webinar.startsAt) - now);
    const days = Math.floor(left / DAY_MS);
    const pad = (n: number) => String(n).padStart(2, '0');

    const footer =
        phase === 'past' ? undefined : canJoin ? (
            phase === 'live' ? (
                <MyButton
                    scale="large"
                    className="w-full bg-danger-500 hover:bg-danger-600 active:bg-danger-600 sm:w-auto"
                    onAsyncClick={onJoin}
                >
                    <span className="flex items-center gap-2">
                        <LiveDot onRed />
                        {t('joinNow')}
                    </span>
                </MyButton>
            ) : (
                <MyButton scale="large" className="w-full sm:w-auto" onAsyncClick={onJoin}>
                    <span className="flex items-center gap-2">
                        {t('join')}
                        <ArrowSquareOut size={16} />
                    </span>
                </MyButton>
            )
        ) : (
            <p className="text-caption text-neutral-500">{t('linkSoon')}</p>
        );

    return (
        <MyDialog
            heading={webinar.title}
            open
            onOpenChange={(v) => !v && onClose()}
            dialogWidth="max-w-2xl"
            footer={footer}
        >
            <div className="flex flex-col items-center gap-5">
                {phase === 'upcoming' ? (
                    <div className="flex flex-col items-center gap-3">
                        <p className="text-body font-medium text-neutral-500">
                            {t('startsInLabel')}
                        </p>
                        <div
                            className="flex items-center gap-2 sm:gap-3"
                            role="timer"
                            aria-live="off"
                        >
                            {days > 0 ? (
                                <>
                                    <TimeUnit value={String(days)} label={t('days')} />
                                    <TimeSeparator />
                                </>
                            ) : null}
                            <TimeUnit
                                value={pad(Math.floor((left % DAY_MS) / HOUR_MS))}
                                label={t('hours')}
                            />
                            <TimeSeparator />
                            <TimeUnit
                                value={pad(Math.floor((left % HOUR_MS) / MINUTE_MS))}
                                label={t('mins')}
                            />
                            <TimeSeparator />
                            <TimeUnit
                                value={pad(Math.floor((left % MINUTE_MS) / SECOND_MS))}
                                label={t('secs')}
                            />
                        </div>
                    </div>
                ) : phase === 'live' ? (
                    <span className="inline-flex items-center gap-2 rounded-full border border-danger-200 bg-danger-50 px-4 py-2 text-body font-semibold text-danger-600">
                        <LiveDot />
                        {t('liveNow')}
                    </span>
                ) : (
                    <p className="text-body font-medium text-neutral-500">{t('ended')}</p>
                )}

                {/* The class cover, uncropped, as on the registration page. */}
                {classInfo.isLoading ? (
                    <Skeleton className="h-48 w-full rounded-lg" />
                ) : classInfo.data?.coverUrl ? (
                    <img
                        src={classInfo.data.coverUrl}
                        alt={webinar.title}
                        className="h-auto max-h-80 w-auto max-w-full rounded-lg object-contain shadow-sm"
                    />
                ) : null}

                {webinar.description ? (
                    <p className="w-full whitespace-pre-line text-body text-neutral-600">
                        {webinar.description}
                    </p>
                ) : null}

                <div className="flex w-full flex-wrap items-center justify-center gap-x-5 gap-y-2 rounded-lg border border-neutral-200 px-4 py-3 text-body">
                    <span className="flex items-center gap-2">
                        <Clock size={16} className="text-primary-400" />
                        <span className="text-neutral-500">{t('start')}</span>
                        <span className="font-semibold text-neutral-800">
                            {time(webinar.startsAt)}
                        </span>
                    </span>
                    <span className="flex items-center gap-2">
                        <Clock size={16} className="text-primary-300" />
                        <span className="text-neutral-500">{t('end')}</span>
                        <span className="font-semibold text-neutral-800">
                            {time(webinar.endsAt)}
                        </span>
                    </span>
                    <span className="flex items-center gap-2">
                        <CalendarBlank size={16} className="text-primary-300" />
                        <span className="font-medium text-neutral-700">{date}</span>
                    </span>
                </div>

                {phase !== 'past' && inviteLink && !classInfo.isLoading ? (
                    <WebinarInviteShare
                        link={inviteLink}
                        shortenKey={classLink ? (webinar.liveScheduleId ?? null) : null}
                        title={webinar.title}
                        when={`${date}, ${time(webinar.startsAt)}`}
                    />
                ) : null}
            </div>
        </MyDialog>
    );
}
