import { createLazyFileRoute, getRouteApi, useNavigate } from '@tanstack/react-router';
import { useCallback } from 'react';
import { ClassBoardScreen } from './-components/class-board-screen';

const routeApi = getRouteApi('/study-library/class-board/');

export const Route = createLazyFileRoute('/study-library/class-board/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { packageSessionId, boardId } = routeApi.useSearch();
    const navigate = useNavigate();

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

    return (
        <ClassBoardScreen
            packageSessionId={packageSessionId}
            boardId={boardId ?? null}
            onOpenBoard={openBoard}
            onBack={goBack}
        />
    );
}
