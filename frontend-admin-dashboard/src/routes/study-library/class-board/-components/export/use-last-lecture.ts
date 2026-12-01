import { useCallback, useEffect, useState } from 'react';
import { lastLectureKey, readLastLecture } from '@/components/common/class-board/board-lectures';
import type { LastLecture } from '@/components/common/class-board/board-lectures';

/**
 * The lecture this teacher last added to, for this batch, on this device.
 * Storage may be unavailable (private mode): there is then no shortcut.
 */
export function useLastLecture(packageSessionId: string, active: boolean) {
    const [last, setLast] = useState<LastLecture | null>(null);
    useEffect(() => {
        if (!active) return;
        try {
            setLast(readLastLecture(window.localStorage.getItem(lastLectureKey(packageSessionId))));
        } catch (error) {
            setLast(null);
        }
    }, [packageSessionId, active]);
    const remember = useCallback(
        (lecture: LastLecture) => {
            setLast(lecture);
            try {
                window.localStorage.setItem(
                    lastLectureKey(packageSessionId),
                    JSON.stringify(lecture)
                );
            } catch (error) {
                // Not kept: the picker still works.
            }
        },
        [packageSessionId]
    );
    return { last, remember };
}
