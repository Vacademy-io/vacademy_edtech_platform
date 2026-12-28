import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import {
    CLOSING_MESSAGE_MAX,
    formatCount,
    formatDay,
    useSaveLearnerStories,
    type LearnerStoriesChanges,
    type LearnerStoriesInfo,
    type YearReview,
} from '../-services/year-review';
import { StoryPreview } from './StoryPreview';

/** What the institute's learners get, with the two things an admin decides: on or off, and the last words. */
export function LearnerStories({
    review: { instituteId, learners, year },
}: {
    review: YearReview;
}) {
    const { t } = useTranslation('yearReview');
    const saved = learners.closing_message ?? '';
    // Null until the admin types: the box follows what is saved, by another admin too.
    const [draft, setDraft] = useState<string | null>(null);
    const message = draft ?? saved;
    const edited = message.trim() !== saved;
    const save = useSaveLearnerStories(instituteId);
    const messageId = useId();
    const switchId = useId();

    const submit = async (changes: LearnerStoriesChanges, done: string) => {
        try {
            await save.mutateAsync(changes);
            if (changes.closing_message !== undefined) setDraft(null);
            toast.success(done);
        } catch {
            toast.error(t('stories.saveFailed'));
        }
    };

    return (
        <section className="rounded-xl border border-neutral-200 bg-white p-6">
            <div className="flex items-start justify-between gap-6">
                <div className="min-w-0">
                    <h2 className="text-h3 font-semibold text-neutral-700">
                        <label htmlFor={switchId}>{t('stories.title')}</label>
                    </h2>
                    <p className="mt-1 max-w-prose text-subtitle text-neutral-500">
                        {t('stories.text', { school: learners.theme.name })}
                    </p>
                </div>
                <Switch
                    id={switchId}
                    checked={learners.on}
                    disabled={save.isPending}
                    onCheckedChange={(on) =>
                        void submit(
                            // Students would otherwise read another message than the preview shows.
                            on && edited ? { on, closing_message: message } : { on },
                            t(on ? 'stories.turnedOn' : 'stories.turnedOff')
                        )
                    }
                />
            </div>
            <p className="mt-3 text-subtitle text-neutral-700">
                <StoriesStatus learners={learners} />
            </p>

            <div className="mt-6 grid grid-cols-1 gap-6">
                <div>
                    <label
                        htmlFor={messageId}
                        className="text-subtitle font-semibold text-neutral-700"
                    >
                        {t('stories.message')}
                    </label>
                    <Textarea
                        id={messageId}
                        className="mt-2 max-w-prose"
                        rows={3}
                        maxLength={CLOSING_MESSAGE_MAX}
                        value={message}
                        placeholder={t('preview.defaultMessage', { year: String(year) })}
                        disabled={save.isPending}
                        onChange={(event) => setDraft(event.target.value)}
                    />
                    <div className="mt-3">
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={save.isPending || !edited}
                            onClick={() =>
                                void submit({ closing_message: message }, t('stories.messageSaved'))
                            }
                        >
                            {t('stories.saveMessage')}
                        </MyButton>
                    </div>
                </div>
                <StoryPreview learners={learners} year={year} message={message} />
            </div>
        </section>
    );
}

function StoriesStatus({ learners }: { learners: LearnerStoriesInfo }) {
    const { t } = useTranslation('yearReview');
    const { on, from, until, stories, opened } = learners;
    const count = t('stories.count', { count: stories, stories: formatCount(stories) });
    if (!on) return <>{`${count} ${t('stories.off')}`}</>;
    if (!from || !until) return <>{`${count} ${t('stories.noDates')}`}</>;

    const now = Date.now();
    // `until` is the first moment it is gone, so the last day is the one before.
    const lastDay = formatDay(new Date(until).getTime() - 1);
    const when =
        now < new Date(from).getTime()
            ? t('stories.willShow', { from: formatDay(from), until: lastDay })
            : now < new Date(until).getTime()
              ? t('stories.showing', { until: lastDay })
              : t('stories.over', { until: lastDay });
    const seen =
        opened > 0 ? t('stories.opened', { count: opened, opened: formatCount(opened) }) : '';
    return <>{[count, when, seen].filter(Boolean).join(' ')}</>;
}
