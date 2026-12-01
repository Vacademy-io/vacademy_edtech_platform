import { memo, useCallback, useSyncExternalStore } from 'react';
import { SquaresFour } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { embedSourceKey } from '@/components/common/class-board/board-scene';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';
import { AiVideoEmbed } from './ai-video-embed';
import { AudioEmbed } from './audio-embed';
import { CardEmbed } from './card-embed';
import { DeckEmbed } from './deck-embed';
import { EmbedCard } from './embed-states';
import { LinkVideoEmbed } from './link-video-embed';
import { PageEmbed } from './page-embed';
import { PdfEmbed } from './pdf-embed';
import { QuestionEmbed } from './question-embed';
import { VideoEmbed } from './video-embed';

interface BoardEmbedProps {
    id: string;
    /** The reference as it was when the element was (re)mounted; its `state` is only where the player opens. */
    data: BoardEmbedData;
}

function BoardEmbedInner({ id, data }: BoardEmbedProps) {
    const runtime = useBoardRuntime();
    const subscribe = useCallback(
        (listener: () => void) => runtime.subscribe(id, listener),
        [runtime, id]
    );
    // "Use it": the stylesheet lifts the item above the ink while this is on.
    const interactive = useSyncExternalStore(subscribe, () => runtime.isInteractive(id));
    // The data attribute lets "Save to lecture" find this lecture's player
    // (to grab a video frame).
    return (
        <div
            className="size-full"
            data-board-embed={id}
            data-board-live={interactive ? 'true' : undefined}
        >
            {data.kind === 'deck' && <DeckEmbed id={id} data={data} />}
            {data.kind === 'pdf' && <PdfEmbed id={id} data={data} />}
            {data.kind === 'video' && <VideoEmbed id={id} data={data} />}
            {(data.kind === 'html' || data.kind === 'doc') && <PageEmbed id={id} data={data} />}
            {data.kind === 'youtube' && <LinkVideoEmbed id={id} data={data} />}
            {data.kind === 'ai_video' && <AiVideoEmbed id={id} data={data} />}
            {data.kind === 'audio' && <AudioEmbed id={id} data={data} />}
            {(data.kind === 'question' || data.kind === 'quiz') && (
                <QuestionEmbed id={id} data={data} />
            )}
            {data.kind === 'card' && <CardEmbed id={id} data={data} />}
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

/**
 * An item this build cannot read: placed by a newer version of the app, or
 * damaged. A quiet card with whatever title it was saved with — the element
 * itself is left exactly as it is, so a newer build still shows it properly.
 */
export const UnknownEmbed = memo(function UnknownEmbed({ title }: { title: string }) {
    const { t } = useTranslation('classBoard');
    return (
        <EmbedCard
            icon={SquaresFour}
            label={t('embed.unknown')}
            title={title}
            hint={t('embed.unknownHint')}
        />
    );
});
