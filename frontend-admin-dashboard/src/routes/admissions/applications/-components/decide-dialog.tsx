/** Confirm one decision for the people picked on the merit list. */
import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import {
    courseName,
    decide,
    refreshApplications,
    seatsLeft,
    type ApplicationIntake,
    type StaffDecision,
} from '@/components/shared/applications/applications';
import { localToday } from '@/components/shared/intakes/intakes';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';

export function DecideDialog({
    decision,
    course,
    applicationIds,
    newOffers,
    onClose,
    onDone,
}: {
    decision: StaffDecision;
    course: ApplicationIntake['programmes'][number];
    applicationIds: string[];
    /** Those of them who do not hold an offer already. */
    newOffers: number;
    onClose: () => void;
    onDone: () => void;
}) {
    const { t } = useTranslation('applications');
    const queryClient = useQueryClient();
    const offering = decision === 'OFFERED';
    const [until, setUntil] = useState('');
    const [tell, setTell] = useState(true);
    const left = seatsLeft(course);
    const { mutate: save, isPending } = useMutation({
        mutationFn: () =>
            decide({
                programme_id: course.id,
                application_ids: applicationIds,
                decision,
                offer_expires_on: offering && until ? until : null,
                tell_family: offering && tell,
            }),
        onSuccess: ({ changed, skipped }) => {
            toast.success(
                [
                    t('decide.done', { count: changed }),
                    skipped && t('decide.skipped', { count: skipped }),
                ]
                    .filter(Boolean)
                    .join(' ')
            );
            refreshApplications(queryClient);
            onDone();
            onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={t(`decide.${decision}.action`)}
            dialogWidth="w-full max-w-md"
            footer={
                <div className="flex w-full justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        disable={isPending || (!!until && until < localToday())}
                        onClick={() => save()}
                    >
                        {t('decide.confirm', { count: applicationIds.length })}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4 p-6">
                <p className="text-body text-neutral-800">
                    <span className="font-medium">{courseName(course)}</span>
                    {' · '}
                    {t('merit.chosen', { count: applicationIds.length })}
                </p>
                <p className="text-body text-neutral-600">{t(`decide.${decision}.hint`)}</p>
                {offering && (
                    <>
                        {left !== null && newOffers > left && (
                            <p className="rounded-lg bg-warning-50 p-3 text-body text-warning-700">
                                {t('decide.overSeats', { count: Math.max(left, 0) })}
                            </p>
                        )}
                        <div className="flex flex-col gap-1.5">
                            <Label htmlFor="offer-until">{t('decide.until')}</Label>
                            <MyInput
                                id="offer-until"
                                inputType="date"
                                inputPlaceholder=""
                                min={localToday()}
                                input={until}
                                onChangeFunction={(e) => setUntil(e.target.value)}
                                className="sm:w-full"
                            />
                            <p className="text-caption text-neutral-500">{t('decide.untilHint')}</p>
                        </div>
                        <div className="flex items-center gap-2">
                            <Checkbox
                                id="offer-tell"
                                checked={tell}
                                onCheckedChange={(on) => setTell(on === true)}
                            />
                            <Label htmlFor="offer-tell" className="cursor-pointer text-body">
                                {t('decide.tell')}
                            </Label>
                        </div>
                    </>
                )}
            </div>
        </MyDialog>
    );
}
