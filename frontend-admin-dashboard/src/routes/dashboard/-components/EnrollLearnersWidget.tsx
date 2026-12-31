import { MyButton } from '@/components/design-system/button';
import { Badge } from '@/components/ui/badge';
import { Plus, Users, UserPlus } from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { ContentTerms, RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { SectionCard } from '@/components/design-system/section-card';

interface EnrollLearnersWidgetProps {
    batchCount?: number;
    learnerCount?: number;
}

export default function EnrollLearnersWidget({
    batchCount = 0,
    learnerCount = 0,
}: EnrollLearnersWidgetProps) {
    const navigate = useNavigate();
    const { t } = useTranslation('dashboardEnrollLearnersWidget');

    const handleInviteStudents = () => {
        navigate({ to: '/manage-students/invite' });
    };

    const handleManageStudents = () => {
        navigate({ to: '/manage-students/students-list' });
    };

    const handleEnrollRequests = () => {
        navigate({ to: '/manage-students/enroll-requests' });
    };

    return (
        <SectionCard
            title={t('header.title', {
                term: getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner),
            })}
            description={t('header.description', {
                term: getTerminology(
                    RoleTerms.Learner,
                    SystemTerms.Learner
                ).toLocaleLowerCase(),
            })}
            actions={<div className="flex flex-wrap gap-2">
                    <Badge variant="secondary" className="text-xs">
                        {t('badges.learnerCount', {
                            count: learnerCount,
                            term: getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner),
                        })}
                    </Badge>
                    <Badge variant="secondary" className="text-xs">
                        {t('badges.batchCount', {
                            count: batchCount,
                            term: getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch),
                        })}
                    </Badge>
                </div>}
            className="h-full grow"
        >
                <div className="grid grid-cols-1 gap-3">
                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="primary"
                        layoutVariant="default"
                        className="w-full justify-start gap-2 text-sm"
                        onClick={handleInviteStudents}
                    >
                        <Plus size={16} />
                        {t('actions.inviteNew', {
                            term: getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner),
                        })}
                    </MyButton>

                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="secondary"
                        layoutVariant="default"
                        className="w-full justify-start gap-2 text-sm"
                        onClick={handleManageStudents}
                    >
                        <Users size={16} />
                        {t('actions.manageList', {
                            term: getTerminologyPlural(RoleTerms.Learner, SystemTerms.Learner),
                        })}
                    </MyButton>

                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="secondary"
                        layoutVariant="default"
                        className="w-full justify-start gap-2 text-sm"
                        onClick={handleEnrollRequests}
                    >
                        <UserPlus size={16} />
                        {t('actions.enrollmentRequests')}
                    </MyButton>
                </div>
            </SectionCard>
    );
}
