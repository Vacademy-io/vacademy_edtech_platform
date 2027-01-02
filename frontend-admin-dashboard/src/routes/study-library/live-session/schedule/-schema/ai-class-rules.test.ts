import { describe, expect, it } from 'vitest';
import { sessionFormSchema } from './schema';

const picked = (over: Record<string, unknown> = {}) => ({
    packageSessionId: 'batch-1',
    lessons: [{ slideId: 'slide-1', title: 'Speed', minutes: 5 }],
    language: 'en',
    face: false,
    assistants: [],
    waitForAssistant: false,
    record: true,
    camera: 'on',
    showNames: false,
    answers: 'auto',
    lead: 'ai',
    ...over,
});

/** The paths that are wrong, for a form that carries only the fields under test. */
const wrongPaths = (aiClass: unknown, sessionPlatform = 'ai_class') => {
    const result = sessionFormSchema.safeParse({
        events: '1',
        title: 'Speed, distance and time',
        subject: '',
        description: '',
        startTime: '2030-01-01T10:00',
        endDate: '',
        durationMinutes: '30',
        durationHours: '0',
        defaultLink: '',
        sessionPlatform,
        meetingType: 'once',
        sessionType: 'live',
        streamingType: 'embed',
        allowRewind: false,
        allowPause: false,
        timeZone: 'Asia/Kolkata',
        enableWaitingRoom: false,
        recurringSchedule: [],
        aiClass,
    });
    return result.success ? [] : result.error.issues.map((issue) => issue.path.join('.'));
};

describe('an AI class on the scheduling form', () => {
    const gone = { slideId: 'x', title: 'Old', minutes: null, unprepared: true };
    const topic = (status: string) => ({
        slideId: 'item:t1',
        itemId: 't1',
        kind: 'topic',
        title: 'Introduction',
        minutes: null,
        status,
        unprepared: status !== 'READY',
    });

    it('needs no link, and no course, once the teacher has something to do', () => {
        expect(wrongPaths(picked())).toEqual([]);
        expect(wrongPaths(picked({ packageSessionId: '', lessons: [topic('READY')] }))).toEqual([]);
    });

    it('still asks every other pasted-link platform for a link', () => {
        expect(wrongPaths(undefined, 'other')).toContain('defaultLink');
    });

    it('asks for at least one thing to do', () => {
        expect(wrongPaths(undefined)).toEqual(['aiClass.lessons']);
        expect(wrongPaths(picked({ lessons: [] }))).toEqual(['aiClass.lessons']);
        expect(wrongPaths(picked({ lessons: [gone] }))).toEqual(['aiClass.lessons']);
    });

    it('waits for a topic still being prepared, and does not drop a failed one unsaid', () => {
        const lesson = { slideId: 'slide-1', title: 'Speed', minutes: 5 };
        for (const status of ['PREPARING', 'FAILED', 'REJECTED']) {
            expect(wrongPaths(picked({ lessons: [lesson, topic(status)] }))).toEqual([
                'aiClass.lessons',
            ]);
        }
    });

    it('does not ask anything of a class that is being given: it can no longer be changed', () => {
        expect(wrongPaths(picked({ lessons: [gone], locked: true }))).toEqual([]);
        expect(wrongPaths(picked({ lessons: [gone], locked: false }))).toEqual(['aiClass.lessons']);
    });
});
