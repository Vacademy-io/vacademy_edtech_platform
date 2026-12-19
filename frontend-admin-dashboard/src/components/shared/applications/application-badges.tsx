/** How an application and each course on it are shown, the same on every screen. */
import { useTranslation } from 'react-i18next';
import { formatDate } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import {
    DECISION_TONE,
    STATE_TONE,
    courseName,
    type ApplicationChoice,
    type ApplicationState,
    type Decision,
    type Tone,
} from './applications';

const TONE: Record<Tone, string> = {
    neutral: 'bg-neutral-100 text-neutral-600',
    warning: 'bg-warning-50 text-warning-700',
    success: 'bg-success-50 text-success-700',
    info: 'bg-info-50 text-info-600',
    danger: 'bg-danger-50 text-danger-600',
};

function Badge({ tone, text }: { tone: Tone; text: string }) {
    return (
        <span
            className={cn(
                'w-fit shrink-0 rounded-full px-2.5 py-1 text-caption font-medium',
                TONE[tone]
            )}
        >
            {text}
        </span>
    );
}

export function ApplicationStateBadge({ state }: { state: ApplicationState }) {
    const { t } = useTranslation('applications');
    return <Badge tone={STATE_TONE[state] ?? 'neutral'} text={t(`state.${state}`)} />;
}

/** The decision, and for an offer how long it stands. */
export function DecisionBadge({
    choice,
}: {
    choice: { decision: Decision; offer_expires_on: string | null; expired: boolean };
}) {
    const { t } = useTranslation('applications');
    if (choice.expired) return <Badge tone="danger" text={t('state.OFFER_EXPIRED')} />;
    const until = choice.decision === 'OFFERED' ? choice.offer_expires_on : null;
    return (
        <Badge
            tone={DECISION_TONE[choice.decision]}
            text={
                until
                    ? t('offeredUntil', { date: formatDate(until) })
                    : t(`decision.${choice.decision}`)
            }
        />
    );
}

/** Courses in order of preference. Nothing is said about one that is still undecided. */
export function ChoiceList({ choices }: { choices: ApplicationChoice[] }) {
    const { t } = useTranslation('applications');
    if (choices.length === 0) return <p className="text-body text-neutral-500">{t('noCourses')}</p>;
    return (
        <ol className="flex min-w-0 flex-col gap-1.5">
            {choices.map((c, i) => (
                <li key={c.id} className="flex min-w-0 flex-wrap items-center gap-2 text-body">
                    <span className="min-w-0 text-neutral-800">
                        {choices.length > 1 && <span className="text-neutral-500">{i + 1}. </span>}
                        {courseName(c)}
                    </span>
                    {c.decision !== 'PENDING' && <DecisionBadge choice={c} />}
                </li>
            ))}
        </ol>
    );
}
