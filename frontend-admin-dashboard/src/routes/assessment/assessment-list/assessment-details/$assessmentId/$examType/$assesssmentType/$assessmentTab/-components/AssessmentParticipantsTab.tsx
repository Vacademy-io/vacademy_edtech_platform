import { DashboardLoader } from '@/components/core/dashboard-loader';
import { MyButton } from '@/components/design-system/button';
import { Separator } from '@/components/ui/separator';
import { CheckCircle, Copy, DownloadSimple } from '@phosphor-icons/react';
import QRCode from 'react-qr-code';
import { useTranslation } from 'react-i18next';
import { Route } from '..';
import { useSuspenseQuery } from '@tanstack/react-query';
import { useInstituteQuery } from '@/services/student-list-section/getInstituteDetails';
import { getAssessmentDetails } from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-services/assessment-services';
import {
    copyToClipboard,
    getAssessmentJoinLink,
    handleDownloadQRCode,
    transformBatchDataEdit,
} from '@/routes/assessment/create-assessment/$assessmentId/$examtype/-utils/helper';
import { getBatchDetails } from '../-utils/helper';
import { AssessmentParticipantsList } from './AssessmentParticipantsList';
import { AssessmentParticipantsIndividualList } from './AssessmentParticipantsIndividualList';
import { actionName } from '@/lib/action-names';

const AssessmentParticipantsTab = () => {
    const { t } = useTranslation('assessmentParticipantsTab');
    const { assessmentId, examType, assesssmentType } = Route.useParams();
    const { data: instituteDetails } = useSuspenseQuery(useInstituteQuery());
    const { batches_for_sessions } = instituteDetails || {};
    const transformedBatches = transformBatchDataEdit(batches_for_sessions || []);
    const { data: assessmentDetails, isLoading } = useSuspenseQuery(
        getAssessmentDetails({
            assessmentId: assessmentId,
            instituteId: instituteDetails?.id,
            type: examType,
        })
    );

    // pre_user_registrations is every registration, open-link ones included, so it labelled an
    // external learner "Internal" and that list then came up empty. open_user_registrations
    // (older backends do not send it: treated as 0, the old behaviour) splits it. Counts only:
    // the lists load when a dialog opens, since the registrations call is heavy on big tests.
    const totalRegistrations = assessmentDetails[2]?.saved_data?.pre_user_registrations ?? 0;
    const externalCount = Math.min(
        assessmentDetails[2]?.saved_data?.open_user_registrations ?? 0,
        totalRegistrations
    );
    const internalCount = totalRegistrations - externalCount;

    const assignedBatchDetails = getBatchDetails(
        transformedBatches,
        assessmentDetails[2]?.saved_data.pre_batch_registrations
    );

    const joinLink = getAssessmentJoinLink(
        instituteDetails?.learner_portal_base_url,
        assessmentDetails[0]?.saved_data.assessment_url
    );
    // The link and QR render for every assessment, but the backend only honours
    // them on a PUBLIC one — so a private assessment used to hand the admin a
    // perfectly copyable link that sends learners to /login. Say so here rather
    // than hiding it, since the link is still what it will be once made public.
    const isPrivateAssessment = assesssmentType === 'PRIVATE';

    if (isLoading) return <DashboardLoader />;
    return (
        <>
            <div className="mt-4 flex flex-col gap-8">
                <div className="flex flex-col gap-2">
                    <h2 className="font-semibold">{t('header.title')}</h2>
                    <div className="flex flex-col gap-4">
                        {internalCount > 0 && (
                            <div className="flex items-center justify-between rounded-md border border-primary-200 bg-primary-50 px-4 py-2">
                                <p className="text-sm">
                                    {t('internalParticipants.count', { count: internalCount })}
                                </p>
                                <AssessmentParticipantsIndividualList type="internal" />
                            </div>
                        )}
                        {externalCount > 0 && (
                            <div className="flex items-center justify-between rounded-md border border-primary-200 bg-primary-50 px-4 py-2">
                                <p className="text-sm">
                                    {t('externalParticipants.count', { count: externalCount })}
                                </p>
                                <AssessmentParticipantsIndividualList type="external" />
                            </div>
                        )}
                        {assignedBatchDetails?.map((batch, index) => (
                            <div
                                key={index}
                                className="flex items-center justify-between rounded-md border border-primary-200 bg-primary-50 px-4 py-2"
                            >
                                <p className="text-sm">{batch.name}</p>
                                <AssessmentParticipantsList batchId={batch.id} />
                            </div>
                        ))}
                        {totalRegistrations === 0 && (assignedBatchDetails?.length ?? 0) === 0 && (
                            <p className="py-3 text-sm text-neutral-500">
                                {t('empty')}
                            </p>
                        )}
                    </div>
                </div>
                <Separator />
                <div className="flex items-start justify-start gap-10">
                    <div className="flex flex-col gap-2">
                        <h2 className="text-sm font-semibold">{t('joinLink.title')}</h2>
                        <div className="flex items-center gap-8">
                            <div className="flex items-center gap-4">
                                <span className="rounded-md border px-3 py-2 text-sm">
                                    {joinLink}
                                </span>
                                <MyButton title={actionName('copy')}
                                    type="button"
                                    scale="small"
                                    buttonType="secondary"
                                    className="h-9 min-w-10"
                                    onClick={() => copyToClipboard(joinLink)}
                                >
                                    <Copy size={32} />
                                </MyButton>
                            </div>
                        </div>
                        {isPrivateAssessment && (
                            <p className="max-w-sm text-xs text-warning-600">
                                {t('joinLink.privateWarning')}
                            </p>
                        )}
                    </div>
                    <div className="flex flex-col justify-start gap-2">
                        <h2 className="text-sm font-semibold">{t('qrCode.title')}</h2>
                        <div className="flex items-center gap-8">
                            <div className="flex items-start gap-4">
                                <QRCode
                                    value={joinLink}
                                    className="size-16"
                                    id={`qr-code-svg-participants`}
                                />
                                <MyButton title={actionName('download')}
                                    type="button"
                                    scale="small"
                                    buttonType="secondary"
                                    className="h-9 min-w-10"
                                    onClick={() => handleDownloadQRCode('qr-code-svg-participants')}
                                >
                                    <DownloadSimple size={32} />
                                </MyButton>
                            </div>
                        </div>
                    </div>
                </div>
                <Separator />
                {/* will be added later
                {assessmentDetails[2]?.saved_data?.notifications?.participant_show_leaderboard && (
                    <div className="flex w-1/2 items-center justify-between">
                        <p className="text-sm font-semibold">Show Leaderboard to Participants</p>
                        <CheckCircle size={22} weight="fill" className="text-success-600" />
                    </div>
                )} */}
                <div className="flex w-full items-start gap-16">
                    {/* Participants Data */}
                    <div className="flex w-1/2 flex-col gap-6">
                        <p className="font-semibold">{t('notifications.title')}</p>
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.participant_when_assessment_created && (
                            <div className="flex items-center justify-between">
                                <p className="text-sm">{t('notifications.whenCreated')}</p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        )}
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.participant_before_assessment_goes_live ? (
                            <div className="flex items-center justify-between">
                                <p className="flex items-center gap-6">
                                    <p className="text-sm">{t('notifications.beforeLive')}</p>
                                    <p className="text-sm">
                                        {t('notifications.minutesBeforeLive', {
                                            count:
                                                assessmentDetails[2]?.saved_data?.notifications
                                                    ?.participant_before_assessment_goes_live,
                                        })}
                                    </p>
                                </p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        ) : null}
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.participant_when_assessment_live && (
                            <div className="flex items-center justify-between">
                                <p className="text-sm">{t('notifications.whenLive')}</p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        )}
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.participant_when_assessment_report_generated && (
                            <div className="flex items-center justify-between">
                                <p className="text-sm">
                                    {t('notifications.whenReportsGenerated')}
                                </p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        )}
                    </div>
                    {/* Parents Data, this will be added later
                    <div className="flex w-1/2 flex-col gap-6">
                        <p className="font-semibold">Notify Parents via Email:</p>
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.parent_when_assessment_created && (
                            <div className="flex items-center justify-between">
                                <p className="text-sm">When Assessment is created:</p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        )}
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.parent_before_assessment_goes_live ? (
                            <div className="flex items-center justify-between">
                                <p className="flex items-center gap-6">
                                    <p className="text-sm">Before Assessment goes live:</p>
                                    <p className="text-sm">
                                        {
                                            assessmentDetails[2]?.saved_data?.notifications
                                                ?.parent_before_assessment_goes_live
                                        }{" "}
                                        Min
                                    </p>
                                </p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        ) : null}
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.parent_when_assessment_live && (
                            <div className="flex items-center justify-between">
                                <p className="text-sm">When Assessment goes live:</p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        )}
                        <div className="flex items-center justify-between">
                            <p className="text-sm">When students appears for the Assessment:</p>
                            <CheckCircle size={22} weight="fill" className="text-success-600" />
                        </div>
                        <div className="flex items-center justify-between">
                            <p className="text-sm">When students finishes the Assessment:</p>
                            <CheckCircle size={22} weight="fill" className="text-success-600" />
                        </div>
                        {assessmentDetails[2]?.saved_data?.notifications
                            ?.parent_when_assessment_report_generated && (
                            <div className="flex items-center justify-between">
                                <p className="text-sm">When assessment reports are generated:</p>
                                <CheckCircle size={22} weight="fill" className="text-success-600" />
                            </div>
                        )}
                    </div> */}
                </div>
            </div>
        </>
    );
};

export default AssessmentParticipantsTab;
