import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { CalendarCheck } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Skeleton } from '@/components/ui/skeleton';
import { useEnrolmentBreakSettings } from '@/services/enrolment-breaks';
import {
    CLASS_START_QUERY_KEY,
    saveClassStart,
    useLearnerClassStarts,
    type BatchClassStart,
} from '@/services/class-start';
import { formatDay, localToday } from './break-utils';

interface ClassStartCardProps {
    userId: string;
    instituteId: string;
}

interface RowProps extends ClassStartCardProps {
    item: BatchClassStart;
    canSet: boolean;
}

const ClassStartRow = ({ item, userId, instituteId, canSet }: RowProps) => {
    const { t } = useTranslation('manageStudentsBreaks');
    const queryClient = useQueryClient();
    const today = localToday();
    const [draft, setDraft] = useState<string | null>(null);
    const ahead = Boolean(item.start_date && item.start_date > today);

    const save = useMutation({
        mutationFn: (date: string | null) =>
            saveClassStart(instituteId, userId, item.package_session_id, date),
        onSuccess: (_res, date) => {
            toast.success(date ? t('classStart.toast.saved') : t('classStart.toast.cleared'));
            queryClient.invalidateQueries({ queryKey: [CLASS_START_QUERY_KEY] });
            setDraft(null);
        },
        onError: (err: { response?: { data?: { message?: string } }; message?: string }) => {
            toast.error(err?.response?.data?.message || err?.message || t('toast.failed'));
        },
    });

    return (
        <li className="space-y-2 py-2 text-caption">
            <div className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                    <span className="block truncate font-semibold text-neutral-800">
                        {item.batch_label}
                    </span>
                    <span className="block text-neutral-500">
                        {ahead
                            ? t('classStart.from', { date: formatDay(item.start_date) })
                            : t('classStart.fromEnrolment')}
                    </span>
                </div>
                {draft === null && (
                    <div className="flex shrink-0 gap-2">
                        {canSet && (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setDraft(ahead ? item.start_date ?? '' : '')}
                            >
                                {ahead ? t('classStart.change') : t('classStart.set')}
                            </MyButton>
                        )}
                        {ahead && (
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                disable={save.isPending}
                                onClick={() => save.mutate(null)}
                            >
                                {t('classStart.clear')}
                            </MyButton>
                        )}
                    </div>
                )}
            </div>
            {draft !== null && (
                <div className="flex flex-wrap items-center gap-2">
                    <MyInput
                        inputType="date"
                        input={draft}
                        onChangeFunction={(e) => setDraft(e.target.value)}
                        min={today}
                        aria-label={t('classStart.title')}
                    />
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="small"
                        disable={!draft || draft < today || save.isPending}
                        onClick={() => save.mutate(draft)}
                    >
                        {t('classStart.save')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        onClick={() => setDraft(null)}
                    >
                        {t('form.cancel')}
                    </MyButton>
                </div>
            )}
        </li>
    );
};

/**
 * The first class day of each batch the learner is in. Gated like the cards around it; when the
 * switch is off, only a date still ahead is shown, so it can be removed.
 */
export const ClassStartCard = ({ userId, instituteId }: ClassStartCardProps) => {
    const { t } = useTranslation('manageStudentsBreaks');
    const settings = useEnrolmentBreakSettings();
    const { data, isLoading, isError, refetch } = useLearnerClassStarts(
        userId,
        instituteId,
        settings.configured
    );
    const today = localToday();
    const items = (data ?? []).filter(
        (x) => settings.enabled || (x.start_date && x.start_date > today)
    );

    if (!userId || !settings.configured) return null;
    if (items.length === 0 && !(settings.enabled && (isLoading || isError))) return null;

    return (
        <section
            className="rounded-lg border border-neutral-200 bg-card p-3"
            aria-labelledby="class-start-title"
        >
            <div className="flex min-w-0 items-start gap-2">
                <span className="rounded-md bg-primary-50 p-1.5 text-primary-500">
                    <CalendarCheck className="size-4" />
                </span>
                <div className="min-w-0">
                    <h3
                        id="class-start-title"
                        className="text-body font-semibold text-neutral-800"
                    >
                        {t('classStart.title')}
                    </h3>
                    <p className="text-caption text-neutral-500">{t('classStart.subtitle')}</p>
                </div>
            </div>
            <div className="mt-3">
                {isLoading && <Skeleton className="h-12 w-full" />}
                {isError && (
                    <div className="flex items-center justify-between gap-2 rounded-md bg-danger-50 p-3 text-caption text-danger-700 ring-1 ring-danger-200">
                        <span>{t('classStart.error')}</span>
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={() => refetch()}
                        >
                            {t('card.retry')}
                        </MyButton>
                    </div>
                )}
                {items.length > 0 && (
                    <ul className="divide-y divide-neutral-100">
                        {items.map((x) => (
                            <ClassStartRow
                                key={x.package_session_id}
                                item={x}
                                userId={userId}
                                instituteId={instituteId}
                                canSet={settings.enabled}
                            />
                        ))}
                    </ul>
                )}
            </div>
        </section>
    );
};
