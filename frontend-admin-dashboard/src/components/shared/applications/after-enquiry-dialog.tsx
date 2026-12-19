/**
 * Right after staff added an enquiry for an intake that takes applications: fill the application in with the
 * family at the desk, or send them the link. Leaving it for later keeps the enquiry as it is.
 */
import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { PaperPlaneTilt, PencilSimpleLine } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { StudentOnboardingProfile } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-onboarding/student-onboarding-profile';
import {
    audienceLeadKey,
    fetchAudienceLeadByResponseId,
} from '@/routes/audience-manager/list/-services/get-recent-leads';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import type { InterestChoice } from '@/components/shared/intakes/intakes';
import { ApplyLinkDialog } from './apply-link-dialog';
import { startApplication } from './applications';

export function AfterEnquiryDialog({
    instituteId,
    responseId,
    interest,
    onClose,
}: {
    instituteId: string;
    responseId: string;
    interest: InterestChoice;
    onClose: () => void;
}) {
    const { t } = useTranslation('applications');
    const [view, setView] = useState<'choose' | 'fill' | 'send'>('choose');
    const lead = useQuery({
        queryKey: audienceLeadKey(responseId),
        queryFn: () => fetchAudienceLeadByResponseId(responseId),
        retry: 2,
    });
    const userId = lead.data?.user?.id ?? lead.data?.user_id ?? '';

    const fill = useMutation({
        // Without a course there is nothing to apply for yet: they pick it on the next screen.
        mutationFn: async () => {
            if (interest.programmeIds.length === 0) return;
            await startApplication({
                intake_id: interest.intakeId,
                user_id: userId,
                programme_ids: interest.programmeIds,
            });
        },
        onSuccess: () => setView('fill'),
        onError: (error) => toast.error(serverMessage(error, t('failed'))),
    });

    if (view === 'send') {
        return <ApplyLinkDialog instituteId={instituteId} userId={userId} onClose={onClose} />;
    }
    if (view === 'fill') {
        return (
            <MyDialog
                open
                onOpenChange={(open) => !open && onClose()}
                heading={t('afterEnquiry.fill')}
                dialogWidth="w-full max-w-3xl"
            >
                <div className="p-6">
                    <StudentOnboardingProfile
                        userId={userId}
                        subjectFullName={lead.data?.user?.full_name ?? lead.data?.parent_name}
                        subjectEmail={lead.data?.user?.email ?? lead.data?.parent_email}
                        subjectMobileNumber={
                            lead.data?.user?.mobile_number ?? lead.data?.parent_mobile
                        }
                    />
                </div>
            </MyDialog>
        );
    }

    const choices = [
        { key: 'fill', Icon: PencilSimpleLine, onClick: () => fill.mutate() },
        { key: 'send', Icon: PaperPlaneTilt, onClick: () => setView('send') },
    ] as const;
    return (
        <MyDialog
            open
            onOpenChange={(open) => !open && onClose()}
            heading={t('afterEnquiry.title')}
            dialogWidth="w-full max-w-lg"
            footer={
                <div className="flex w-full justify-end">
                    <MyButton buttonType="secondary" scale="medium" onClick={onClose}>
                        {t('afterEnquiry.later')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-3 p-6">
                {lead.isError || (lead.isSuccess && !userId) ? (
                    <p className="text-body text-neutral-600">{t('afterEnquiry.notReady')}</p>
                ) : (
                    choices.map(({ key, Icon, onClick }) => (
                        <button
                            key={key}
                            type="button"
                            disabled={!userId || fill.isPending}
                            onClick={onClick}
                            className="flex items-start gap-3 rounded-lg border border-neutral-200 p-4 text-start transition-colors hover:border-primary-300 hover:bg-primary-50 disabled:opacity-60"
                        >
                            <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-primary-50 text-primary-500">
                                <Icon size={22} weight="duotone" />
                            </span>
                            <span className="min-w-0">
                                <span className="block text-body font-medium text-neutral-900">
                                    {t(`afterEnquiry.${key}`)}
                                </span>
                                <span className="block text-caption text-neutral-500">
                                    {t(`afterEnquiry.${key}Text`)}
                                </span>
                            </span>
                        </button>
                    ))
                )}
            </div>
        </MyDialog>
    );
}
