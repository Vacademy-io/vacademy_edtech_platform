import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createBoardSaver } from '../board-save';
import type { BoardSaveStatus, BoardSendResult } from '../board-save';
import { BOARD_SCENE_MAX_BYTES } from '../board-scene';

describe('board saver', () => {
    beforeEach(() => {
        vi.useFakeTimers();
    });
    afterEach(() => {
        vi.useRealTimers();
    });

    function setup(answers: Array<BoardSendResult | Error>, scene: () => string = () => '{"v":1}') {
        const sent: Array<{ scene: string; base: number }> = [];
        const statuses: BoardSaveStatus[] = [];
        const sizes: string[] = [];
        const saver = createBoardSaver({
            delayMs: 2000,
            retryMs: 3000,
            initialVersion: 4,
            buildScene: scene,
            send: (sceneJson, baseVersion) => {
                sent.push({ scene: sceneJson, base: baseVersion });
                const answer = answers.shift();
                if (!answer) return Promise.reject(new Error('no answer queued'));
                return answer instanceof Error ? Promise.reject(answer) : Promise.resolve(answer);
            },
            onStatus: (status) => statuses.push(status),
            onSize: (_bytes, level) => sizes.push(level),
        });
        return { saver, sent, statuses, sizes };
    }

    it('saves 2 s after the last change, from the version it has', async () => {
        const { saver, sent, statuses } = setup([{ kind: 'saved', version: 5 }]);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(1500);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(1999);
        expect(sent).toHaveLength(0);
        await vi.advanceTimersByTimeAsync(1);
        expect(sent).toEqual([{ scene: '{"v":1}', base: 4 }]);
        expect(saver.getVersion()).toBe(5);
        expect(saver.getStatus()).toBe('saved');
        expect(saver.hasUnsaved()).toBe(false);
        expect(statuses).toEqual(['unsaved', 'saving', 'saved']);
    });

    it('sends the next save from the version the server returned', async () => {
        const { saver, sent } = setup([
            { kind: 'saved', version: 5 },
            { kind: 'saved', version: 6 },
        ]);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(sent.map((s) => s.base)).toEqual([4, 5]);
        expect(saver.getVersion()).toBe(6);
    });

    it('builds the scene when the save goes out, not when it was marked', async () => {
        let scene = 'first';
        const { saver, sent } = setup([{ kind: 'saved', version: 5 }], () => scene);
        saver.markDirty();
        scene = 'latest';
        await vi.advanceTimersByTimeAsync(2000);
        expect(sent[0]?.scene).toBe('latest');
    });

    it('keeps the work and retries with a growing delay after a failed save', async () => {
        const { saver, sent, statuses } = setup([
            new Error('offline'),
            new Error('offline'),
            { kind: 'saved', version: 5 },
        ]);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(saver.getStatus()).toBe('retrying');
        expect(saver.hasUnsaved()).toBe(true);
        await vi.advanceTimersByTimeAsync(3000);
        expect(sent).toHaveLength(2);
        expect(saver.getStatus()).toBe('retrying');
        await vi.advanceTimersByTimeAsync(5999);
        expect(sent).toHaveLength(2);
        await vi.advanceTimersByTimeAsync(1);
        expect(sent).toHaveLength(3);
        expect(sent.every((s) => s.base === 4)).toBe(true);
        expect(saver.getStatus()).toBe('saved');
        expect(saver.hasUnsaved()).toBe(false);
        expect(statuses).toContain('retrying');
    });

    it('stops on a conflict: nothing is overwritten, nothing is retried, nothing is lost', async () => {
        const { saver, sent } = setup([{ kind: 'conflict', version: 9 }]);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(saver.getStatus()).toBe('conflict');
        expect(saver.getConflictVersion()).toBe(9);
        // The base version is NOT moved to the server's: a retry would overwrite.
        expect(saver.getVersion()).toBe(4);
        expect(saver.hasUnsaved()).toBe(true);

        saver.markDirty();
        await vi.advanceTimersByTimeAsync(60000);
        expect(sent).toHaveLength(1);
        expect(await saver.flush()).toBe(false);
        expect(sent).toHaveLength(1);
        expect(saver.getStatus()).toBe('conflict');
    });

    it('flush saves at once and reports whether everything is on the server', async () => {
        const { saver, sent } = setup([{ kind: 'saved', version: 5 }, new Error('offline')]);
        saver.markDirty();
        await expect(saver.flush()).resolves.toBe(true);
        expect(sent).toHaveLength(1);
        saver.markDirty();
        await expect(saver.flush()).resolves.toBe(false);
        expect(saver.hasUnsaved()).toBe(true);
        // Nothing to save → true without a request.
        const idle = setup([]);
        await expect(idle.saver.flush()).resolves.toBe(true);
        expect(idle.sent).toHaveLength(0);
    });

    it('does not send a scene over the limit, and tries again once it shrinks', async () => {
        let scene = 'x'.repeat(BOARD_SCENE_MAX_BYTES + 1);
        const { saver, sent, sizes } = setup([{ kind: 'saved', version: 5 }], () => scene);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(sent).toHaveLength(0);
        expect(saver.getStatus()).toBe('too_big');
        expect(saver.hasUnsaved()).toBe(true);
        expect(sizes).toEqual(['over']);

        scene = '{"v":1}';
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(sent).toHaveLength(1);
        expect(saver.getStatus()).toBe('saved');
        expect(saver.hasUnsaved()).toBe(false);
        expect(sizes).toEqual(['over', 'ok']);
    });

    it('treats a server "too big" answer the same way', async () => {
        const { saver } = setup([{ kind: 'too_big' }]);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(saver.getStatus()).toBe('too_big');
        expect(saver.hasUnsaved()).toBe(true);
    });

    it('reports a scene that is close to the limit', async () => {
        const scene = 'x'.repeat(Math.floor(BOARD_SCENE_MAX_BYTES * 0.9));
        const { saver, sizes, sent } = setup([{ kind: 'saved', version: 5 }], () => scene);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(sizes).toEqual(['near']);
        expect(sent).toHaveLength(1);
    });

    it('paused (the board is being deleted): nothing is sent by the timer or by flush', async () => {
        const { saver, sent } = setup([{ kind: 'saved', version: 5 }]);
        saver.markDirty();
        await saver.pause();
        expect(sent).toHaveLength(0);
        expect(saver.hasUnsaved()).toBe(false);
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(60000);
        await expect(saver.flush()).resolves.toBe(true);
        expect(sent).toHaveLength(0);
    });

    it('pause waits for a save that is already on its way', async () => {
        let release: (result: BoardSendResult) => void = () => undefined;
        const sent: number[] = [];
        const saver = createBoardSaver({
            delayMs: 2000,
            initialVersion: 1,
            buildScene: () => '{}',
            send: (_scene, base) => {
                sent.push(base);
                return new Promise<BoardSendResult>((resolve) => {
                    release = resolve;
                });
            },
        });
        saver.markDirty();
        await vi.advanceTimersByTimeAsync(2000);
        expect(sent).toEqual([1]);
        let settled = false;
        const paused = saver.pause().then(() => {
            settled = true;
        });
        await vi.advanceTimersByTimeAsync(0);
        expect(settled).toBe(false);
        release({ kind: 'saved', version: 2 });
        await paused;
        expect(settled).toBe(true);
        expect(sent).toEqual([1]);
    });

    it('resume (the delete did not happen) saves what changed meanwhile', async () => {
        const { saver, sent } = setup([{ kind: 'saved', version: 5 }]);
        await saver.pause();
        saver.markDirty();
        saver.resume();
        expect(saver.hasUnsaved()).toBe(true);
        await vi.advanceTimersByTimeAsync(2000);
        expect(sent).toEqual([{ scene: '{"v":1}', base: 4 }]);
        expect(saver.hasUnsaved()).toBe(false);
    });
});
