import { useCallback, useEffect, useRef, useState } from 'react';
import { createDebouncedSaver } from '@/components/common/class-notes/debounced-saver';
import type { DebouncedSaver, SaverState } from '@/components/common/class-notes/debounced-saver';
import {
    buildInkPages,
    serializeStrokesWithinLimit,
} from '@/components/common/class-notes/ink-model';
import type { InkStroke } from '@/components/common/class-notes/ink-model';
import { saveClassInk, saveClassSittingProgress } from '@/services/class-notes';
import type { StartedSitting } from '@/services/class-notes';

/** How long after the last stroke a slide's ink is saved. */
export const INK_SAVE_DELAY_MS = 1500;
/** How long after the last step change the position is saved. */
export const PROGRESS_SAVE_DELAY_MS = 800;
const UNDO_LIMIT = 60;

export type TeachSaveStatus = 'saved' | 'saving' | 'offline';

interface Position {
    position_index: number;
    position_slide: number;
}

type InkPages = { [slide: number]: InkStroke[] };

/** Worst state wins: anything retrying → offline; anything queued → saving. */
export function summarizeSaveStates(states: SaverState[]): TeachSaveStatus {
    let saving = false;
    for (const state of states) {
        if (state === 'retrying') return 'offline';
        if (state === 'pending' || state === 'saving') saving = true;
    }
    return saving ? 'saving' : 'saved';
}

/**
 * Keeps one sitting in sync with the server: per-slide ink (debounced after the
 * last stroke) and the class position (debounced after the last step change).
 * Strokes live in React state the whole time, so a failed save never removes
 * anything from the screen — it is retried until it goes through.
 */
export function useTeachSync(started: StartedSitting) {
    const recordId = started.id;
    const sittingId = started.sitting_id;

    const [inkPages, setInkPages] = useState<InkPages>(() => buildInkPages(started.ink));
    const inkRef = useRef<InkPages>(inkPages);
    const history = useRef<{ [slide: number]: InkStroke[][] }>({});
    const [, setHistoryVersion] = useState(0);
    const [status, setStatus] = useState<TeachSaveStatus>('saved');

    const inkSavers = useRef<{ [slide: number]: DebouncedSaver<InkStroke[]> }>({});
    const progressSaver = useRef<DebouncedSaver<Position> | null>(null);
    const states = useRef<{ [key: string]: SaverState }>({});
    const lastPosition = useRef<Position>({
        position_index: started.position_index,
        position_slide: started.position_slide,
    });
    const alive = useRef(true);

    const onSaverState = useCallback((key: string, state: SaverState) => {
        states.current[key] = state;
        if (!alive.current) return;
        setStatus(summarizeSaveStates(Object.keys(states.current).map((k) => states.current[k]!)));
    }, []);

    const getInkSaver = useCallback(
        (slide: number) => {
            let saver = inkSavers.current[slide];
            if (!saver) {
                saver = createDebouncedSaver<InkStroke[]>({
                    delayMs: INK_SAVE_DELAY_MS,
                    save: (strokes) =>
                        saveClassInk(recordId, slide, serializeStrokesWithinLimit(strokes).json),
                    onStateChange: (state) => onSaverState(`ink-${slide}`, state),
                });
                inkSavers.current[slide] = saver;
            }
            return saver;
        },
        [recordId, onSaverState]
    );

    const getProgressSaver = useCallback(() => {
        if (!progressSaver.current) {
            progressSaver.current = createDebouncedSaver<Position>({
                delayMs: PROGRESS_SAVE_DELAY_MS,
                save: (position) => saveClassSittingProgress(sittingId, position),
                onStateChange: (state) => onSaverState('progress', state),
            });
        }
        return progressSaver.current;
    }, [sittingId, onSaverState]);

    const writeInk = useCallback(
        (slide: number, next: InkStroke[]) => {
            const pages = { ...inkRef.current, [slide]: next };
            inkRef.current = pages;
            setInkPages(pages);
            getInkSaver(slide).push(next);
        },
        [getInkSaver]
    );

    /** A stroke was added or erased on a slide. */
    const setSlideInk = useCallback(
        (slide: number, next: InkStroke[]) => {
            const previous = inkRef.current[slide] ?? [];
            if (previous === next) return;
            const stack = history.current[slide] ?? [];
            stack.push(previous);
            if (stack.length > UNDO_LIMIT) stack.shift();
            history.current[slide] = stack;
            setHistoryVersion((v) => v + 1);
            writeInk(slide, next);
        },
        [writeInk]
    );

    const undo = useCallback(
        (slide: number) => {
            const previous = history.current[slide]?.pop();
            if (!previous) return;
            setHistoryVersion((v) => v + 1);
            writeInk(slide, previous);
        },
        [writeInk]
    );

    const canUndo = (slide: number) => (history.current[slide]?.length ?? 0) > 0;

    const clearSlide = useCallback(
        (slide: number) => {
            if ((inkRef.current[slide]?.length ?? 0) > 0) setSlideInk(slide, []);
        },
        [setSlideInk]
    );

    /** Save one slide's ink now (called before leaving that slide). */
    const flushSlide = useCallback((slide: number) => {
        const saver = inkSavers.current[slide];
        if (saver && saver.hasUnsaved()) void saver.flush();
    }, []);

    /** The class moved to another step. `force` re-sends an unchanged position. */
    const reportPosition = useCallback(
        (index: number, slide: number, force = false) => {
            const last = lastPosition.current;
            if (!force && last.position_index === index && last.position_slide === slide) return;
            const next = { position_index: index, position_slide: slide };
            lastPosition.current = next;
            getProgressSaver().push(next);
        },
        [getProgressSaver]
    );

    /** Save everything now. Resolves true when nothing is left unsaved. */
    const flushAll = useCallback((): Promise<boolean> => {
        const jobs: Promise<boolean>[] = [];
        Object.keys(inkSavers.current).forEach((key) => {
            const saver = inkSavers.current[Number(key)];
            if (saver && saver.hasUnsaved()) jobs.push(saver.flush());
        });
        if (progressSaver.current && progressSaver.current.hasUnsaved()) {
            jobs.push(progressSaver.current.flush());
        }
        return Promise.all(jobs).then((results) => results.every(Boolean));
    }, []);

    // Flush when the tab is hidden or closing, and retry as soon as we are back online.
    useEffect(() => {
        const onVisibility = () => {
            if (document.visibilityState === 'hidden') void flushAll();
        };
        const onPageHide = () => void flushAll();
        const onOnline = () => void flushAll();
        document.addEventListener('visibilitychange', onVisibility);
        window.addEventListener('pagehide', onPageHide);
        window.addEventListener('online', onOnline);
        return () => {
            document.removeEventListener('visibilitychange', onVisibility);
            window.removeEventListener('pagehide', onPageHide);
            window.removeEventListener('online', onOnline);
        };
    }, [flushAll]);

    // Leaving Teach any other way (route change, parent unmount): one last save,
    // then stop the timers. Savers are re-created lazily, so this is also safe
    // under React StrictMode's mount → unmount → mount.
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
            const inks = inkSavers.current;
            const progress = progressSaver.current;
            inkSavers.current = {};
            progressSaver.current = null;
            states.current = {};
            const all: DebouncedSaver<unknown>[] = Object.keys(inks).map(
                (key) => inks[Number(key)] as DebouncedSaver<unknown>
            );
            if (progress) all.push(progress as DebouncedSaver<unknown>);
            all.forEach((saver) => {
                if (saver.hasUnsaved()) {
                    void saver.flush().then(
                        () => saver.dispose(),
                        () => saver.dispose()
                    );
                } else {
                    saver.dispose();
                }
            });
        };
    }, []);

    return {
        inkPages,
        setSlideInk,
        undo,
        canUndo,
        clearSlide,
        flushSlide,
        reportPosition,
        flushAll,
        status,
    };
}
