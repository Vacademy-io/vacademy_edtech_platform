// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { youTubeDurationOrZero } from './video-duration';

const URL_OF_VIDEO = 'https://www.youtube.com/watch?v=abcdefghijk';

type Events = {
    onReady: (event: { target: unknown }) => void;
    onError: () => void;
};

const destroy = vi.fn();

/** Replaces the YouTube API with a player that behaves as `act` says. */
const installPlayer = (act: (events: Events) => void) => {
    class FakePlayer {
        destroy = destroy;
        constructor(_element: unknown, options: { events: Events }) {
            queueMicrotask(() => act(options.events));
        }
    }
    window.YT = { Player: FakePlayer } as unknown as Window['YT'];
};

const readyWith =
    (seconds: number, isLive = false) =>
    (events: Events) =>
        events.onReady({
            target: { getDuration: () => seconds, getVideoData: () => ({ isLive }) },
        });

beforeEach(() => {
    destroy.mockClear();
});

afterEach(() => {
    vi.useRealTimers();
    document.head.innerHTML = '';
    document.body.innerHTML = '';
    delete (window as { YT?: unknown }).YT;
});

describe('youTubeDurationOrZero', () => {
    it('reads the length and cleans up the hidden player', async () => {
        installPlayer(readyWith(546.4));

        await expect(youTubeDurationOrZero(URL_OF_VIDEO)).resolves.toBe(546400);
        expect(destroy).toHaveBeenCalled();
        expect(document.body.children).toHaveLength(0);
    });

    it('gives 0 for a broadcast on air', async () => {
        installPlayer(readyWith(1200, true));

        await expect(youTubeDurationOrZero(URL_OF_VIDEO)).resolves.toBe(0);
    });

    it('gives 0 when the video cannot be loaded', async () => {
        installPlayer((events) => events.onError());

        await expect(youTubeDurationOrZero(URL_OF_VIDEO)).resolves.toBe(0);
    });

    it('gives 0 for a link that is not a YouTube video, without loading anything', async () => {
        await expect(youTubeDurationOrZero('https://example.com/clip.mp4')).resolves.toBe(0);
        await expect(youTubeDurationOrZero('')).resolves.toBe(0);
        expect(document.head.querySelector('script')).toBeNull();
    });

    it('gives up if the YouTube API never loads', async () => {
        vi.useFakeTimers();

        const result = youTubeDurationOrZero(URL_OF_VIDEO);
        await vi.advanceTimersByTimeAsync(9000);

        await expect(result).resolves.toBe(0);
    });
});
