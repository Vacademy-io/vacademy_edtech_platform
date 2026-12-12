// utils/study-library/getCourseSubjects.ts
import { useStudyLibraryStore, SubjectType } from '@/stores/study-library/use-study-library-store';
import { getActiveBatch } from '@/stores/study-library/active-batch';

export const getCourseSubjects = (
    courseId: string,
    sessionId: string,
    levelId: string,
    /** The batch shown. Defaults to the batch picked on the course page for this session + level. */
    packageSessionId?: string
): SubjectType[] => {
    const studyLibraryData = useStudyLibraryStore.getState().studyLibraryData;

    if (!studyLibraryData) {
        return [];
    }

    const course = studyLibraryData.find((courseData) => courseData.course.id === courseId);

    if (!course) {
        return [];
    }

    // A session + level can have several batches; course-init lists each batch's own subjects.
    // Only used when this batch is one of this session + level's batches.
    const batchId = packageSessionId || getActiveBatch(courseId, sessionId, levelId);
    const ownSubjects = batchId ? course.subjects_by_package_session?.[batchId] : undefined;
    if (
        ownSubjects &&
        course.package_sessions?.some(
            (ps) => ps.id === batchId && ps.session.id === sessionId && ps.level.id === levelId
        )
    ) {
        return ownSubjects;
    }

    const session = course.sessions.find((session) => session.session_dto.id === sessionId);

    if (!session) {
        return [];
    }

    const level = session.level_with_details.find((level) => level.id === levelId);

    if (!level) {
        return [];
    }

    return level.subjects;
};
