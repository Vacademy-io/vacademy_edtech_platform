import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { staffDocumentData } from '@/components/common/class-board/board-library';
import {
    clampScroll,
    pageDocument,
    readPageHeight,
    scrollStep,
} from '@/components/common/class-board/board-page';
import { withEmbedState } from '@/components/common/class-board/board-scene';
import type { PageEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';
import { useBoardSlide } from '../use-board-slide';
import { EmbedFailed, EmbedLoading } from './embed-states';

/** A scroll is written into the scene once it has rested this long. */
const SETTLE_MS = 300;
/** A frame that never reports its height is shown as it is after this long. */
const HEIGHT_WAIT_MS = 2500;

/**
 * An HTML or rich-text slide on the board: its content in a sandboxed frame
 * (scripts may run, but with an opaque origin — nothing of the app is in
 * reach), shown whole and scrolled inside the item's box. Read-only. The saved
 * position is how far it is scrolled.
 */
export function PageEmbed({ id, data }: { id: string; data: PageEmbedData }) {
    const { t } = useTranslation('classBoard');
    const runtime = useBoardRuntime();
    const { slide, loading, failed } = useBoardSlide(data);
    const boxRef = useRef<HTMLDivElement>(null);
    const frameRef = useRef<HTMLIFrameElement>(null);
    const dataRef = useRef(data);
    dataRef.current = data;
    const restored = useRef(false);
    const settle = useRef<number | null>(null);
    const [height, setHeight] = useState(0);

    const html = slide ? staffDocumentData(slide) : '';
    const srcDoc = useMemo(() => (html ? pageDocument(html) : ''), [html]);

    const publish = useCallback(
        (persist: boolean) => {
            const box = boxRef.current;
            if (!box || !restored.current) return;
            const max = Math.max(0, box.scrollHeight - box.clientHeight);
            runtime.publish(
                id,
                {
                    kind: dataRef.current.kind,
                    ready: true,
                    failed: false,
                    current: 0,
                    total: 0,
                    atStart: box.scrollTop <= 0,
                    atEnd: box.scrollTop >= max - 1,
                    playing: false,
                    time: 0,
                    duration: 0,
                    canScrollUp: box.scrollTop > 0,
                    canScrollDown: box.scrollTop < max - 1,
                },
                withEmbedState(dataRef.current, { y: box.scrollTop }),
                persist
            );
        },
        [id, runtime]
    );

    // The frame says how tall its document is.
    useEffect(() => {
        const onMessage = (event: MessageEvent) => {
            if (!frameRef.current || event.source !== frameRef.current.contentWindow) return;
            const next = readPageHeight(event.data);
            if (next !== null) setHeight(next);
        };
        window.addEventListener('message', onMessage);
        return () => window.removeEventListener('message', onMessage);
    }, []);

    // Once the height is known: open where it was left, then follow.
    useEffect(() => {
        const box = boxRef.current;
        if (!box || height <= 0) return;
        if (!restored.current) {
            box.scrollTop = clampScroll(dataRef.current.state.y, height, box.clientHeight);
            restored.current = true;
        }
        publish(false);
    }, [height, publish]);

    useEffect(() => {
        runtime.setControls(id, {
            step: (delta) => {
                const box = boxRef.current;
                if (!box) return;
                box.scrollTop = clampScroll(
                    box.scrollTop + delta * scrollStep(box.clientHeight),
                    box.scrollHeight,
                    box.clientHeight
                );
            },
        });
        return () => {
            runtime.setControls(id, null);
            if (settle.current !== null) window.clearTimeout(settle.current);
        };
    }, [id, runtime]);

    // A document whose reporter never ran still becomes usable.
    const onFrameLoad = () => {
        window.setTimeout(() => {
            if (restored.current || !boxRef.current) return;
            restored.current = true;
            publish(false);
        }, HEIGHT_WAIT_MS);
    };

    const onScroll = () => {
        publish(false);
        if (settle.current !== null) window.clearTimeout(settle.current);
        settle.current = window.setTimeout(() => {
            settle.current = null;
            publish(true);
        }, SETTLE_MS);
    };

    // The frame is as tall as its document (reported by message): a runtime value.
    const frameStyle = useMemo(() => ({ height: height > 0 ? height : '100%' }), [height]);

    if (loading) return <EmbedLoading />;
    if (failed || !srcDoc)
        return <EmbedFailed message={t('embed.pageFailed')} title={data.title} />;

    return (
        <div
            ref={boxRef}
            className="size-full overflow-y-auto overflow-x-hidden bg-white"
            onScroll={onScroll}
        >
            <iframe
                ref={frameRef}
                title={data.title || t(`kind.${data.kind}`)}
                // Scripts only: no same-origin, no forms, no top navigation.
                sandbox="allow-scripts allow-popups"
                srcDoc={srcDoc}
                onLoad={onFrameLoad}
                className="block w-full border-0"
                style={frameStyle}
            />
        </div>
    );
}
