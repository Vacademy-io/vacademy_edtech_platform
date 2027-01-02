import type { ReactNode } from 'react';
import {
    Stat,
    StatStrip,
    statColumns,
    type StatTone,
} from '@/components/design-system/stat-strip';

export interface CollectionSummaryCard {
    title: string;
    value: ReactNode;
    tone?: StatTone;
}

export const CollectionSummaryCards = ({ cards }: { cards: CollectionSummaryCard[] }) => (
    <StatStrip columns={statColumns(cards.length)}>
        {cards.map((card) => (
            <Stat key={card.title} label={card.title} value={card.value} tone={card.tone} />
        ))}
    </StatStrip>
);
