import React, { useState } from 'react';
import { MyButton } from '@/components/design-system/button';
import { useMutation } from '@tanstack/react-query';
import {
    isCourseApprovalRequired,
    publishCourse,
    submitForReview,
} from '@/routes/study-library/courses/-services/approval-services';
import { toast } from 'sonner';
import { useNavigate } from '@tanstack/react-router';
import { ChangesPreviewModal } from './ChangesPreviewModal';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

interface SendForApprovalButtonProps {
    courseId: string;
    hasChanges: boolean;
    disabled?: boolean;
}

export function SendForApprovalButton({
    courseId,
    hasChanges,
    disabled = false,
}: SendForApprovalButtonProps) {
    const [showPreview, setShowPreview] = useState(false);
    const navigate = useNavigate();
    // Role toggle: off (default) publishes the draft directly; on routes it
    // through Submit for Review -> admin approval.
    const requireApproval = isCourseApprovalRequired();
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);

    // Submit for review / direct publish mutation
    const submitMutation = useMutation({
        mutationFn: (courseId: string) =>
            requireApproval ? submitForReview(courseId) : publishCourse(courseId),
        onSuccess: () => {
            toast.success(
                requireApproval
                    ? `${courseTerm} submitted for review`
                    : `${courseTerm} published`
            );
            // Land on the tab where the course now shows up
            navigate({
                to: '/study-library/courses',
                search: { selectedTab: requireApproval ? 'CourseInReview' : 'AuthoredCourses' },
            });
        },
        onError: (error: Error) => {
            toast.error(
                error.message ||
                    (requireApproval
                        ? `Failed to submit ${courseTerm.toLocaleLowerCase()} for review`
                        : `Failed to publish ${courseTerm.toLocaleLowerCase()}`)
            );
        },
    });

    const handlePreviewChanges = () => {
        setShowPreview(true);
    };

    const handleSubmitForApproval = () => {
        submitMutation.mutate(courseId);
    };

    if (!hasChanges) {
        return null;
    }

    return (
        <>
            <div data-assistant-fab="avoid" className="pointer-events-auto fixed bottom-[calc(1.5rem+env(safe-area-inset-bottom))] right-[calc(1.5rem+env(safe-area-inset-right))] z-[80]">
                <div className="flex flex-col gap-2 rounded-xl border border-neutral-200 bg-white p-2 shadow-lg">
                    {/* Preview Changes Button */}
                    <MyButton
                        buttonType="secondary"
                        onClick={handlePreviewChanges}
                        disabled={disabled || submitMutation.isPending}
                    >
                        Preview changes
                    </MyButton>

                    {/* Send for Approval Button */}
                    <MyButton
                        buttonType="primary"
                        onClick={handleSubmitForApproval}
                        disabled={disabled || submitMutation.isPending}
                    >
                        {submitMutation.isPending
                            ? requireApproval
                                ? 'Sending…'
                                : 'Publishing…'
                            : requireApproval
                              ? 'Send for approval'
                              : 'Publish'}
                    </MyButton>
                </div>
            </div>

            {/* Changes Preview Modal */}
            <ChangesPreviewModal
                isOpen={showPreview}
                onClose={() => setShowPreview(false)}
                courseId={courseId}
                onSubmitForApproval={handleSubmitForApproval}
                isSubmitting={submitMutation.isPending}
                requireApproval={requireApproval}
            />
        </>
    );
}
