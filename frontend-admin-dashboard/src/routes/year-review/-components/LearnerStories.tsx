import { useTranslation } from 'react-i18next';
import { formatCount, formatDay, type YearReview } from '../-services/year-review';
import { StoryPreview } from './StoryPreview';

/** What the institute's learners see of their own year, and until when. Vacademy sets it up. */
export function LearnerStories({ review: { learners, year } }: { review: YearReview }) {
    const { t } = useTranslation('yearReview');
    const { on, from, until, stories, opened } = learners;
    if (!on || !from || !until || stories === 0) return null;

    const now = Date.now();
    // `until` is the first moment it is gone, so the last day is the one before.
    const lastDay = formatDay(new Date(until).getTime() - 1);
    const when =
        now < new Date(from).getTime()
            ? t('stories.willShow', { from: formatDay(from), until: lastDay })
            : now < new Date(until).getTime()
              ? t('stories.showing', { until: lastDay })
              : t('stories.over', { until: lastDay });
    const count = t('stories.count', { count: stories, stories: formatCount(stories) });
    const seen =
        opened > 0 ? t('stories.opened', { count: opened, opened: formatCount(opened) }) : '';

    return (
        <section className="rounded-xl border border-neutral-200 bg-white p-6">
            <h2 className="text-h3 font-semibold text-neutral-700">{t('stories.title')}</h2>
            <p className="mt-1 max-w-prose text-subtitle text-neutral-500">
                {t('stories.text', { school: learners.theme.name })}
            </p>
            <p className="my-3 text-subtitle text-neutral-700">
                {[count, when, seen].filter(Boolean).join(' ')}
            </p>
            <StoryPreview learners={learners} year={year} />
        </section>
    );
}
