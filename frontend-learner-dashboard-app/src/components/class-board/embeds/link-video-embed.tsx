import { useCallback, useEffect, useMemo, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import {
    linkedPlayerCommand,
    linkedPlayerFor,
    readLinkedPlayerMessage,
    type LinkedPlayerCommand,
} from '../board-kinds';
import type { LinkVideoEmbedData } from '../board-scene';
import type { BoardRuntime } from '../board-runtime';

const MEDIA_STEP_SECONDS = 5;

/** The provider's frame is asked to report until it answers (it ignores messages while loading). */
const LISTEN_EVERY_MS = 500;
const LISTEN_TRIES = 20;

/**
 * A linked video (YouTube, Vimeo) on the board: the provider's own embedded
 * player, driven from the strip through the provider's message API — play,
 * pause and seek, opening at the time the teacher left it. Any other link is
 * shown as a plain embedded page ("Use it" lets the learner tap inside it).
 */
export function LinkVideoEmbed({
    id,
    data,
    runtime,
}: {
    id: string;
    data: LinkVideoEmbedData;
    runtime: BoardRuntime;
}) {
    const { t } = useTranslation('classBoard');
    const frameRef = useRef<HTMLIFrameElement>(null);
    const dataRef = useRef(data);
    dataRef.current = data;
    const url = data.source.url;
    // The saved time is only where the player OPENS.
    const player = useMemo(
        () => linkedPlayerFor(url, dataRef.current.state.t, window.location.origin),
        [url]
    );
    const provider = player?.provider ?? null;
    const now = useRef({
        ready: false,
        time: data.state.t,
        duration: 0,
        playing: false,
    });

    const publish = useCallback(() => {
        const state = now.current;
        runtime.publish(id, {
            ready: state.ready,
            failed: false,
            atStart: state.time <= 0,
            atEnd: state.duration > 0 && state.time >= state.duration,
            playing: state.playing,
            time: state.time,
            duration: state.duration,
        });
    }, [id, runtime]);

    const send = useCallback(
        (command: LinkedPlayerCommand, seconds?: number) => {
            const target = frameRef.current?.contentWindow;
            if (!target || !provider) return;
            linkedPlayerCommand(provider, command, seconds).forEach((message) =>
                // The provider's frame; it checks the message itself.
                target.postMessage(message, '*')
            );
        },
        [provider]
    );

    useEffect(() => {
        if (!provider) {
            // A plain page: nothing to drive, nothing to save.
            now.current = { ready: true, time: 0, duration: 0, playing: false };
            publish();
            return undefined;
        }
        let tries = 0;
        const timer = window.setInterval(() => {
            tries += 1;
            if (now.current.ready || tries > LISTEN_TRIES) {
                window.clearInterval(timer);
                return;
            }
            send('listen');
        }, LISTEN_EVERY_MS);
        const onMessage = (event: MessageEvent) => {
            if (!frameRef.current || event.source !== frameRef.current.contentWindow) return;
            const update = readLinkedPlayerMessage(provider, event.data);
            if (!update) return;
            const before = now.current;
            const wasReady = before.ready;
            const next = {
                ready: before.ready || !!update.ready,
                time: update.time ?? before.time,
                duration: update.duration ?? before.duration,
                playing: update.playing ?? before.playing,
            };
            now.current = next;
            // Vimeo only reports once it is asked to.
            if (!wasReady && next.ready && provider === 'vimeo') send('listen');
            publish();
        };
        window.addEventListener('message', onMessage);
        return () => {
            window.clearInterval(timer);
            window.removeEventListener('message', onMessage);
        };
    }, [provider, publish, send]);

    useEffect(() => {
        if (!provider) {
            runtime.setControls(id, { step: () => undefined });
            return () => runtime.setControls(id, null);
        }
        const seek = (seconds: number) => {
            const state = now.current;
            const target = Math.max(
                0,
                state.duration > 0 ? Math.min(state.duration, seconds) : seconds
            );
            now.current = { ...state, time: target };
            send('seek', target);
            publish();
        };
        runtime.setControls(id, {
            step: (delta) => seek(now.current.time + delta * MEDIA_STEP_SECONDS),
            togglePlay: () => send(now.current.playing ? 'pause' : 'play'),
            seek,
        });
        return () => runtime.setControls(id, null);
    }, [id, runtime, provider, send, publish]);

    return (
        <div className="size-full overflow-hidden bg-neutral-900">
            <iframe
                ref={frameRef}
                title={data.title || t('sections.kind.youtube')}
                src={player ? player.src : url}
                className="block size-full border-0"
                allow="autoplay; encrypted-media; fullscreen; picture-in-picture"
                allowFullScreen
                referrerPolicy="strict-origin-when-cross-origin"
                // A link that is not a known player is an unknown page: sandboxed.
                {...(player
                    ? {}
                    : { sandbox: 'allow-scripts allow-same-origin allow-presentation' })}
                onLoad={() => send('listen')}
            />
        </div>
    );
}
