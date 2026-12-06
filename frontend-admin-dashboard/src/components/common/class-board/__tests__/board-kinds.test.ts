import { describe, expect, it } from 'vitest';
import {
    defaultEmbedAspect,
    embedCanInteract,
    embedCanTeach,
    embedControlGroup,
    linkedPlayerCommand,
    linkedPlayerFor,
    readLinkedPlayerMessage,
    vimeoIdOf,
    youtubeIdOf,
} from '../board-kinds';
import { BOARD_EMBED_KINDS } from '../board-scene';
import {
    clampScroll,
    pageDocument,
    PAGE_HEIGHT_MESSAGE,
    PAGE_MAX_HEIGHT,
    readPageHeight,
    scrollStep,
} from '../board-page';

describe('what each kind is like on the board', () => {
    it('gives every kind a control group and a usable shape', () => {
        BOARD_EMBED_KINDS.forEach((kind) => {
            expect(['pager', 'media', 'scroll', 'question', 'none']).toContain(
                embedControlGroup(kind)
            );
            expect(defaultEmbedAspect(kind)).toBeGreaterThan(0.5);
        });
        expect(embedControlGroup('deck')).toBe('pager');
        expect(embedControlGroup('pdf')).toBe('pager');
        expect(embedControlGroup('video')).toBe('media');
        expect(embedControlGroup('youtube')).toBe('media');
        expect(embedControlGroup('audio')).toBe('media');
        expect(embedControlGroup('html')).toBe('scroll');
        expect(embedControlGroup('quiz')).toBe('question');
        expect(embedControlGroup('card')).toBe('none');
    });

    it('keeps Teach for decks and PDFs, and "use it" for what has things to tap', () => {
        expect(BOARD_EMBED_KINDS.filter(embedCanTeach)).toEqual(['deck', 'pdf']);
        expect(BOARD_EMBED_KINDS.filter(embedCanInteract)).toEqual([
            'html',
            'doc',
            'youtube',
            'ai_video',
        ]);
    });
});

describe('linked videos', () => {
    it('finds the video id in the usual link shapes', () => {
        expect(youtubeIdOf('https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=3')).toBe('dQw4w9WgXcQ');
        expect(youtubeIdOf('https://youtu.be/dQw4w9WgXcQ')).toBe('dQw4w9WgXcQ');
        expect(youtubeIdOf('https://www.youtube.com/embed/dQw4w9WgXcQ')).toBe('dQw4w9WgXcQ');
        expect(youtubeIdOf('https://www.youtube.com/shorts/dQw4w9WgXcQ')).toBe('dQw4w9WgXcQ');
        expect(youtubeIdOf('https://example.com/video.mp4')).toBe('');
        expect(youtubeIdOf(null)).toBe('');
        expect(vimeoIdOf('https://vimeo.com/123456')).toBe('123456');
        expect(vimeoIdOf('https://player.vimeo.com/video/987')).toBe('987');
        expect(vimeoIdOf('https://youtu.be/abc')).toBe('');
    });

    it('builds the provider player, opening at the saved time', () => {
        const youtube = linkedPlayerFor('https://youtu.be/dQw4w9WgXcQ', 42.7, 'https://app.test');
        expect(youtube?.provider).toBe('youtube');
        expect(youtube?.src).toContain('youtube-nocookie.com/embed/dQw4w9WgXcQ');
        expect(youtube?.src).toContain('enablejsapi=1');
        expect(youtube?.src).toContain('start=42');
        expect(youtube?.src).toContain('origin=https%3A%2F%2Fapp.test');
        const vimeo = linkedPlayerFor('https://vimeo.com/123456', 0, '');
        expect(vimeo).toMatchObject({ provider: 'vimeo', id: '123456' });
        expect(vimeo?.src).not.toContain('#t=');
        expect(linkedPlayerFor('https://vimeo.com/123456', 9, '')?.src).toContain('#t=9s');
        // Anything else is not a player the board can drive.
        expect(linkedPlayerFor('https://example.com/lesson', 0, '')).toBeNull();
    });

    it('reads what a YouTube frame reports', () => {
        expect(readLinkedPlayerMessage('youtube', '{"event":"onReady"}')).toEqual({ ready: true });
        expect(
            readLinkedPlayerMessage(
                'youtube',
                JSON.stringify({
                    event: 'infoDelivery',
                    info: { currentTime: 12.5, duration: 90, playerState: 1 },
                })
            )
        ).toEqual({ ready: true, time: 12.5, duration: 90, playing: true, ended: false });
        expect(
            readLinkedPlayerMessage('youtube', { event: 'infoDelivery', info: { playerState: 0 } })
        ).toEqual({ ready: true, playing: false, ended: true });
        expect(readLinkedPlayerMessage('youtube', 'not json')).toBeNull();
        expect(readLinkedPlayerMessage('youtube', { event: 'other' })).toBeNull();
    });

    it('reads what a Vimeo frame reports', () => {
        expect(readLinkedPlayerMessage('vimeo', { event: 'ready' })).toEqual({ ready: true });
        expect(readLinkedPlayerMessage('vimeo', { event: 'play' })).toMatchObject({
            playing: true,
        });
        expect(readLinkedPlayerMessage('vimeo', { event: 'pause' })).toMatchObject({
            playing: false,
        });
        expect(
            readLinkedPlayerMessage('vimeo', {
                event: 'timeupdate',
                data: { seconds: 4, duration: 60 },
            })
        ).toEqual({ ready: true, time: 4, duration: 60 });
        expect(readLinkedPlayerMessage('vimeo', { foo: 1 })).toBeNull();
    });

    it('speaks each provider in its own words', () => {
        expect(JSON.parse(linkedPlayerCommand('youtube', 'play')[0] as string)).toEqual({
            event: 'command',
            func: 'playVideo',
            args: [],
        });
        expect(JSON.parse(linkedPlayerCommand('youtube', 'seek', 30)[0] as string)).toEqual({
            event: 'command',
            func: 'seekTo',
            args: [30, true],
        });
        expect(JSON.parse(linkedPlayerCommand('vimeo', 'pause')[0] as string)).toEqual({
            method: 'pause',
        });
        expect(JSON.parse(linkedPlayerCommand('vimeo', 'seek', -4)[0] as string)).toEqual({
            method: 'setCurrentTime',
            value: 0,
        });
        expect(linkedPlayerCommand('vimeo', 'listen').length).toBeGreaterThan(2);
    });
});

describe('page items', () => {
    it('wraps rich text in a plain document and adds the height reporter', () => {
        const doc = pageDocument('<p>Hello</p>');
        expect(doc.startsWith('<!DOCTYPE html>')).toBe(true);
        expect(doc).toContain('<p>Hello</p>');
        expect(doc).toContain(PAGE_HEIGHT_MESSAGE);
        expect(pageDocument(null)).toContain('<body>');
    });

    it('keeps a full document as written', () => {
        const full = '<html><head><title>x</title></head><body><h1>Hi</h1></body></html>';
        const doc = pageDocument(full);
        expect(doc).toContain('<title>x</title>');
        expect(doc).toContain('<h1>Hi</h1>');
        expect(doc.indexOf(PAGE_HEIGHT_MESSAGE)).toBeLessThan(doc.indexOf('</body>'));
        expect(doc.match(/<body/g)?.length).toBe(1);
    });

    it('only listens to its own height messages', () => {
        expect(readPageHeight({ type: PAGE_HEIGHT_MESSAGE, height: 812.2 })).toBe(813);
        expect(readPageHeight({ type: PAGE_HEIGHT_MESSAGE, height: 9e9 })).toBe(PAGE_MAX_HEIGHT);
        expect(readPageHeight({ type: PAGE_HEIGHT_MESSAGE, height: -1 })).toBeNull();
        expect(readPageHeight({ type: 'other', height: 10 })).toBeNull();
        expect(readPageHeight('x')).toBeNull();
    });

    it('keeps a scroll inside the page', () => {
        expect(clampScroll(500, 1000, 400)).toBe(500);
        expect(clampScroll(900, 1000, 400)).toBe(600);
        expect(clampScroll(-5, 1000, 400)).toBe(0);
        expect(clampScroll(50, 300, 400)).toBe(0);
        expect(clampScroll(NaN, 1000, 400)).toBe(0);
        expect(scrollStep(400)).toBe(280);
        expect(scrollStep(10)).toBe(40);
    });
});
