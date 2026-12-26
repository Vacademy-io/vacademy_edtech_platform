/**
 * Settings → Journey status → Where a learner can move next: per status, the statuses staff can
 * choose from it. Nothing ticked = any status, so nothing changes until staff tick one. The server
 * applies the same rule to single and bulk changes and to Start re-entry; automatic changes
 * (pauses, long break, At Risk check) are not limited. Also: statuses with no next action date.
 */
import { useTranslation } from 'react-i18next';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { JourneyStatusBadge } from '@/components/shared/journey-status-badge';
import {
    canMoveJourneyStatus,
    findJourneyStatus,
    type JourneyStatusDef,
    type JourneyStatusSettings,
} from '@/services/journey-status';

const Tick = ({
    id,
    label,
    checked,
    onChange,
    disabled,
}: {
    id: string;
    label: string;
    checked: boolean;
    onChange: (on: boolean) => void;
    disabled?: boolean;
}) => (
    <div className="flex items-center gap-2">
        <Checkbox
            id={id}
            checked={checked}
            onCheckedChange={(v) => onChange(v === true)}
            disabled={disabled}
        />
        <Label htmlFor={id} className="cursor-pointer text-body font-normal text-neutral-700">
            {label}
        </Label>
    </div>
);

export const NextStatusSection = ({
    settings,
    onChange,
    onNoDateChange,
    disabled,
}: {
    settings: JourneyStatusSettings;
    onChange: (next: Record<string, string[]>) => void;
    onNoDateChange: (next: string[]) => void;
    disabled?: boolean;
}) => {
    const { t } = useTranslation('settingsJourneyStatus');
    const { statuses } = settings;
    const value = settings.next_statuses ?? {};
    const noDate = settings.no_next_action_date ?? [];
    const chosenFrom = (s: JourneyStatusDef) =>
        statuses.filter((x) => x.key !== s.key && value[s.key]?.includes(x.key));
    const toggle = (from: string, to: string, on: boolean) => {
        const rest = (value[from] ?? []).filter((k) => k !== to);
        onChange({ ...value, [from]: on ? [...rest, to] : rest });
    };

    // A pause that ends moves the learner by itself: say so when staff could not make that move.
    const pause = findJourneyStatus(settings, settings.status_on_pause);
    const resume = findJourneyStatus(settings, settings.status_on_resume);
    const resumeSkips = pause && resume && !canMoveJourneyStatus(settings, pause.key, resume.key);

    return (
        <section className="space-y-4" aria-labelledby="journey-next-title">
            <div>
                <h3
                    id="journey-next-title"
                    className="text-subtitle font-semibold text-neutral-800"
                >
                    {t('next.title')}
                </h3>
                <p className="text-caption text-neutral-500">{t('next.hint')}</p>
            </div>
            <ul className="divide-y divide-neutral-100 rounded-lg border border-neutral-200">
                {statuses.map((s) => {
                    const chosen = chosenFrom(s);
                    return (
                        <li
                            key={s.key}
                            className="grid grid-cols-1 gap-3 p-3 md:grid-cols-12 md:items-start"
                        >
                            <div className="space-y-1 md:col-span-4">
                                <JourneyStatusBadge def={s} />
                                <p className="text-caption text-neutral-500">
                                    {chosen.length
                                        ? t('next.only', {
                                              statuses: chosen.map((x) => x.label).join(', '),
                                          })
                                        : t('next.any')}
                                </p>
                            </div>
                            <div
                                role="group"
                                aria-label={t('next.from', { status: s.label })}
                                className="flex flex-wrap gap-x-5 gap-y-2 md:col-span-8"
                            >
                                {statuses
                                    .filter((x) => x.key !== s.key)
                                    .map((x) => (
                                        <Tick
                                            key={x.key}
                                            id={`journey-next-${s.key}-${x.key}`}
                                            label={x.label}
                                            checked={value[s.key]?.includes(x.key) ?? false}
                                            onChange={(on) => toggle(s.key, x.key, on)}
                                            disabled={disabled}
                                        />
                                    ))}
                            </div>
                        </li>
                    );
                })}
            </ul>
            {resumeSkips && (
                <p className="text-caption text-warning-700">
                    {t('next.resumeWarning', { pause: pause.label, resume: resume.label })}
                </p>
            )}
            <div className="space-y-2">
                <p className="text-body font-semibold text-neutral-700">{t('next.noDate')}</p>
                <div
                    role="group"
                    aria-label={t('next.noDate')}
                    className="flex flex-wrap gap-x-5 gap-y-2"
                >
                    {statuses.map((s) => (
                        <Tick
                            key={s.key}
                            id={`journey-no-date-${s.key}`}
                            label={s.label}
                            checked={noDate.includes(s.key)}
                            onChange={(on) =>
                                onNoDateChange(
                                    on ? [...noDate, s.key] : noDate.filter((k) => k !== s.key)
                                )
                            }
                            disabled={disabled}
                        />
                    ))}
                </div>
            </div>
        </section>
    );
};
