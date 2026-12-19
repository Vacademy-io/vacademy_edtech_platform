import { describe, expect, it } from 'vitest';
import {
    activeTurnIndex,
    estimateOffset,
    formatClock,
    placeTurns,
    speechBlocks,
    type Block,
    type ConversationTurn,
} from './conversation-timing';

function tone(rate: number, segments: Block[], total: number): Float32Array {
    const out = new Float32Array(Math.round(rate * total));
    for (let i = 0; i < out.length; i++) out[i] = (Math.random() - 0.5) * 0.0005; // faint noise
    for (const [a, b] of segments)
        for (let i = Math.round(a * rate); i < Math.round(b * rate); i++)
            out[i] = 0.3 * Math.sin(i / 3);
    return out;
}

describe('speechBlocks', () => {
    it('finds speech and joins short gaps', () => {
        const s = tone(8000, [[1, 2], [2.2, 3], [5, 6]], 8);
        const b = speechBlocks(s, 8000, 0.35);
        expect(b).toHaveLength(2);
        expect(b[0]?.[0]).toBeCloseTo(1, 1);
        expect(b[0]?.[1]).toBeCloseTo(3, 1);
        expect(b[1]?.[0]).toBeCloseTo(5, 1);
    });
});

describe('placing lines on the recording', () => {
    // Bot clock is 0.7 s behind the recording.
    const turns: ConversationTurn[] = [
        { role: 'agent', text: 'Hello, this is Aarushi.', t: 0.8, te: 0.8 },
        { role: 'caller', text: 'Yes, tell me.', t: 5.3, te: 5.3 },
        { role: 'agent', text: 'Which course? BBA or BCA?', t: 6.0, te: 7.5 },
        { role: 'caller', text: 'BCA.', t: 11.2, te: 11.2 },
    ];
    const agent: Block[] = [[1.5, 4.0], [6.7, 9.9]];
    const caller: Block[] = [[4.3, 5.4], [10.4, 11.0]];

    it('finds the clock offset from the bot channel', () => {
        expect(estimateOffset(turns, agent)).toBeCloseTo(0.7, 5);
    });

    it('snaps each line to speech on its own channel', () => {
        const placed = placeTurns(turns, { agent, caller }, 0.7);
        expect(placed.map((p) => [p.start, p.end])).toEqual([
            [1.5, 4.0],
            [4.3, 5.4],
            [6.7, 9.9],
            [10.4, 11.0],
        ]);
        expect(activeTurnIndex(placed, 2)).toBe(0);
        expect(activeTurnIndex(placed, 5)).toBe(1);
        expect(activeTurnIndex(placed, 8)).toBe(2);
        expect(activeTurnIndex(placed, 13)).toBe(-1);
    });

    it('falls back to the stamps when the audio could not be read', () => {
        const placed = placeTurns(turns, null, 0);
        expect(placed[0]?.start).toBe(0.8);
        expect(placed[1]?.end).toBe(5.3);
    });

    it('leaves untimed lines unplaced', () => {
        const placed = placeTurns([{ role: 'agent', text: 'Hi' }], { agent, caller }, 0);
        expect(placed[0]).toMatchObject({ start: null, end: null });
        expect(activeTurnIndex(placed, 1)).toBe(-1);
    });
});

it('formats a clock', () => {
    expect(formatClock(65.9)).toBe('1:05');
    expect(formatClock(0)).toBe('0:00');
});
