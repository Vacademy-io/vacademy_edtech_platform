import { createFileRoute } from '@tanstack/react-router';

interface ChapterSearchParams {
    courseId: string;
    levelId: string;
    subjectId: string;
    moduleId: string;
    chapterId: string;
    slideId: string;
    sessionId: string;
    timestamp?: number;
    currentPage?: number;
    quickAdd?: boolean;
    openDoubt?: boolean;
    /** Batch (package session) to start Teach for as soon as the slide opens. */
    teach?: string;
    /** Set by the dashboard's "Continue teaching" card: go back there when the class ends. */
    teachFrom?: string;
}

// Route definition only - component is lazy loaded from index.lazy.tsx
export const Route = createFileRoute(
    '/study-library/courses/course-details/subjects/modules/chapters/slides/'
)({
    validateSearch: (search: Record<string, unknown>): ChapterSearchParams => {
        return {
            courseId: search.courseId as string,
            levelId: search.levelId as string,
            subjectId: search.subjectId as string,
            moduleId: search.moduleId as string,
            chapterId: search.chapterId as string,
            slideId: search.slideId as string,
            sessionId: search.sessionId as string,
            ...(typeof search.timestamp === 'number' && { timestamp: search.timestamp }),
            ...(typeof search.currentPage === 'number' && { currentPage: search.currentPage }),
            ...(typeof search.quickAdd === 'boolean' && { quickAdd: search.quickAdd }),
            ...(typeof search.openDoubt === 'boolean' && { openDoubt: search.openDoubt }),
            ...(typeof search.teach === 'string' && search.teach && { teach: search.teach }),
            ...(typeof search.teachFrom === 'string' &&
                search.teachFrom && { teachFrom: search.teachFrom }),
        };
    },
});
