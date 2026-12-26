import { createLazyFileRoute, getRouteApi, useNavigate, useRouter } from '@tanstack/react-router';
import { useCallback } from 'react';
import { TEACH_SLIDES_ROUTE } from '@/routes/dashboard/-utils/continue-teaching';
import { teachFromBoard } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/teach/teach-return';
import { useContentStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/chapter-sidebar-store';
import { ClassBoardScreen } from './-components/class-board-screen';
import type { LecturePlace } from './-components/class-board-screen';

const routeApi = getRouteApi('/study-library/class-board/');

export const Route = createLazyFileRoute('/study-library/class-board/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { packageSessionId, boardId } = routeApi.useSearch();
    const navigate = useNavigate();
    const router = useRouter();

    const openBoard = useCallback(
        (id: string, replace: boolean) => {
            void navigate({
                to: '/study-library/class-board',
                search: { packageSessionId, boardId: id },
                replace,
            });
        },
        [navigate, packageSessionId]
    );

    const goBack = useCallback(() => {
        if (window.history.length > 1) window.history.back();
        else void navigate({ to: '/study-library/courses' });
    }, [navigate]);

    const openSlide = useCallback(
        (place: LecturePlace, teach: { boardId: string } | null) => {
            // The slides page keeps showing the slide it last had open in this
            // lecture, even when the link names another one. Clear that, so the
            // slide in the link is the one that opens.
            useContentStore.getState().setActiveItem(null);
            void navigate({
                to: TEACH_SLIDES_ROUTE,
                search: {
                    ...place,
                    // The slides page starts Teach for this batch and comes back
                    // to this board when the class ends.
                    ...(teach
                        ? { teach: packageSessionId, teachFrom: teachFromBoard(teach.boardId) }
                        : {}),
                },
            });
        },
        [navigate, packageSessionId]
    );

    const openSlideInTab = useCallback(
        (place: LecturePlace) => {
            const href = router.buildLocation({ to: TEACH_SLIDES_ROUTE, search: place }).href;
            const opened = window.open(href, '_blank');
            // The new tab must not reach back into the board.
            if (opened) opened.opener = null;
            return !!opened;
        },
        [router]
    );

    return (
        <ClassBoardScreen
            packageSessionId={packageSessionId}
            boardId={boardId ?? null}
            onOpenBoard={openBoard}
            onBack={goBack}
            onOpenSlide={openSlide}
            onOpenSlideInTab={openSlideInTab}
        />
    );
}
