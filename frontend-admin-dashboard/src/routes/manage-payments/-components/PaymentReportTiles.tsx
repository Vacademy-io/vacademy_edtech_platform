/**
 * Step 1 of the payment reports dialog: which report. One tile per report type, each saying in a
 * sentence what lands in the mailbox. A report that is already on is shown as such and cannot be
 * picked again (each type exists once per institute, or the team would be mailed twice).
 */
import { CheckCircle } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import type { AutomationRecipe } from '@/routes/settings/-components/Automations/automation-recipes';

interface Props {
    recipes: AutomationRecipe[];
    /** Recipe ids that already have a running automation. */
    runningIds: Set<string>;
    selectedId: string | undefined;
    onSelect: (id: string) => void;
}

/** Drops the "On the schedule you pick, the admin team gets" lead-in the recipe text starts with. */
const shortText = (text: string) => {
    const t = text.replace(/^On the schedule you pick, (the admin team )?(gets )?/i, '').replace(/\.$/, '');
    return t.charAt(0).toUpperCase() + t.slice(1);
};

export function PaymentReportTiles({ recipes, runningIds, selectedId, onSelect }: Props) {
    return (
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {recipes.map((r) => {
                const running = runningIds.has(r.id);
                const selected = r.id === selectedId;
                return (
                    <button
                        key={r.id}
                        type="button"
                        disabled={running}
                        onClick={() => onSelect(r.id)}
                        className={cn(
                            'flex flex-col gap-1 rounded-lg border p-3 text-left transition-colors',
                            selected
                                ? 'border-primary-500 bg-primary-50'
                                : 'border-neutral-200 bg-white hover:border-primary-300',
                            running && 'cursor-not-allowed opacity-60'
                        )}
                    >
                        <span className="flex items-center justify-between gap-2">
                            <span className="text-subtitle font-semibold text-neutral-800">
                                {r.icon} {r.label}
                            </span>
                            {running && (
                                <span className="flex items-center gap-1 text-2xs font-semibold text-success-700">
                                    <CheckCircle size={14} weight="fill" /> On
                                </span>
                            )}
                        </span>
                        <span className="text-2xs text-neutral-500">{shortText(r.whatHappens)}</span>
                    </button>
                );
            })}
        </div>
    );
}
