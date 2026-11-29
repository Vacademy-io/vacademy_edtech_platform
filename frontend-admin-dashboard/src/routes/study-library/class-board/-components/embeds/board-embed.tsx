import { memo } from 'react';
import { embedSourceKey } from '@/components/common/class-board/board-scene';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';
import { DeckEmbed } from './deck-embed';
import { PdfEmbed } from './pdf-embed';
import { VideoEmbed } from './video-embed';

interface BoardEmbedProps {
    id: string;
    /** The reference as it was when the element was (re)mounted; its `state` is only where the player opens. */
    data: BoardEmbedData;
}

function BoardEmbedInner({ id, data }: BoardEmbedProps) {
    // The data attribute lets "Save to lecture" find this lecture's player
    // (to grab a video frame).
    return (
        <div className="size-full" data-board-embed={id}>
            {data.kind === 'deck' && <DeckEmbed id={id} data={data} />}
            {data.kind === 'pdf' && <PdfEmbed id={id} data={data} />}
            {data.kind === 'video' && <VideoEmbed id={id} data={data} />}
        </div>
    );
}

/**
 * One placed lecture. The editor calls renderEmbeddable on every one of its
 * renders (every pointer move); this only re-renders when the element is a
 * different one or points at different content — never for a position change,
 * a move, a resize or a stroke.
 */
export const BoardEmbed = memo(
    BoardEmbedInner,
    (before, after) =>
        before.id === after.id && embedSourceKey(before.data) === embedSourceKey(after.data)
);
