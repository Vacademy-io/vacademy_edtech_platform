/**
 * Per-learner engagement totals for the Live Session Attendance tab.
 *
 * Reads `engagement_data` (the JSON BBB's analytics report is merged into) from each class a
 * learner was recorded in. The "Active Points" formula is the one the per-class attendance
 * export has always used, so a figure in this tab matches the CSV the same admin downloads.
 */

export interface EngagementSession {
    durationMinutes?: number | null;
    engagementData?: string | null;
}

export interface EngagementTotals {
    /** Sum of the per-class active points. */
    activePoints: number;
    raiseHands: number;
    talkTimeMinutes: number;
}

const COUNTER_KEYS = ['chats', 'talks', 'talkTime', 'raisehand', 'emojis', 'pollVotes'] as const;

type Engagement = Partial<Record<(typeof COUNTER_KEYS)[number], number>>;

const parseEngagement = (raw: string | null | undefined): Engagement | null => {
    if (!raw) return null;
    try {
        const parsed = JSON.parse(raw);
        return parsed && typeof parsed === 'object' ? (parsed as Engagement) : null;
    } catch {
        return null;
    }
};

/**
 * Totals across the sessions, or null when none of them has any synced data yet (BBB reports
 * duration and counters after the class, so an empty cell must read "—", never "0").
 */
export const summarizeEngagement = (sessions: EngagementSession[]): EngagementTotals | null => {
    let activePoints = 0;
    let raiseHands = 0;
    let talkTimeSeconds = 0;
    let hasData = false;

    for (const session of sessions) {
        const engagement = parseEngagement(session.engagementData);
        // The camera "activeness" score shares this JSON; without the BBB counters it is not
        // engagement and must not turn an unsynced class into a zero.
        const hasCounters =
            !!engagement && COUNTER_KEYS.some((k) => typeof engagement[k] === 'number');
        const duration =
            typeof session.durationMinutes === 'number' ? session.durationMinutes : null;
        if (duration === null && !hasCounters) continue;

        hasData = true;
        let score = duration ?? 0;
        if (hasCounters && engagement) {
            score += ((engagement.talkTime ?? 0) / 60) * 2;
            score += (engagement.talks ?? 0) * 0.5;
            score += (engagement.raisehand ?? 0) * 3;
            score += (engagement.emojis ?? 0) * 1;
            score += (engagement.chats ?? 0) * 1.5;
            score += (engagement.pollVotes ?? 0) * 2;
            raiseHands += engagement.raisehand ?? 0;
            talkTimeSeconds += engagement.talkTime ?? 0;
        }
        activePoints += Math.round(score);
    }

    if (!hasData) return null;
    return { activePoints, raiseHands, talkTimeMinutes: Math.round(talkTimeSeconds / 60) };
};
