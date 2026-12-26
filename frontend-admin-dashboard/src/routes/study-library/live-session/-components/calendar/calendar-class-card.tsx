import { useState } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { format, type Locale } from 'date-fns';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    ArrowSquareOut,
    Chalkboard,
    Clock,
    Copy,
    UsersThree,
    VideoCamera,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { cn } from '@/lib/utils';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { useHostJoin } from '../../-hooks/useHostJoin';
import {
    describeTimeUntilStart,
    getSessionJoinLink,
    isHostWindowOpen,
} from '../../-utils/live-sesstions';
import { AccessBadge } from '../session-card-shell';
import { AiClassBadge } from '../ai-class/AiClassBits';
import { classStatus, type CalendarClass, type CalendarClassStatus } from './calendar-utils';

export const STATUS_STYLE: Record<CalendarClassStatus, { chip: string; dot: string }> = {
    live: { chip: 'bg-danger-50 text-danger-600', dot: 'bg-danger-500' },
    upcoming: { chip: 'bg-primary-50 text-primary-500', dot: 'bg-primary-500' },
    past: { chip: 'bg-neutral-100 text-neutral-500', dot: 'bg-neutral-300' },
};

interface ClassCardProps {
    entry: CalendarClass;
    locale: Locale;
    /** The institute's learner portal, which public class links point at. */
    portalUrl: string;
}

/** One class in the day popup: who and when, its public link, and the way in. */
export const CalendarClassCard = ({ entry, locale, portalUrl }: ClassCardProps) => {
    const { t } = useTranslation('studyLibraryLiveClassesCalendar');
    const { t: tCard } = useTranslation('studyLibraryLiveSessionCard');
    const { t: tAi } = useTranslation('studyLibraryAiClass');
    const navigate = useNavigate();
    const { resolveHostAction } = useHostJoin();
    const [confirmEarlyStart, setConfirmEarlyStart] = useState(false);

    const { item } = entry;
    const status = classStatus(entry);
    const host =
        status === 'past'
            ? null
            : resolveHostAction({
                  sessionId: item.session_id,
                  scheduleId: item.schedule_id,
                  linkType: item.link_type,
                  meetingLink: item.meeting_link,
                  defaultClassLink: item.default_class_link,
              });
    const publicLink =
        item.access_level?.toLowerCase() === 'public' && portalUrl
            ? getSessionJoinLink(item, portalUrl)
            : '';
    const timeUntilStart = describeTimeUntilStart(entry.start);

    const join = async () => {
        if (!host) return;
        // Joining creates the meeting room, so doing it days early asks first.
        if (
            host.kind === 'host' &&
            !isHostWindowOpen(entry.start, entry.end, item.waiting_room_time)
        ) {
            setConfirmEarlyStart(true);
            return;
        }
        await host.run();
    };

    const copyLink = async () => {
        try {
            await navigator.clipboard.writeText(publicLink);
            toast.success(t('linkCopied'));
        } catch {
            toast.error(t('copyFailed'));
        }
    };

    const batchTerm = getTerminology(ContentTerms.Batch, SystemTerms.Batch);
    const teacherTerm = getTerminology(RoleTerms.Teacher, SystemTerms.Teacher);

    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4">
            <div className="flex flex-wrap items-start justify-between gap-2">
                <div className="min-w-0">
                    <p className="text-subtitle font-semibold text-neutral-700">{item.title}</p>
                    {item.subject ? (
                        <p className="text-caption text-neutral-500">{item.subject}</p>
                    ) : null}
                </div>
                <div className="flex shrink-0 items-center gap-2">
                    <AiClassBadge linkType={item.link_type} />
                    <AccessBadge accessLevel={item.access_level} />
                    <span
                        className={cn(
                            'rounded-full px-2.5 py-1 text-caption font-medium',
                            STATUS_STYLE[status].chip
                        )}
                    >
                        {t(`status.${status}`)}
                    </span>
                </div>
            </div>

            <div className="flex flex-col gap-1.5 text-body text-neutral-600">
                <span className="flex items-center gap-2">
                    <Clock size={16} className="shrink-0 text-neutral-400" />
                    {format(entry.start, 'h:mm a', { locale })} –{' '}
                    {format(entry.end, 'h:mm a', { locale })}
                </span>
                <span className="flex items-start gap-2">
                    <UsersThree size={16} className="mt-0.5 shrink-0 text-neutral-400" />
                    <span>
                        <span className="font-medium">{batchTerm}:</span>{' '}
                        {entry.batches.join(' · ') || t('notAssigned')}
                    </span>
                </span>
                <span className="flex items-start gap-2">
                    <Chalkboard size={16} className="mt-0.5 shrink-0 text-neutral-400" />
                    <span>
                        <span className="font-medium">{teacherTerm}:</span>{' '}
                        {entry.teachers.join(', ') || t('notAssigned')}
                    </span>
                </span>
            </div>

            {publicLink ? (
                <div className="flex flex-wrap items-center gap-2 rounded-md border border-neutral-200 bg-neutral-50 p-2">
                    <div className="min-w-0 flex-1">
                        <p className="text-caption font-medium text-neutral-600">
                            {t('publicLink')}
                        </p>
                        <p className="truncate text-caption text-neutral-500" title={publicLink}>
                            {publicLink}
                        </p>
                    </div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => void copyLink()}
                    >
                        <Copy size={14} className="mr-1.5" />
                        {t('copyLink')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        layoutVariant="icon"
                        aria-label={t('openPublicPage')}
                        title={t('openPublicPage')}
                        onClick={() => window.open(publicLink, '_blank', 'noopener,noreferrer')}
                    >
                        <ArrowSquareOut size={14} />
                    </MyButton>
                </div>
            ) : null}

            <div className="flex flex-wrap justify-end gap-2">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="medium"
                    onClick={() =>
                        navigate({
                            to: '/study-library/live-session/view/$sessionId',
                            params: { sessionId: item.session_id },
                        })
                    }
                >
                    {t('viewDetails')}
                </MyButton>
                {host ? (
                    <MyButton type="button" buttonType="primary" scale="medium" onAsyncClick={join}>
                        <VideoCamera size={16} weight="fill" className="mr-2" />
                        {host.kind === 'assist' ? tAi('run.action') : t('joinClass')}
                    </MyButton>
                ) : null}
            </div>

            <AlertDialog open={confirmEarlyStart} onOpenChange={setConfirmEarlyStart}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>{tCard('earlyStart.title')}</AlertDialogTitle>
                        <AlertDialogDescription>
                            {timeUntilStart
                                ? tCard('earlyStart.bodyWithTime', { time: timeUntilStart })
                                : tCard('earlyStart.body')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{tCard('earlyStart.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={async () => {
                                setConfirmEarlyStart(false);
                                await host?.run();
                            }}
                        >
                            {tCard('earlyStart.confirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
};
