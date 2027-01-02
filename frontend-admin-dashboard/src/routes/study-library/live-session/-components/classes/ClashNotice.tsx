import { useQueries } from '@tanstack/react-query';
import { Warning } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyInput } from '@/components/design-system/input';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import { checkSavedClassClashes } from '@/services/class-timetable';
import { shortDate } from './timetable-utils';

const SHOWN = 5;

interface Props {
    sessionIds: string[];
    teacherUserIds: string[];
    batchIds: string[];
    reason: string;
    onReasonChange: (reason: string) => void;
}

/** Double bookings the class about to be saved would make. Shows nothing while there are none. */
export function ClashNotice({
    sessionIds,
    teacherUserIds,
    batchIds,
    reason,
    onReasonChange,
}: Props) {
    const { t } = useTranslation('classTimetable');
    const instituteId = getCurrentInstituteId() ?? '';
    const results = useQueries({
        queries: sessionIds.filter(Boolean).map((sessionId) => {
            const request = { instituteId, sessionId, teacherUserIds, batchIds };
            return {
                queryKey: ['class-clashes', request],
                queryFn: () => checkSavedClassClashes(request),
                enabled: !!instituteId,
            };
        }),
    });
    const clashes = results.flatMap((r) => r.data?.clashes ?? []);
    const blocked = results.some((r) => r.data?.blocked);

    if (results.some((r) => r.isError)) {
        return <p className="text-body text-warning-600">{t('clash.checkFailed')}</p>;
    }
    if (!clashes.length) return null;
    return (
        <div
            role="status"
            className={cn(
                'flex flex-col gap-3 rounded-md border p-4',
                blocked ? 'border-danger-200 bg-danger-50' : 'border-warning-200 bg-warning-50'
            )}
        >
            <p className="flex items-center gap-2 text-subtitle text-neutral-700">
                <Warning /> {t('clash.title', { count: clashes.length })}
            </p>
            <ul className="list-disc ps-5 text-body text-neutral-600">
                {clashes.slice(0, SHOWN).map((c) => (
                    <li key={`${c.kind}-${c.resource.id}-${c.date}-${c.startTime}-${c.otherScheduleId}`}>
                        {t(`clash.line.${c.kind}`, {
                            name: c.resource.name,
                            date: shortDate(c.date),
                            time: c.startTime,
                            other: c.otherTitle,
                            otherTime: c.otherStartTime,
                        })}
                    </li>
                ))}
                {clashes.length > SHOWN && (
                    <li>{t('clash.more', { count: clashes.length - SHOWN })}</li>
                )}
            </ul>
            {blocked ? (
                <MyInput
                    inputType="text"
                    label={t('clash.reasonLabel')}
                    input={reason}
                    onChangeFunction={(e) => onReasonChange(e.target.value)}
                />
            ) : (
                <p className="text-caption text-neutral-500">{t('clash.canContinue')}</p>
            )}
        </div>
    );
}
