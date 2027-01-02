import { describe, expect, it } from 'vitest';
import { summarizeEngagement } from './engagement-totals';

describe('summarizeEngagement', () => {
    it('is null while no class has synced data', () => {
        expect(summarizeEngagement([])).toBeNull();
        expect(
            summarizeEngagement([{ durationMinutes: null, engagementData: null }])
        ).toBeNull();
    });

    it('ignores the camera activeness score on its own', () => {
        expect(
            summarizeEngagement([{ engagementData: '{"activeness":80,"activenessState":1}' }])
        ).toBeNull();
    });

    it('uses the same active-points formula as the per-class export', () => {
        // 20 min + talkTime 600s (20) + 10 talks (5) + 2 raises (6) + 4 emojis (4)
        // + 2 chats (3) + 1 poll (2) = 60
        const totals = summarizeEngagement([
            {
                durationMinutes: 20,
                engagementData:
                    '{"chats":2,"talks":10,"talkTime":600,"raisehand":2,"emojis":4,"pollVotes":1}',
            },
        ]);
        expect(totals).toEqual({ activePoints: 60, raiseHands: 2, talkTimeMinutes: 10 });
    });

    it('adds up classes and counts a duration-only class', () => {
        const totals = summarizeEngagement([
            { durationMinutes: 18, engagementData: null },
            {
                durationMinutes: 10,
                engagementData:
                    '{"chats":0,"talks":0,"talkTime":120,"raisehand":3,"emojis":0,"pollVotes":0}',
            },
            { durationMinutes: null, engagementData: null },
        ]);
        // 18 + (10 + 4 + 9) = 41
        expect(totals).toEqual({ activePoints: 41, raiseHands: 3, talkTimeMinutes: 2 });
    });
});
