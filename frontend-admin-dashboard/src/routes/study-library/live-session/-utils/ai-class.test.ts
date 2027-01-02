import { describe, expect, it } from 'vitest';
import type {
    AiClassDoubt,
    AiClassGivenReport,
    AiClassItem,
    AiClassLessons,
    AiClassSetup,
} from '../-services/ai-class';
import samples from './__fixtures__/ai-class-http.json';
import {
    endReasonKey,
    estimateLessons,
    heldBack,
    isAiClassLinkType,
    learnersByRank,
    moveLesson,
    needsAnswer,
    percentOf,
    pickLanguage,
    picksFromSetup,
    refreshLessons,
    refusalReason,
    refusalSentence,
    setupRequest,
    sortDoubts,
    tallyRound,
    toggleLesson,
    partsWanted,
    upsertItem,
    wholeMinutes,
    type PickedLesson,
} from './ai-class';

const lesson = (slideId: string, minutes: number | null = 5, unprepared = false): PickedLesson => ({
    slideId,
    title: slideId.toUpperCase(),
    minutes,
    unprepared,
});
const ids = (lessons: PickedLesson[]) => lessons.map((l) => l.slideId);
const item = (id: string, over: Partial<AiClassItem> = {}): AiClassItem => ({
    id,
    kind: 'topic',
    title: 'Introduction',
    language: 'en',
    spec: {},
    status: 'READY',
    error: null,
    revision: 1,
    parts: [],
    parts_wanted: 4,
    parts_ready: 4,
    minutes: 19,
    ...over,
});

describe('isAiClassLinkType', () => {
    it('knows the AI class whatever its case, and nothing else', () => {
        expect(isAiClassLinkType('ai_class')).toBe(true);
        expect(isAiClassLinkType(' AI_CLASS ')).toBe(true);
        for (const other of ['bbb', 'zoom', 'other', '', null, undefined]) {
            expect(isAiClassLinkType(other)).toBe(false);
        }
    });
});

describe('picking lessons', () => {
    it('adds at the end, and takes out what was already picked', () => {
        const two = toggleLesson([lesson('a')], lesson('b'), 8);
        expect(ids(two)).toEqual(['a', 'b']);
        expect(ids(toggleLesson(two, lesson('a'), 8))).toEqual(['b']);
    });

    it('stops at the most things a class can do, counting topics and quizzes', () => {
        const topic = { ...lesson('item:1'), itemId: '1' };
        const full = [lesson('a'), topic];
        expect(toggleLesson(full, lesson('b'), 8, 2)).toBe(full);
        // a topic does not count towards the course lessons
        expect(ids(toggleLesson(full, lesson('b'), 2))).toEqual(['a', 'item:1', 'b']);
    });

    it('takes no more than the limit, but still lets one go', () => {
        const full = [lesson('a'), lesson('b')];
        expect(toggleLesson(full, lesson('c'), 2)).toBe(full);
        expect(ids(toggleLesson(full, lesson('b'), 2))).toEqual(['a']);
    });

    it('does not count a lesson that is no longer prepared towards the limit', () => {
        const picked = [lesson('a'), lesson('gone', null, true)];
        expect(ids(toggleLesson(picked, lesson('c'), 2))).toEqual(['a', 'gone', 'c']);
    });

    it('moves a lesson one place, and not past either end', () => {
        const three = [lesson('a'), lesson('b'), lesson('c')];
        expect(ids(moveLesson(three, 2, -1))).toEqual(['a', 'c', 'b']);
        expect(ids(moveLesson(three, 0, 1))).toEqual(['b', 'a', 'c']);
        expect(moveLesson(three, 0, -1)).toBe(three);
        expect(moveLesson(three, 2, 1)).toBe(three);
    });
});

describe('estimateLessons', () => {
    it('adds up the lengths and the credits, leaving out what cannot be taught', () => {
        expect(
            estimateLessons([lesson('a', 12), lesson('b', 8), lesson('gone', 30, true)], 10)
        ).toEqual({ minutes: 20, credits: 200, partial: false });
    });

    it('says when a length is missing', () => {
        expect(estimateLessons([lesson('a', 12), lesson('b', null)], 10)).toEqual({
            minutes: 12,
            credits: 120,
            partial: true,
        });
    });

    it('is nothing for no lessons', () => {
        expect(estimateLessons([], 10)).toEqual({ minutes: 0, credits: 0, partial: false });
    });
});

describe('the saved setup', () => {
    const saved = samples.setup_get.body as unknown as AiClassSetup;

    it('comes back into the form and goes out again unchanged', () => {
        const sent = setupRequest(picksFromSetup({ ...saved, quiz_seconds: { mcq: 25 } }));
        expect(sent).toEqual({
            agenda: saved.slide_ids.map((slide_id) => ({ kind: 'lesson', slide_id })),
            assistants: [],
            wait_for_assistant: false,
            record: true,
            camera: 'off',
            show_names: false,
            // A class saved before there was a choice keeps what it had.
            answers: 'off',
            lead: 'ai',
            package_session_id: saved.package_session_id,
            language: saved.language,
            face: saved.face,
            quiz_seconds: { mcq: 25 },
        });
    });

    it('keeps a lesson that is no longer prepared in view, and does not send it', () => {
        const first = saved.slide_ids[0]!;
        const picks = picksFromSetup({
            ...saved,
            slide_ids: [first, 'gone'],
            not_ready: ['gone'],
        });
        expect(picks.lessons.map((l) => l.unprepared)).toEqual([false, true]);
        expect(setupRequest(picks).agenda).toEqual([{ kind: 'lesson', slide_id: first }]);
    });

    it('takes titles and lengths from the course, and leaves an unchanged list alone', () => {
        const { chapters } = samples.lessons.body as unknown as AiClassLessons;
        const slide = chapters.flatMap((c) => c.slides).find((s) => s.teachable)!;
        const fresh = refreshLessons([lesson(slide.slide_id, null)], chapters);
        expect(fresh).toEqual([
            {
                slideId: slide.slide_id,
                title: slide.title,
                minutes: slide.minutes,
                unprepared: false,
            },
        ]);
        expect(refreshLessons(fresh, chapters)).toBe(fresh);
        // a lesson of another course, or a topic, is not this list's to judge
        const others = [lesson('elsewhere'), { ...lesson('item:1'), itemId: '1' }];
        expect(refreshLessons(others, chapters)).toBe(others);
    });

    it('reads the whole agenda, with its topics, quizzes and assistants', () => {
        const picks = picksFromSetup({
            ...saved,
            package_session_id: null,
            agenda: [
                { kind: 'lesson', slide_id: 's1', title: 'Speed', ready: true, minutes: 5 },
                { kind: 'topic', item_id: 't1', item: item('t1') },
                { kind: 'quiz', item_id: 'q1', item: item('q1', { kind: 'quiz' }) },
            ],
            assistants: ['u1'],
            wait_for_assistant: true,
        });
        expect(ids(picks.lessons)).toEqual(['s1', 'item:t1', 'item:q1']);
        expect(estimateLessons(picks.lessons, 1).minutes).toBe(43);
        const sent = setupRequest(picks);
        expect(sent.agenda).toEqual([
            { kind: 'lesson', slide_id: 's1' },
            { kind: 'topic', item_id: 't1' },
            { kind: 'quiz', item_id: 'q1' },
        ]);
        expect(sent.assistants).toEqual(['u1']);
        expect(sent.wait_for_assistant).toBe(true);
        // A class saved before classes were recorded says nothing of it: saved again, it is recorded.
        expect(sent.record).toBe(true);
        // ... and one saved before the learners' cameras were a choice leaves them as they were.
        expect(sent.camera).toBe('off');
        expect(setupRequest(picksFromSetup({ ...saved, camera: 'required' })).camera).toBe(
            'required'
        );
        expect(setupRequest(picksFromSetup({ ...saved, record: false })).record).toBe(false);
        expect(sent).not.toHaveProperty('package_session_id');
    });

    it('keeps an item that is not ready in view, unsent, and waits for nobody', () => {
        const lessons = upsertItem([], item('t1', { status: 'PREPARING', minutes: null }));
        expect(lessons[0]).toMatchObject({ slideId: 'item:t1', unprepared: true });
        const picks = { ...picksFromSetup(saved), lessons, waitForAssistant: true };
        expect(setupRequest(picks).agenda).toEqual([]);
        expect(setupRequest(picks).wait_for_assistant).toBe(false);
        // Nor can a person lead a class nobody is assigned to.
        expect(setupRequest({ ...picks, lead: 'person' }).lead).toBe('ai');
        expect(setupRequest({ ...picks, lead: 'person', assistants: ['u1'] }).lead).toBe('person');
        const ready = upsertItem(lessons, item('t1'));
        expect(ready).toHaveLength(1);
        expect(ready[0]?.unprepared).toBe(false);
        expect(upsertItem(ready, item('t1'))).toBe(ready);
    });

    it('charges preparing by the part', () => {
        expect(partsWanted(20, 5)).toBe(4);
        expect(partsWanted(2, 5)).toBe(1);
    });

    it('knows a class that is being given, whose lessons can no longer be changed', () => {
        expect(picksFromSetup({ ...saved, locked: true }).locked).toBe(true);
        expect(picksFromSetup({ ...saved, locked: false })).not.toHaveProperty('locked');
        expect(picksFromSetup(saved)).not.toHaveProperty('locked');
        // never sent: it is the server's to say
        expect(setupRequest(picksFromSetup({ ...saved, locked: true }))).not.toHaveProperty(
            'locked'
        );
    });

    it('keeps the saved language only while the teacher offers it', () => {
        expect(pickLanguage(['en', 'hi'], 'hi')).toBe('hi');
        expect(pickLanguage(['en', 'hi'], 'kn')).toBe('en');
        expect(pickLanguage([], 'kn')).toBeUndefined();
    });
});

describe('refusalReason', () => {
    const refused = (detail: unknown) => ({ response: { status: 409, data: { detail } } });

    it('reads why the server said no, in its usual form only', () => {
        expect(refusalReason(refused({ reason: 'started', message: 'It has begun.' }))).toBe(
            'started'
        );
        expect(refusalReason(refused('It has begun.'))).toBeUndefined();
        expect(refusalReason(refused([{ msg: 'field required' }]))).toBeUndefined();
        expect(refusalReason(refused({ reason: 7 }))).toBeUndefined();
        expect(refusalReason(new Error('Network Error'))).toBeUndefined();
        expect(refusalReason(null)).toBeUndefined();
    });
});

describe('refusalSentence', () => {
    it.each([
        'setup_put_unknown_lesson',
        'setup_put_no_lessons',
        'setup_put_too_many_lessons',
        'setup_put_not_prepared',
        'report_by_a_learner',
    ] as const)('finds the server sentence in %s', (key) => {
        const sentence = refusalSentence({ response: { data: samples[key].body } });
        expect(sentence).toBeTruthy();
        expect(JSON.stringify(samples[key].body)).toContain(sentence);
    });

    it('has none for a dropped connection or a list of field errors', () => {
        expect(refusalSentence(new Error('Network Error'))).toBeUndefined();
        const fieldErrors = samples.setup_put_bad_language.body;
        expect(refusalSentence({ response: { data: fieldErrors } })).toBeUndefined();
        expect(refusalSentence(null)).toBeUndefined();
    });
});

describe('the report', () => {
    const report = samples.report_staff_after_the_class.body as unknown as AiClassGivenReport;

    it('names the endings it knows, and reads anything else as over', () => {
        expect(endReasonKey('nobody_came')).toBe('nobody_came');
        for (const reason of ['cancelled', 'rescheduled', 'credits'] as const) {
            expect(endReasonKey(reason)).toBe(reason);
        }
        expect(endReasonKey('something_new')).toBe('unknown');
        expect(endReasonKey(null)).toBe('unknown');
    });

    it('works out how a question was answered', () => {
        const tally = tallyRound(report.rounds[0]!);
        expect(tally.percentRight).toBe(67);
        expect(tally.options.map((o) => [o.count, o.percent, o.right])).toEqual([
            [2, 67, true],
            [1, 33, false],
            [0, 0, false],
        ]);
    });

    it('gives no percent right to a poll or to a question nobody answered', () => {
        const round = report.rounds[0]!;
        expect(tallyRound({ ...round, graded: false }).percentRight).toBeNull();
        const silent = tallyRound({ ...round, answered: null, correct: null, counts: null });
        expect(silent.percentRight).toBeNull();
        expect(silent.options.every((o) => o.percent === 0)).toBe(true);
    });

    it('puts unanswered doubts first, then the most voted, and drops removed ones', () => {
        const doubt = (id: string, over: Partial<AiClassDoubt>): AiClassDoubt => ({
            ...report.doubts[0]!,
            id,
            answered: false,
            passed: false,
            removed: false,
            votes: 0,
            ...over,
        });
        const sorted = sortDoubts([
            doubt('answered', { answered: true, votes: 9 }),
            doubt('quiet', {}),
            doubt('removed', { removed: true }),
            doubt('voted', { votes: 3 }),
        ]);
        expect(sorted.map((d) => d.id)).toEqual(['voted', 'quiet', 'answered']);
    });

    it('has a question whose answer was still not clear among those a person answers', () => {
        const doubt = {
            ...report.doubts[0]!,
            answered: false,
            removed: false,
            held: true,
            again: 2,
        };
        expect([needsAnswer(doubt), heldBack(doubt)]).toEqual([true, false]);
        expect(needsAnswer({ ...doubt, answered: true })).toBe(false);
    });

    it('puts a doubt the check held back last, and one nobody could check among those to answer', () => {
        const doubt = (id: string, over: Partial<AiClassDoubt>): AiClassDoubt => ({
            ...report.doubts[0]!,
            id,
            answered: false,
            passed: false,
            removed: false,
            votes: 0,
            ...over,
        });
        const held = doubt('held', { held: true, votes: 9 });
        const unchecked = doubt('unchecked', { waiting: true, votes: 1 });
        const answered = doubt('answered', { answered: true });
        const sorted = sortDoubts([held, answered, unchecked, doubt('asked', { votes: 2 })]);
        expect(sorted.map((d) => d.id)).toEqual(['asked', 'unchecked', 'answered', 'held']);
        expect([held, unchecked, answered].map(heldBack)).toEqual([true, false, false]);
        expect([held, unchecked, answered].map(needsAnswer)).toEqual([false, true, false]);
        // a report written before the check existed says nothing about it: as before
        expect(heldBack(report.doubts[0]!)).toBe(false);
    });

    it('lists learners by rank, with those who have no result last', () => {
        const [amit, chetan] = report.learners;
        const left = { ...amit!, user_id: 'left', result: null };
        expect(learnersByRank([left, chetan!, amit!]).map((l) => l.user_id)).toEqual([
            'amit',
            'chetan',
            'left',
        ]);
    });

    it('rounds time and shares sensibly', () => {
        expect(wholeMinutes(296_868)).toBe(5);
        expect(wholeMinutes(-5)).toBe(0);
        expect(percentOf(1, 0)).toBe(0);
    });
});
