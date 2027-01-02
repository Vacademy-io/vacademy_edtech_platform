import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { MyDropdown } from '@/components/design-system/dropdown';
import { quizResultsOverviewQueryOptions } from '../../-services/quiz-results-services';
import type { LearnerQuizScope } from '../../-types/quiz-results-types';

const clean = (value: string | null | undefined): string => value?.trim() ?? '';

/**
 * Narrows the learner roster to one part of the course: a subject, then a module in it,
 * then a chapter. Options come from the quiz list the Quiz-wise view already loads, so
 * picking a part costs no extra request until the roster itself is re-fetched.
 *
 * A level the course does not use (no subjects, say) shows no dropdown at all.
 */
export default function LearnerScopePicker({
    batchId,
    value,
    onChange,
}: {
    batchId: string;
    value: LearnerQuizScope;
    onChange: (next: LearnerQuizScope) => void;
}) {
    const { t } = useTranslation('studyLibraryQuizResultsDepth');
    const { data } = useQuery(quizResultsOverviewQueryOptions(batchId));
    const quizzes = useMemo(() => data?.quizzes ?? [], [data]);

    const subjects = useMemo(
        () => Array.from(new Set(quizzes.map((q) => clean(q.subjectName)).filter(Boolean))),
        [quizzes]
    );

    const modules = useMemo(
        () =>
            Array.from(
                new Set(
                    quizzes
                        .filter((q) => !value.subjectName || clean(q.subjectName) === value.subjectName)
                        .map((q) => clean(q.moduleName))
                        .filter(Boolean)
                )
            ),
        [quizzes, value.subjectName]
    );

    const chapters = useMemo(() => {
        const byId = new Map<string, { name: string; moduleName: string }>();
        for (const q of quizzes) {
            if (!q.chapterId || !clean(q.chapterName)) continue;
            if (value.subjectName && clean(q.subjectName) !== value.subjectName) continue;
            if (value.moduleName && clean(q.moduleName) !== value.moduleName) continue;
            byId.set(q.chapterId, { name: clean(q.chapterName), moduleName: clean(q.moduleName) });
        }
        const nameCount = new Map<string, number>();
        byId.forEach(({ name }) => nameCount.set(name, (nameCount.get(name) ?? 0) + 1));
        // A chapter name repeated under different modules needs its module to tell them apart.
        return Array.from(byId.entries()).map(([id, { name, moduleName }]) => ({
            id,
            label: (nameCount.get(name) ?? 0) > 1 && moduleName ? `${name} · ${moduleName}` : name,
        }));
    }, [quizzes, value.subjectName, value.moduleName]);

    const allSubjects = t('scope.allSubjects');
    const allModules = t('scope.allModules');
    const allChapters = t('scope.allChapters');
    const selectedChapter = chapters.find((chapter) => chapter.id === value.chapterId);

    if (subjects.length === 0 && modules.length === 0 && chapters.length === 0) return null;

    return (
        <div
            className="flex flex-wrap items-center gap-2"
            role="group"
            aria-label={t('scope.ariaLabel')}
        >
            <span className="text-caption text-neutral-500">{t('scope.label')}</span>

            {subjects.length > 0 && (
                <MyDropdown
                    currentValue={value.subjectName ?? allSubjects}
                    dropdownList={[allSubjects, ...subjects]}
                    handleChange={(next) =>
                        onChange({ subjectName: next === allSubjects ? undefined : next })
                    }
                />
            )}

            {modules.length > 0 && (
                <MyDropdown
                    currentValue={value.moduleName ?? allModules}
                    dropdownList={[allModules, ...modules]}
                    handleChange={(next) =>
                        onChange({
                            subjectName: value.subjectName,
                            moduleName: next === allModules ? undefined : next,
                        })
                    }
                />
            )}

            {chapters.length > 0 && (
                <MyDropdown
                    currentValue={selectedChapter?.label ?? allChapters}
                    dropdownList={[allChapters, ...chapters.map((chapter) => chapter.label)]}
                    handleChange={(next) =>
                        onChange({
                            subjectName: value.subjectName,
                            moduleName: value.moduleName,
                            chapterId: chapters.find((chapter) => chapter.label === next)?.id,
                        })
                    }
                />
            )}
        </div>
    );
}
