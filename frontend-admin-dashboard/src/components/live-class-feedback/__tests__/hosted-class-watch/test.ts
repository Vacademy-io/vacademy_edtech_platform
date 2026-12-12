import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
    HOSTED_CLASS_ENDED_EVENT,
    watchHostedClassTab,
    type HostedClassEnded,
} from '../../hostedClassWatch';

describe('watchHostedClassTab', () => {
    const heard: string[] = [];
    const onEnded = (e: Event) =>
        heard.push((e as CustomEvent<HostedClassEnded>).detail.scheduleId);

    beforeEach(() => {
        vi.useFakeTimers();
        heard.length = 0;
        window.addEventListener(HOSTED_CLASS_ENDED_EVENT, onEnded);
    });
    afterEach(() => {
        window.removeEventListener(HOSTED_CLASS_ENDED_EVENT, onEnded);
        vi.useRealTimers();
    });

    it('says nothing while the class tab is open, then reports it once when it is closed', () => {
        const tab = { closed: false } as Window;
        watchHostedClassTab('sched-1', tab);

        vi.advanceTimersByTime(10_000);
        expect(heard).toEqual([]);

        (tab as { closed: boolean }).closed = true;
        vi.advanceTimersByTime(10_000);
        expect(heard).toEqual(['sched-1']);
    });

    it('does nothing without a tab handle (blocked popup, native app)', () => {
        watchHostedClassTab('sched-1', null);
        vi.advanceTimersByTime(10_000);
        expect(heard).toEqual([]);
    });

    it('treats a tab it can no longer read as closed', () => {
        const tab = {
            get closed(): boolean {
                throw new Error('gone');
            },
        } as unknown as Window;
        watchHostedClassTab('sched-2', tab);
        vi.advanceTimersByTime(3_000);
        expect(heard).toEqual(['sched-2']);
    });

    it('gives up on a tab left open for the whole day', () => {
        const tab = { closed: false } as Window;
        watchHostedClassTab('sched-3', tab);
        vi.advanceTimersByTime(13 * 60 * 60 * 1000);
        (tab as { closed: boolean }).closed = true;
        vi.advanceTimersByTime(10_000);
        expect(heard).toEqual([]);
    });
});
