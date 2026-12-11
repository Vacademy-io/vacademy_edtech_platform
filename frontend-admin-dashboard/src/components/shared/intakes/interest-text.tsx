import { useTranslation } from 'react-i18next';
import { programmeName, type LeadInterest } from './intakes';

/** First choice, "+2" for the rest, and the intake underneath. */
export function InterestCell({ interest }: { interest?: LeadInterest | null }) {
    const { t } = useTranslation('intakes');
    if (!interest) return <span className="text-caption text-neutral-400">—</span>;
    const names = interest.programmes.map(programmeName);
    return (
        <div className="flex min-w-0 flex-col" title={[...names, interest.intake_name].join('\n')}>
            <span className="truncate text-body text-neutral-700">
                {names[0] ?? t('undecided')}
                {names.length > 1 && (
                    <span className="text-caption text-neutral-500"> +{names.length - 1}</span>
                )}
            </span>
            <span className="truncate text-caption text-neutral-500">{interest.intake_name}</span>
        </div>
    );
}
