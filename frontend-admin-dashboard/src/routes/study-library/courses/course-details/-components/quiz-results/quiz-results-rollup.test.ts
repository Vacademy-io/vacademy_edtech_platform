import { describe, expect, it } from 'vitest';
import type { QuizOverviewRow } from '../../-types/quiz-results-types';
import { buildGroups, matchesScope, chapterKeyOf, moduleKeyOf } from './quiz-results-rollup';

const quiz = (over: Partial<QuizOverviewRow>): QuizOverviewRow => ({
    slideId: 's',
    quizSlideId: 'q',
    title: 'Quiz',
    slideStatus: 'PUBLISHED',
    subjectName: 'Physics',
    moduleName: 'Mechanics',
    chapterId: 'ch1',
    chapterName: 'Motion',
    questionCount: 5,
    totalMarks: 5,
    passPercentage: 40,
    timeLimitInMinutes: null,
    attemptedLearners: 0,
    enrolledLearners: 10,
    totalAttempts: 0,
    avgScorePercent: null,
    accuracyPercent: null,
    correctResponses: 0,
    wrongResponses: 0,
    skippedResponses: 0,
    ungradedResponses: 0,
    passedLearners: null,
    avgTimeSeconds: null,
    lastAttemptAtEpochMillis: null,
    ...over,
});

describe('quiz results depth roll-up', () => {
    const rows = [
        quiz({ slideId: 'a', title: 'A', attemptedLearners: 10, avgScorePercent: 80, passedLearners: 9 }),
        quiz({ slideId: 'b', title: 'B', attemptedLearners: 5, avgScorePercent: 30, passedLearners: 1 }),
        quiz({ slideId: 'c', title: 'C' }),
        quiz({ slideId: 'd', chapterId: 'ch2', chapterName: 'Force', attemptedLearners: 10, avgScorePercent: 60 }),
    ];

    it('weights the average by learners, not by quiz count', () => {
        const [motion] = buildGroups(rows, 'CHAPTER');
        // (80*10 + 30*5) / 15 = 63.33, not (80+30)/2 = 55
        expect(motion!.avgScorePercent).toBeCloseTo(63.33, 1);
        expect(motion!.quizCount).toBe(3);
        expect(motion!.quizzesNotStarted).toBe(1);
        expect(motion!.weakestQuizTitle).toBe('B');
        expect(motion!.passedLearners).toBe(10);
        expect(motion!.passMarkAttempts).toBe(15);
        // 15 attempted of 3 quizzes x 10 learners
        expect(motion!.participationPercent).toBeCloseTo(50, 5);
    });

    it('rolls chapters up into the module', () => {
        const groups = buildGroups(rows, 'MODULE');
        expect(groups).toHaveLength(1);
        expect(groups[0]!.quizCount).toBe(4);
        expect(groups[0]!.avgScorePercent).toBeCloseTo((800 + 150 + 600) / 25, 5);
    });

    it('does not merge same-named modules across subjects', () => {
        const other = quiz({ subjectName: 'Maths', moduleName: 'Mechanics', chapterId: 'x' });
        expect(moduleKeyOf(other)).not.toBe(moduleKeyOf(rows[0]!));
        expect(buildGroups([...rows, other], 'MODULE')).toHaveLength(2);
    });

    it('leaves a group with no attempts without a score', () => {
        const [g] = buildGroups([quiz({})], 'SUBJECT');
        expect(g!.avgScorePercent).toBeNull();
        expect(g!.passedLearners).toBeNull();
    });

    it('scopes quizzes to a chosen chapter', () => {
        const scope = { chapter: chapterKeyOf(rows[3]!) };
        expect(rows.filter((r) => matchesScope(r, scope)).map((r) => r.slideId)).toEqual(['d']);
    });
});
