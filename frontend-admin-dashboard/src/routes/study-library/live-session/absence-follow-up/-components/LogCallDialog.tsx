/**
 * "Log call" for one absence follow-up: what the learner said, optionally "Mark done", and the
 * calls logged before.
 */
import { useEffect, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Phone } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { Textarea } from '@/components/ui/textarea';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { AbsenceStageBadge } from '@/components/shared/absence-stage-badge';
import { formatDateTime } from '@/lib/formatters';
import { serverErrorMessage } from '@/services/payment-logs';
import { saveFollowupFeedback, type AbsenceFollowup } from '@/services/absence-followup';
import { missedDatesText } from '../-utils/absence-followups';

export function LogCallDialog({
    row,
    onClose,
}: {
    row: AbsenceFollowup | null;
    onClose: () => void;
}) {
    const { t } = useTranslation('absenceFollowups');
    const queryClient = useQueryClient();
    const [text, setText] = useState('');
    const [done, setDone] = useState(false);

    useEffect(() => {
        setText('');
        setDone(false);
    }, [row?.id]);

    const save = useMutation({
        mutationFn: () => saveFollowupFeedback(row!.id, { text: text.trim(), done }),
        onSuccess: () => {
            toast.success(done ? t('log.savedDone') : t('log.saved'));
            void queryClient.invalidateQueries({ queryKey: ['absence-followup-list'] });
            void queryClient.invalidateQueries({ queryKey: ['absence-followup-for-users'] });
            onClose();
        },
        onError: (error) => toast.error(serverErrorMessage(error) || t('log.failed')),
    });

    const readOnly = row?.status === 'CLOSED';
    const history = [...(row?.feedback_log ?? [])].reverse();

    return (
        <MyDialog
            open={!!row}
            onOpenChange={(open) => !open && onClose()}
            heading={t('log.title', { name: row?.learner_name || row?.mobile || '' })}
            dialogWidth="max-w-xl"
            footer={
                readOnly ? (
                    <MyButton type="button" buttonType="secondary" onClick={onClose}>
                        {t('log.close')}
                    </MyButton>
                ) : (
                    <div className="flex gap-2">
                        <MyButton type="button" buttonType="secondary" onClick={onClose}>
                            {t('log.cancel')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            disable={!text.trim() && !done}
                            onAsyncClick={async () => {
                                await save.mutateAsync().catch(() => undefined);
                            }}
                            loadingText={t('log.saving')}
                        >
                            {t('log.save')}
                        </MyButton>
                    </div>
                )
            }
        >
            {row && (
                <div className="space-y-4">
                    <div className="flex flex-wrap items-center gap-2 text-body text-neutral-700">
                        <AbsenceStageBadge stage={row.stage} missedCount={row.missed_count} />
                        {row.mobile && (
                            <a
                                href={`tel:${row.mobile}`}
                                className="inline-flex items-center gap-1 font-medium text-primary-500 hover:underline"
                            >
                                <Phone size={14} />
                                {row.mobile}
                            </a>
                        )}
                        {row.batch && (
                            <span className="text-neutral-500">
                                {row.mobile ? '· ' : ''}
                                {row.batch}
                            </span>
                        )}
                    </div>
                    <p className="text-caption text-neutral-500">
                        {t('log.missed', { dates: missedDatesText(row) })}
                    </p>

                    {readOnly ? (
                        <p className="rounded-md bg-neutral-50 p-3 text-caption text-neutral-600 ring-1 ring-neutral-200">
                            {t('log.closedNote')}
                        </p>
                    ) : (
                        <>
                            <div className="space-y-1">
                                <Label htmlFor="absence-feedback">{t('log.label')}</Label>
                                <Textarea
                                    id="absence-feedback"
                                    rows={4}
                                    value={text}
                                    onChange={(e) => setText(e.target.value)}
                                    placeholder={t('log.placeholder')}
                                />
                            </div>
                            <div className="flex items-start gap-2">
                                <Checkbox
                                    id="absence-done"
                                    checked={done}
                                    onCheckedChange={(v) => setDone(v === true)}
                                    className="mt-0.5"
                                />
                                <Label htmlFor="absence-done" className="cursor-pointer">
                                    <span className="block">{t('log.done')}</span>
                                    <span className="block text-caption font-normal text-neutral-500">
                                        {t('log.doneHint')}
                                    </span>
                                </Label>
                            </div>
                        </>
                    )}

                    <div className="space-y-2">
                        <p className="text-body font-semibold text-neutral-700">
                            {t('log.history')}
                        </p>
                        {history.length === 0 ? (
                            <p className="text-caption text-neutral-500">{t('log.noHistory')}</p>
                        ) : (
                            <ul className="max-h-60 space-y-2 overflow-y-auto">
                                {history.map((entry, i) => (
                                    <li
                                        key={`${entry.at}-${i}`}
                                        className="rounded-md bg-neutral-50 p-3 text-caption ring-1 ring-neutral-200"
                                    >
                                        <div className="flex flex-wrap items-center gap-2 text-neutral-500">
                                            <span>{formatDateTime(entry.at)}</span>
                                            {entry.by && <span>· {entry.by}</span>}
                                            {entry.stage && (
                                                <AbsenceStageBadge stage={entry.stage} />
                                            )}
                                            {entry.done && (
                                                <span className="font-semibold text-success-700">
                                                    {t('log.markedDone')}
                                                </span>
                                            )}
                                        </div>
                                        {entry.text && (
                                            <p className="mt-1 whitespace-pre-wrap text-body text-neutral-700">
                                                {entry.text}
                                            </p>
                                        )}
                                    </li>
                                ))}
                            </ul>
                        )}
                    </div>
                </div>
            )}
        </MyDialog>
    );
}
