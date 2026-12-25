import { describe, expect, it } from 'vitest';
import { sessionFormSchema } from './schema';

const picked = (over: Record<string, unknown> = {}) => ({
    packageSessionId: 'batch-1',
    lessons: [{ slideId: 'slide-1', title: 'Speed', minutes: 5 }],
    language: 'en',
    face: false,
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
    it('needs no link once it has a batch and a lesson', () => {
        expect(wrongPaths(picked())).toEqual([]);
    });

    it('still asks every other pasted-link platform for a link', () => {
        expect(wrongPaths(undefined, 'other')).toContain('defaultLink');
    });

    it('asks for the batch first, then for a lesson', () => {
        expect(wrongPaths(undefined)).toEqual(['aiClass.packageSessionId']);
        expect(wrongPaths(picked({ packageSessionId: '' }))).toEqual(['aiClass.packageSessionId']);
        expect(wrongPaths(picked({ lessons: [] }))).toEqual(['aiClass.lessons']);
    });

    it('does not ask a class that is being given for lessons: they can no longer be changed', () => {
        const gone = { slideId: 'x', title: 'Old', minutes: null, unprepared: true };
        expect(wrongPaths(picked({ lessons: [gone], locked: true }))).toEqual([]);
        expect(wrongPaths(picked({ lessons: [gone], locked: false }))).toEqual(['aiClass.lessons']);
        expect(wrongPaths(picked({ packageSessionId: '', locked: true }))).toEqual([
            'aiClass.packageSessionId',
        ]);
    });

    it('does not count lessons that are no longer prepared', () => {
        const gone = { slideId: 'x', title: 'Old', minutes: null, unprepared: true };
        expect(wrongPaths(picked({ lessons: [gone] }))).toEqual(['aiClass.lessons']);
    });
});
