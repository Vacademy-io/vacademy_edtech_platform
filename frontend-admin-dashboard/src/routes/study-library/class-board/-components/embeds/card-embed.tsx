import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { cardTypeOf } from '@/components/common/class-board/board-library';
import type { CardEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';
import { ITEM_ICON } from '../item-icons';
import { EmbedCard } from './embed-states';

/**
 * A slide the board has no player for (an assignment, a test, a code or
 * notebook slide, a SCORM package…): a card with its type and title. "Open" on
 * its strip opens the slide in its own viewer, in a new tab.
 */
export function CardEmbed({ id, data }: { id: string; data: CardEmbedData }) {
    const { t } = useTranslation('classBoard');
    const runtime = useBoardRuntime();
    const type = cardTypeOf(data.source);

    useEffect(() => {
        runtime.setControls(id, { step: () => undefined });
        runtime.publish(
            id,
            {
                kind: 'card',
                ready: true,
                failed: false,
                current: 0,
                total: 0,
                atStart: true,
                atEnd: true,
                playing: false,
                time: 0,
                duration: 0,
            },
            data,
            false
        );
        return () => runtime.setControls(id, null);
        // A card has no position: one report when it mounts.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [id, runtime]);

    return (
        <EmbedCard
            icon={ITEM_ICON[type]}
            label={t(`type.${type}`)}
            title={data.title}
            hint={t('embed.cardHint')}
        />
    );
}
