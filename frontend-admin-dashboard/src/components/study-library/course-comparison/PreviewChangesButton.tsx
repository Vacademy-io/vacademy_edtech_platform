import React, { useState } from 'react';
import { MyButton } from '@/components/design-system/button';
import { CourseComparisonModal } from './CourseComparisonModal';

interface PreviewChangesButtonProps {
    currentCourseId: string;
    originalCourseId: string | null;
    subjectId: string;
    packageSessionId?: string;
    chapterId?: string;
    disabled?: boolean;
    className?: string;
}

export const PreviewChangesButton: React.FC<PreviewChangesButtonProps> = ({
    currentCourseId,
    originalCourseId,
    subjectId,
    packageSessionId,
    chapterId,
    disabled = false,
    className = '',
}) => {
    const [isModalOpen, setIsModalOpen] = useState(false);



    const handleClick = () => {
        setIsModalOpen(true);
    };

    return (
        <>
            <MyButton
                buttonType="secondary"
                onClick={handleClick}
                disabled={disabled}
                className={className}
            >
                {originalCourseId ? 'Preview changes' : 'View content'}
            </MyButton>

            <CourseComparisonModal
                isOpen={isModalOpen}
                onClose={() => setIsModalOpen(false)}
                currentCourseId={currentCourseId}
                originalCourseId={originalCourseId}
                subjectId={subjectId}
                defaultPackageSessionId={packageSessionId}
                chapterId={chapterId}
            />
        </>
    );
};
