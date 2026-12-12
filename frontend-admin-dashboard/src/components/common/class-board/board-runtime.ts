import { sameEmbedState } from './board-scene';
import type { BoardEmbedData, BoardEmbedKind } from './board-scene';

/**
 * The live side of a board: one entry per mounted embed. The players (rendered
 * UNDER the canvas by the editor) publish where they are and how to move them;
 * the control strips (rendered ABOVE the canvas) read that and call back. The
 * two never share React state, so drawing never re-renders a player and a
 * player stepping never re-renders the canvas.
 *
 * No React here: strips subscribe with useSyncExternalStore.
 */

export interface EmbedStatus {
    kind: BoardEmbedKind;
    ready: boolean;
    failed: boolean;
    /** Deck: 1-based slide. PDF: 1-based page. Video: 0. */
    current: number;
    total: number;
    atStart: boolean;
    atEnd: boolean;
    /** Video only. */
    playing: boolean;
    time: number;
    duration: number;
    /** Question / quiz: the answer is showing. */
    revealed?: boolean;
    /** Question / quiz: there is an answer to show. */
    canReveal?: boolean;
    /** Page (html / doc): the frame can still scroll that way. */
    canScrollUp?: boolean;
    canScrollDown?: boolean;
}

export interface EmbedControls {
    /** Deck: one build step. PDF: one page. Video: a short jump. */
    step: (delta: number) => void;
    /** Video only. */
    togglePlay?: () => void;
    seek?: (seconds: number) => void;
    /** Question / quiz: show or hide the answer. */
    reveal?: (on: boolean) => void;
}

interface Entry {
    status: EmbedStatus | null;
    controls: EmbedControls | null;
    /** The reference with the position the player is at now. */
    live: BoardEmbedData | null;
    /** Lifted above the ink and taking the pointer ("Use it"). Never saved. */
    interactive: boolean;
    listeners: Array<() => void>;
}

export interface BoardRuntime {
    /** A player says where it is. `live` carries the same position as saved state. */
    publish(id: string, status: EmbedStatus, live: BoardEmbedData, persist: boolean): void;
    setControls(id: string, controls: EmbedControls | null): void;
    getStatus(id: string): EmbedStatus | null;
    getControls(id: string): EmbedControls | null;
    getLive(id: string): BoardEmbedData | null;
    subscribe(id: string, listener: () => void): () => void;
    /** Called when a position should be written into the scene (already settled, e.g. a step or a pause). */
    onPersist(listener: (id: string) => void): () => void;
    /** True when a position moved without being written yet (a playing video). */
    hasVolatile(): boolean;
    clearVolatile(): void;
    /** "Use it": the item takes the pointer itself. Transient: nothing is written to the scene. */
    setInteractive(id: string, on: boolean): void;
    isInteractive(id: string): boolean;
    /** The item being used, if any (one at a time). */
    interactiveId(): string | null;
    forget(id: string): void;
}

export function createBoardRuntime(): BoardRuntime {
    const entries: Record<string, Entry> = {};
    let persistListeners: Array<(id: string) => void> = [];
    let volatile = false;

    function entry(id: string): Entry {
        let found = entries[id];
        if (!found) {
            found = { status: null, controls: null, live: null, interactive: false, listeners: [] };
            entries[id] = found;
        }
        return found;
    }

    function notify(found: Entry) {
        found.listeners.slice().forEach((listener) => listener());
    }

    return {
        publish(id, status, live, persist) {
            const found = entry(id);
            const before = found.live;
            found.status = status;
            found.live = live;
            if (persist) persistListeners.slice().forEach((listener) => listener(id));
            // A player's first report is where it was saved: nothing to write yet.
            else if (before && !sameEmbedState(before, live)) volatile = true;
            notify(found);
        },
        setControls(id, controls) {
            const found = entry(id);
            found.controls = controls;
            if (!controls) found.status = null;
            notify(found);
        },
        getStatus(id) {
            return entries[id]?.status ?? null;
        },
        getControls(id) {
            return entries[id]?.controls ?? null;
        },
        getLive(id) {
            return entries[id]?.live ?? null;
        },
        subscribe(id, listener) {
            const found = entry(id);
            found.listeners.push(listener);
            return () => {
                found.listeners = found.listeners.filter((item) => item !== listener);
            };
        },
        onPersist(listener) {
            persistListeners.push(listener);
            return () => {
                persistListeners = persistListeners.filter((item) => item !== listener);
            };
        },
        hasVolatile() {
            return volatile;
        },
        clearVolatile() {
            volatile = false;
        },
        setInteractive(id, on) {
            // One at a time: using another item gives the first one back to the ink.
            Object.keys(entries).forEach((key) => {
                const other = entries[key];
                if (!other || key === id || !other.interactive) return;
                other.interactive = false;
                notify(other);
            });
            const found = entry(id);
            if (found.interactive === on) return;
            found.interactive = on;
            notify(found);
        },
        isInteractive(id) {
            return entries[id]?.interactive ?? false;
        },
        interactiveId() {
            return Object.keys(entries).find((key) => entries[key]?.interactive) ?? null;
        },
        forget(id) {
            delete entries[id];
        },
    };
}
