import { lazy, Suspense, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Wallet } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { fetchStudentFeesAccess } from '@/routes/financial-management/student-fees/-services/student-fees';

// Brings the learner's fee sheet and profile with it, so it loads on the first click.
const CoursePaymentsDialog = lazy(() => import('./course-payments-dialog'));

/**
 * Who joined this course and what they have paid, one click away beside the price.
 * Shown only to people the server lets read student fees.
 */
export const CoursePaymentsButton = ({ packageSessionIds }: { packageSessionIds: string[] }) => {
    const { t } = useTranslation('studyLibraryCourseDetailsInviteDetailsComponent');
    const instituteId = useInstituteDetailsStore((s) => s.instituteDetails?.id);
    const [isOpen, setIsOpen] = useState(false);

    // Same key as the Student Fees page, so the two share one answer.
    const access = useQuery({
        queryKey: ['student-fees-access', instituteId],
        queryFn: fetchStudentFeesAccess,
        enabled: !!instituteId && packageSessionIds.length > 0,
        staleTime: 60_000,
        retry: 1,
    });

    // No batch would mean "every batch of the institute" to the server.
    if (packageSessionIds.length === 0 || !access.data?.allowed) return null;

    return (
        <>
            <MyButton
                type="button"
                scale="small"
                buttonType="secondary"
                className="flex items-center gap-1.5"
                aria-haspopup="dialog"
                onClick={() => setIsOpen(true)}
            >
                <Wallet className="size-4 shrink-0" />
                {t('payments.button')}
            </MyButton>
            {isOpen && (
                <Suspense fallback={null}>
                    <CoursePaymentsDialog
                        packageSessionIds={packageSessionIds}
                        onClose={() => setIsOpen(false)}
                    />
                </Suspense>
            )}
        </>
    );
};
