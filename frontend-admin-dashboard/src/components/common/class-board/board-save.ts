import { createDebouncedSaver } from '@/components/common/class-notes/debounced-saver';
import type { SaverState } from '@/components/common/class-notes/debounced-saver';
import { sceneSizeLevel, utf8Bytes } from './board-scene';
import type { SceneSizeLevel } from './board-scene';

/**
 * Autosave for one board, on top of the class-notes debounced saver (same
 * "a moment after the last change, retry with a growing delay, never drop the
 * latest value" behaviour) with the two things a board adds:
 *
 * - Optimistic versions. Every save says which version it started from. When
 *   the server answers "someone else saved" the saver STOPS (nothing is
 *   overwritten, nothing is retried) and reports `conflict`; the screen then
 *   asks the teacher what to do. The local scene stays on the canvas.
 * - The 4 MB limit. A scene that is too big is not sent (the server would
 *   refuse it); the saver reports `too_big` and tries again on the next change.
 *
 * The scene is built when a save actually goes out, not on every change.
 * Pure (no React, timers come from the wrapped saver) — see the tests.
 */

export type BoardSaveStatus = 'saved' | 'unsaved' | 'saving' | 'retrying' | 'conflict' | 'too_big';

export type BoardSendResult =
    | { kind: 'saved'; version: number }
    | { kind: 'conflict'; version: number }
    | { kind: 'too_big' };

export interface BoardSaverOptions {
    delayMs: number;
    initialVersion: number;
    buildScene: () => string;
    /** Rejects on a network / server failure (the saver retries); resolves otherwise. */
    send: (sceneJson: string, baseVersion: number) => Promise<BoardSendResult>;
    onStatus?: (status: BoardSaveStatus) => void;
    /** Called with the size of every scene that was about to be sent. */
    onSize?: (bytes: number, level: SceneSizeLevel) => void;
    retryMs?: number;
    maxRetryMs?: number;
}

export interface BoardSaver {
    /** The scene changed. */
    markDirty(): void;
    /** Save now. Resolves true when the server has everything. */
    flush(): Promise<boolean>;
    getStatus(): BoardSaveStatus;
    /** The version the next save starts from. */
    getVersion(): number;
    /** The version the server reported with a conflict (null when there is none). */
    getConflictVersion(): number | null;
    hasUnsaved(): boolean;
    /**
     * Stop sending (the board is about to be deleted). Nothing more goes out —
     * not from the timer, not from flush() — until resume(). Resolves once a
     * save that was already on its way has finished.
     */
    pause(): Promise<void>;
    /** Start sending again (the delete did not happen); changes made meanwhile are saved. */
    resume(): void;
    dispose(): void;
}

function statusOf(state: SaverState): BoardSaveStatus {
    if (state === 'pending') return 'unsaved';
    if (state === 'saving') return 'saving';
    if (state === 'retrying') return 'retrying';
    return 'saved';
}

export function createBoardSaver(options: BoardSaverOptions): BoardSaver {
    let version = options.initialVersion;
    let blocked: 'conflict' | 'too_big' | null = null;
    let conflictVersion: number | null = null;
    // Changes that have not reached the server because the saver is blocked.
    let held = false;
    // The board is being deleted: nothing may be sent.
    let paused = false;
    let token = 0;
    let lastStatus: BoardSaveStatus = 'saved';

    function current(): BoardSaveStatus {
        if (blocked) return blocked;
        return statusOf(inner.getState());
    }

    function emit() {
        const next = current();
        if (next === lastStatus) return;
        lastStatus = next;
        if (options.onStatus) options.onStatus(next);
    }

    const inner = createDebouncedSaver<number>({
        delayMs: options.delayMs,
        retryMs: options.retryMs,
        maxRetryMs: options.maxRetryMs,
        onStateChange: emit,
        save: function () {
            if (paused) {
                held = true;
                return Promise.resolve();
            }
            if (blocked === 'conflict') return Promise.resolve();
            const sceneJson = options.buildScene();
            const bytes = utf8Bytes(sceneJson);
            const level = sceneSizeLevel(bytes);
            if (options.onSize) options.onSize(bytes, level);
            if (level === 'over') {
                blocked = 'too_big';
                held = true;
                return Promise.resolve();
            }
            return options.send(sceneJson, version).then(function (result) {
                if (result.kind === 'saved') {
                    version = result.version;
                    blocked = null;
                    held = false;
                } else if (result.kind === 'conflict') {
                    blocked = 'conflict';
                    conflictVersion = result.version;
                    held = true;
                } else {
                    blocked = 'too_big';
                    held = true;
                }
            });
        },
    });

    return {
        markDirty: function () {
            if (paused || blocked === 'conflict') {
                held = true;
                return;
            }
            // too_big: try again — the teacher may have removed a picture.
            if (blocked === 'too_big') blocked = null;
            token += 1;
            inner.push(token);
            emit();
        },
        flush: function () {
            // Paused: there is nothing to wait for and nothing to lose.
            if (paused) return Promise.resolve(true);
            if (blocked === 'conflict') return Promise.resolve(false);
            if (blocked === 'too_big' && held) {
                blocked = null;
                token += 1;
                inner.push(token);
            }
            return inner.flush().then(function (ok) {
                emit();
                return ok && !blocked;
            });
        },
        getStatus: current,
        getVersion: function () {
            return version;
        },
        getConflictVersion: function () {
            return blocked === 'conflict' ? conflictVersion : null;
        },
        hasUnsaved: function () {
            if (paused) return false;
            return held || inner.hasUnsaved();
        },
        pause: function () {
            if (inner.hasUnsaved()) held = true;
            paused = true;
            // A pending change turns into a no-op; a save on its way is awaited.
            return inner.flush().then(
                function () {
                    return undefined;
                },
                function () {
                    return undefined;
                }
            );
        },
        resume: function () {
            if (!paused) return;
            paused = false;
            if (held && !blocked) {
                held = false;
                token += 1;
                inner.push(token);
            }
            emit();
        },
        dispose: function () {
            inner.dispose();
        },
    };
}
