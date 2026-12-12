import type { BoardEmbedKind } from './board-scene';

/**
 * What each kind of placed item is like on a board: which controls its strip
 * shows, the shape it is placed at, and whether it can be "used" (lifted above
 * the ink so it takes taps itself). Pure — see the tests.
 */

/**
 * pager    → previous / counter / next          (deck, pdf)
 * media    → play / seek / time                 (video, linked video, audio)
 * scroll   → up / down                          (html, doc)
 * question → previous / counter / next / reveal (question, quiz)
 * none     → nothing of its own                 (AI video, card)
 */
export type EmbedControlGroup = 'pager' | 'media' | 'scroll' | 'question' | 'none';

export function embedControlGroup(kind: BoardEmbedKind): EmbedControlGroup {
    switch (kind) {
        case 'deck':
        case 'pdf':
            return 'pager';
        case 'video':
        case 'youtube':
        case 'audio':
            return 'media';
        case 'html':
        case 'doc':
            return 'scroll';
        case 'question':
        case 'quiz':
            return 'question';
        default:
            return 'none';
    }
}

/**
 * Kinds with something to tap inside (a player's own buttons, an interactive
 * page). Their strip offers "Use it": the item comes above the ink and takes
 * the pointer until the teacher is done. Never saved.
 */
export function embedCanInteract(kind: BoardEmbedKind): boolean {
    return kind === 'html' || kind === 'doc' || kind === 'youtube' || kind === 'ai_video';
}

/** Teach mode presents decks and PDFs only. */
export function embedCanTeach(kind: BoardEmbedKind): boolean {
    return kind === 'deck' || kind === 'pdf';
}

/** Width ÷ height a kind is placed at when its content has no size of its own. */
export function defaultEmbedAspect(kind: BoardEmbedKind): number {
    switch (kind) {
        case 'html':
        case 'doc':
        case 'question':
        case 'quiz':
            return 4 / 3;
        case 'audio':
            return 4;
        case 'card':
            return 5 / 2;
        default:
            return 16 / 9;
    }
}

/* ── Linked videos ─────────────────────────────────────────────────────── */

const YOUTUBE_ID = /^[\w-]{6,20}$/;

/** The YouTube video id in a link (watch, share, embed, shorts, live), or ''. */
export function youtubeIdOf(url: string | null | undefined): string {
    const value = (url || '').trim();
    if (!value) return '';
    const match =
        value.match(/youtu\.be\/([\w-]+)/) ||
        value.match(/youtube(?:-nocookie)?\.com\/(?:embed|shorts|live|v)\/([\w-]+)/) ||
        value.match(/[?&]v=([\w-]+)/);
    const id = match?.[1] || '';
    return YOUTUBE_ID.test(id) ? id : '';
}

/** The numeric Vimeo id in a link, or ''. */
export function vimeoIdOf(url: string | null | undefined): string {
    return (
        (url || '').match(/(?:vimeo\.com\/(?:video\/)?|player\.vimeo\.com\/video\/)(\d+)/)?.[1] ||
        ''
    );
}

export type LinkedPlayer =
    | { provider: 'youtube'; id: string; src: string }
    | { provider: 'vimeo'; id: string; src: string }
    | null;

/**
 * The embedded player for a linked video, or null when the link is neither a
 * YouTube nor a Vimeo video (the item then shows a card). `origin` lets the
 * YouTube frame answer our messages.
 */
export function linkedPlayerFor(
    url: string | null | undefined,
    startSeconds: number,
    origin: string
): LinkedPlayer {
    const start = startSeconds > 0 && isFinite(startSeconds) ? Math.floor(startSeconds) : 0;
    const vimeo = vimeoIdOf(url);
    if (vimeo) {
        return {
            provider: 'vimeo',
            id: vimeo,
            src: `https://player.vimeo.com/video/${vimeo}?api=1&title=0&byline=0&portrait=0${
                start ? `#t=${start}s` : ''
            }`,
        };
    }
    const youtube = youtubeIdOf(url);
    if (youtube) {
        return {
            provider: 'youtube',
            id: youtube,
            src:
                `https://www.youtube-nocookie.com/embed/${youtube}?enablejsapi=1&rel=0&playsinline=1` +
                `&modestbranding=1${start ? `&start=${start}` : ''}` +
                (origin ? `&origin=${encodeURIComponent(origin)}` : ''),
        };
    }
    return null;
}

export interface LinkedPlayerUpdate {
    ready?: boolean;
    time?: number;
    duration?: number;
    playing?: boolean;
    ended?: boolean;
}

function parseMessage(data: unknown): Record<string, unknown> | null {
    let value = data;
    if (typeof value === 'string') {
        try {
            value = JSON.parse(value);
        } catch (e) {
            return null;
        }
    }
    return value && typeof value === 'object' ? (value as Record<string, unknown>) : null;
}

function num(value: unknown): number | undefined {
    return typeof value === 'number' && isFinite(value) ? value : undefined;
}

/** What a message from a YouTube / Vimeo frame says about the player, or null when it says nothing. */
export function readLinkedPlayerMessage(
    provider: 'youtube' | 'vimeo',
    data: unknown
): LinkedPlayerUpdate | null {
    const message = parseMessage(data);
    if (!message) return null;
    if (provider === 'youtube') {
        const event = message.event;
        if (event === 'onReady') return { ready: true };
        if (event !== 'infoDelivery' && event !== 'initialDelivery') return null;
        const info = (
            message.info && typeof message.info === 'object' ? message.info : {}
        ) as Record<string, unknown>;
        const update: LinkedPlayerUpdate = { ready: true };
        const time = num(info.currentTime);
        const duration = num(info.duration);
        const state = num(info.playerState);
        if (time !== undefined) update.time = time;
        if (duration !== undefined) update.duration = duration;
        if (state !== undefined) {
            // 1 playing, 3 buffering; 0 ended.
            update.playing = state === 1 || state === 3;
            update.ended = state === 0;
        }
        return update;
    }
    const event = message.event;
    const payload = (
        message.data && typeof message.data === 'object' ? message.data : {}
    ) as Record<string, unknown>;
    if (event === 'ready') return { ready: true };
    if (event === 'play') return { ready: true, playing: true, ended: false };
    if (event === 'pause') return { ready: true, playing: false };
    if (event === 'ended' || event === 'finish')
        return { ready: true, playing: false, ended: true };
    if (event === 'timeupdate' || event === 'playProgress' || event === 'seeked') {
        const update: LinkedPlayerUpdate = { ready: true };
        const time = num(payload.seconds);
        const duration = num(payload.duration);
        if (time !== undefined) update.time = time;
        if (duration !== undefined) update.duration = duration;
        return update;
    }
    return null;
}

export type LinkedPlayerCommand = 'play' | 'pause' | 'seek' | 'listen';

/** The messages that make a YouTube / Vimeo frame do something (posted to the frame, in order). */
export function linkedPlayerCommand(
    provider: 'youtube' | 'vimeo',
    command: LinkedPlayerCommand,
    seconds = 0
): string[] {
    if (provider === 'youtube') {
        const call = (func: string, args: unknown[]) =>
            JSON.stringify({ event: 'command', func, args });
        if (command === 'listen')
            return [JSON.stringify({ event: 'listening', id: 1, channel: 'widget' })];
        if (command === 'play') return [call('playVideo', [])];
        if (command === 'pause') return [call('pauseVideo', [])];
        return [call('seekTo', [Math.max(0, seconds), true])];
    }
    const method = (name: string, value?: unknown) =>
        JSON.stringify(value === undefined ? { method: name } : { method: name, value });
    if (command === 'listen') {
        return ['play', 'pause', 'ended', 'timeupdate', 'seeked'].map((event) =>
            method('addEventListener', event)
        );
    }
    if (command === 'play') return [method('play')];
    if (command === 'pause') return [method('pause')];
    return [method('setCurrentTime', Math.max(0, seconds))];
}
