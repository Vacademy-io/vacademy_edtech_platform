import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createDebouncedSaver } from '../debounced-saver';
import type { SaverState } from '../debounced-saver';

describe('createDebouncedSaver', () => {
    beforeEach(() => {
        vi.useFakeTimers();
    });
    afterEach(() => {
        vi.useRealTimers();
    });

    it('saves once, with the latest value, after the quiet period', async () => {
        const save = vi.fn().mockResolvedValue(undefined);
        const saver = createDebouncedSaver<number>({ delayMs: 800, save });
        saver.push(1);
        await vi.advanceTimersByTimeAsync(500);
        saver.push(2);
        await vi.advanceTimersByTimeAsync(500);
        saver.push(3);
        expect(save).not.toHaveBeenCalled();
        await vi.advanceTimersByTimeAsync(799);
        expect(save).not.toHaveBeenCalled();
        await vi.advanceTimersByTimeAsync(1);
        expect(save).toHaveBeenCalledTimes(1);
        expect(save).toHaveBeenCalledWith(3);
        expect(saver.hasUnsaved()).toBe(false);
        expect(saver.getState()).toBe('idle');
    });

    it('flush saves immediately and cancels the timer', async () => {
        const save = vi.fn().mockResolvedValue(undefined);
        const saver = createDebouncedSaver<string>({ delayMs: 1500, save });
        saver.push('a');
        await expect(saver.flush()).resolves.toBe(true);
        expect(save).toHaveBeenCalledTimes(1);
        await vi.advanceTimersByTimeAsync(5000);
        expect(save).toHaveBeenCalledTimes(1);
    });

    it('flush with nothing pending does not call save', async () => {
        const save = vi.fn().mockResolvedValue(undefined);
        const saver = createDebouncedSaver<string>({ delayMs: 1500, save });
        await expect(saver.flush()).resolves.toBe(true);
        expect(save).not.toHaveBeenCalled();
    });

    it('keeps the value after a failed save and retries until it goes through', async () => {
        const save = vi
            .fn()
            .mockRejectedValueOnce(new Error('offline'))
            .mockRejectedValueOnce(new Error('offline'))
            .mockResolvedValue(undefined);
        const states: SaverState[] = [];
        const saver = createDebouncedSaver<number>({
            delayMs: 100,
            retryMs: 1000,
            save,
            onStateChange: (s) => states.push(s),
        });
        saver.push(7);
        await vi.advanceTimersByTimeAsync(100);
        expect(save).toHaveBeenCalledTimes(1);
        expect(saver.hasUnsaved()).toBe(true);
        expect(saver.getState()).toBe('retrying');
        await vi.advanceTimersByTimeAsync(1000); // first retry
        expect(save).toHaveBeenCalledTimes(2);
        await vi.advanceTimersByTimeAsync(1999); // second retry waits twice as long
        expect(save).toHaveBeenCalledTimes(2);
        await vi.advanceTimersByTimeAsync(1);
        expect(save).toHaveBeenCalledTimes(3);
        expect(save).toHaveBeenLastCalledWith(7);
        expect(saver.hasUnsaved()).toBe(false);
        expect(states).toEqual([
            'pending',
            'saving',
            'retrying',
            'saving',
            'retrying',
            'saving',
            'idle',
        ]);
    });

    it('a newer value pushed after a failure replaces the failed one', async () => {
        const save = vi
            .fn()
            .mockRejectedValueOnce(new Error('offline'))
            .mockResolvedValue(undefined);
        const saver = createDebouncedSaver<number>({ delayMs: 100, retryMs: 60000, save });
        saver.push(1);
        await vi.advanceTimersByTimeAsync(100);
        saver.push(2);
        await vi.advanceTimersByTimeAsync(100);
        expect(save).toHaveBeenCalledTimes(2);
        expect(save).toHaveBeenLastCalledWith(2);
        expect(saver.hasUnsaved()).toBe(false);
    });

    it('a value pushed while a save is in flight is sent afterwards, never lost', async () => {
        let release: () => void = () => undefined;
        const save = vi
            .fn()
            .mockImplementationOnce(() => new Promise<void>((resolve) => (release = resolve)))
            .mockResolvedValue(undefined);
        const saver = createDebouncedSaver<number>({ delayMs: 100, save });
        saver.push(1);
        await vi.advanceTimersByTimeAsync(100);
        expect(save).toHaveBeenCalledTimes(1);
        saver.push(2);
        const flushed = saver.flush();
        expect(save).toHaveBeenCalledTimes(1); // waits for the running save
        release();
        await expect(flushed).resolves.toBe(true);
        expect(save).toHaveBeenCalledTimes(2);
        expect(save).toHaveBeenLastCalledWith(2);
    });

    it('flush reports failure so the caller can warn before closing', async () => {
        const save = vi.fn().mockRejectedValue(new Error('offline'));
        const saver = createDebouncedSaver<number>({ delayMs: 100, save });
        saver.push(1);
        await expect(saver.flush()).resolves.toBe(false);
        expect(saver.hasUnsaved()).toBe(true);
    });

    it('dispose stops every timer', async () => {
        const save = vi.fn().mockResolvedValue(undefined);
        const saver = createDebouncedSaver<number>({ delayMs: 100, save });
        saver.push(1);
        saver.dispose();
        await vi.advanceTimersByTimeAsync(10000);
        expect(save).not.toHaveBeenCalled();
    });
});
