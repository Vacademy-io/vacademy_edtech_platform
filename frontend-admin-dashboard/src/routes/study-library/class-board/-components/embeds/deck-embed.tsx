import { useEffect, useMemo, useRef } from 'react';
import DeckPlayer from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/deck-player';
import type { DeckPlayerHost } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/deck-player';
import { withEmbedState } from '@/components/common/class-board/board-scene';
import type { DeckEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';

/**
 * An animated deck on the board: the normal DeckPlayer in host mode, so the
 * builds, exits and transitions are the real ones. It opens on the saved step
 * as it rests (nothing is replayed) and is moved from the board's strip.
 */
export function DeckEmbed({ id, data }: { id: string; data: DeckEmbedData }) {
    const runtime = useBoardRuntime();
    const controlsRef = useRef<{ go: (delta: number) => void } | null>(null);
    const dataRef = useRef(data);
    dataRef.current = data;

    // One host object for the life of the player (it reads these once / by ref).
    const host = useMemo<DeckPlayerHost>(
        () => ({
            initialIndex: data.state.index,
            controlsRef,
            onStep: (step) => {
                runtime.publish(
                    id,
                    {
                        kind: 'deck',
                        ready: true,
                        failed: false,
                        current: step.slideIndex + 1,
                        total: step.slideCount,
                        atStart: step.index <= 0,
                        atEnd: step.index >= step.stepCount - 1,
                        playing: false,
                        time: 0,
                        duration: 0,
                    },
                    withEmbedState(dataRef.current, { index: step.index }),
                    true
                );
            },
        }),
        // The saved step is only where the player OPENS.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [id, runtime]
    );

    useEffect(() => {
        runtime.setControls(id, { step: (delta) => controlsRef.current?.go(delta) });
        return () => runtime.setControls(id, null);
    }, [id, runtime]);

    return <DeckPlayer baseUrl={data.source.base_url} host={host} />;
}
