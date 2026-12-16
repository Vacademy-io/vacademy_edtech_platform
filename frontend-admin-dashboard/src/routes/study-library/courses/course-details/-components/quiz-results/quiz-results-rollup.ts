import type { QuizOverviewRow } from '../../-types/quiz-results-types';

/**
 * Depth roll-up for the Quiz Results tab.
 *
 * The overview endpoint already returns one graded row per quiz, each carrying its
 * subject / module / chapter. Rolling up is therefore a pure grouping of those rows —
 * no new request, and the grading rules (latest attempt only, graded on read, ungraded
 * left out) are inherited rather than re-implemented.
 */

export type DepthLevel = 'SUBJECT' | 'MODULE' | 'CHAPTER' | 'QUIZ';

export const DEPTH_LEVELS: DepthLevel[] = ['SUBJECT', 'MODULE', 'CHAPTER', 'QUIZ'];

/** The path chosen so far while drilling down. `undefined` = not narrowed at that level. */
export interface DepthScope {
    subject?: string;
    module?: string;
    chapter?: string;
}

/** Marks a quiz not placed under that level; kept distinct from a real empty-string name. */
export const UNMAPPED = '__unmapped__';

export const subjectKeyOf = (quiz: QuizOverviewRow): string => quiz.subjectName?.trim() || UNMAPPED;

/** Module names repeat across subjects, so a module is identified by its subject too. */
export const moduleKeyOf = (quiz: QuizOverviewRow): string =>
    `${subjectKeyOf(quiz)}\u0001${quiz.moduleName?.trim() || UNMAPPED}`;

/** Chapter id when mapped, otherwise the name under its module (never merges two modules). */
export const chapterKeyOf = (quiz: QuizOverviewRow): string =>
    quiz.chapterId ?? `${moduleKeyOf(quiz)}\u0001${quiz.chapterName?.trim() || UNMAPPED}`;

export const matchesScope = (quiz: QuizOverviewRow, scope: DepthScope): boolean =>
    (scope.subject === undefined || subjectKeyOf(quiz) === scope.subject) &&
    (scope.module === undefined || moduleKeyOf(quiz) === scope.module) &&
    (scope.chapter === undefined || chapterKeyOf(quiz) === scope.chapter);

export interface DepthGroup {
    key: string;
    level: Exclude<DepthLevel, 'QUIZ'>;
    /** Real name, or null when these quizzes are not placed under this level. */
    name: string | null;
    /** Where the group sits, for the secondary line ("Subject › Module"). */
    parentPath: string[];
    scope: DepthScope;

    quizCount: number;
    quizzesNotStarted: number;
    questionCount: number;
    enrolledLearners: number;
    /** attempted (learner, quiz) pairs. */
    attemptedPairs: number;
    /** attempted pairs / (quizzes x enrolled), as a %. */
    participationPercent: number | null;
    /** mean of every learner-quiz score in the group, as a %. null when nothing attempted. */
    avgScorePercent: number | null;
    passedLearners: number | null;
    /** learners (pairs) who sat a quiz that has a pass mark — the denominator for passed. */
    passMarkAttempts: number;
    weakestQuizTitle: string | null;
    weakestQuizScore: number | null;
    quizzesNeedingAttention: number;
    lastAttemptAtEpochMillis: number | null;
}

const NEEDS_ATTENTION_BELOW = 50;

interface Accumulator {
    group: DepthGroup;
    scoreWeighted: number;
    scoreWeight: number;
    passed: number;
    hasPassMark: boolean;
}

export const buildGroups = (
    quizzes: QuizOverviewRow[],
    level: Exclude<DepthLevel, 'QUIZ'>
): DepthGroup[] => {
    const groups = new Map<string, Accumulator>();

    for (const quiz of quizzes) {
        const key =
            level === 'SUBJECT'
                ? subjectKeyOf(quiz)
                : level === 'MODULE'
                  ? moduleKeyOf(quiz)
                  : chapterKeyOf(quiz);

        let acc = groups.get(key);
        if (!acc) {
            const name =
                level === 'SUBJECT'
                    ? quiz.subjectName
                    : level === 'MODULE'
                      ? quiz.moduleName
                      : quiz.chapterName;
            const parentPath =
                level === 'SUBJECT'
                    ? []
                    : level === 'MODULE'
                      ? [quiz.subjectName]
                      : [quiz.subjectName, quiz.moduleName];
            acc = {
                group: {
                    key,
                    level,
                    name: name?.trim() || null,
                    parentPath: parentPath.filter((part): part is string => !!part?.trim()),
                    scope:
                        level === 'SUBJECT'
                            ? { subject: key }
                            : level === 'MODULE'
                              ? { module: key }
                              : { chapter: key },
                    quizCount: 0,
                    quizzesNotStarted: 0,
                    questionCount: 0,
                    enrolledLearners: 0,
                    attemptedPairs: 0,
                    participationPercent: null,
                    avgScorePercent: null,
                    passedLearners: null,
                    passMarkAttempts: 0,
                    weakestQuizTitle: null,
                    weakestQuizScore: null,
                    quizzesNeedingAttention: 0,
                    lastAttemptAtEpochMillis: null,
                },
                scoreWeighted: 0,
                scoreWeight: 0,
                passed: 0,
                hasPassMark: false,
            };
            groups.set(key, acc);
        }

        const g = acc.group;
        g.quizCount += 1;
        g.questionCount += quiz.questionCount;
        g.enrolledLearners = Math.max(g.enrolledLearners, quiz.enrolledLearners);
        g.attemptedPairs += quiz.attemptedLearners;
        if (quiz.attemptedLearners === 0) g.quizzesNotStarted += 1;

        if (quiz.avgScorePercent !== null && quiz.attemptedLearners > 0) {
            acc.scoreWeighted += quiz.avgScorePercent * quiz.attemptedLearners;
            acc.scoreWeight += quiz.attemptedLearners;
            if (g.weakestQuizScore === null || quiz.avgScorePercent < g.weakestQuizScore) {
                g.weakestQuizScore = quiz.avgScorePercent;
                g.weakestQuizTitle = quiz.title;
            }
            if (quiz.avgScorePercent < NEEDS_ATTENTION_BELOW) g.quizzesNeedingAttention += 1;
        }

        if (quiz.passedLearners !== null) {
            acc.hasPassMark = true;
            acc.passed += quiz.passedLearners;
            g.passMarkAttempts += quiz.attemptedLearners;
        }

        if (
            quiz.lastAttemptAtEpochMillis !== null &&
            (g.lastAttemptAtEpochMillis === null ||
                quiz.lastAttemptAtEpochMillis > g.lastAttemptAtEpochMillis)
        ) {
            g.lastAttemptAtEpochMillis = quiz.lastAttemptAtEpochMillis;
        }
    }

    return Array.from(groups.values()).map(({ group, scoreWeighted, scoreWeight, passed, hasPassMark }) => {
        const slots = group.quizCount * group.enrolledLearners;
        return {
            ...group,
            participationPercent: slots > 0 ? (group.attemptedPairs * 100) / slots : null,
            avgScorePercent: scoreWeight > 0 ? scoreWeighted / scoreWeight : null,
            passedLearners: hasPassMark ? passed : null,
        };
    });
};
