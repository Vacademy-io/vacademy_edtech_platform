import { Lock } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import type { Placement, PlanInput } from '@/services/class-planner';

export type GridBy = 'BATCH' | 'TEACHER' | 'ROOM';

interface PlanGridProps {
    input: PlanInput;
    placements: Placement[];
    by: GridBy;
    id: string;
    nameOf: (id: string) => string;
    onToggleLock: (p: Placement) => void;
}

const ownerOf = (p: Placement, by: GridBy) =>
    by === 'BATCH' ? p.batchId : by === 'TEACHER' ? p.teacherId : p.roomId ?? '';

/** One batch's, teacher's or room's week. Clicking a period locks or unlocks it. */
export function PlanGrid({ input, placements, by, id, nameOf, onToggleLock }: PlanGridProps) {
    const { t } = useTranslation('classPlanner');
    const mine = placements.filter((p) => ownerOf(p, by) === id);
    const at = (day: number, period: number) =>
        mine.find((p) => p.day === day && p.period === period);
    return (
        <div className="overflow-x-auto rounded-lg border border-neutral-200">
            <table className="w-full table-fixed border-collapse">
                <thead>
                    <tr className="bg-neutral-50">
                        <th className="w-16 p-2" />
                        {input.days.map((day) => (
                            <th
                                key={day}
                                className="w-32 p-2 text-left text-caption font-semibold text-neutral-600"
                            >
                                {t(`day.${day}`)}
                            </th>
                        ))}
                    </tr>
                </thead>
                <tbody>
                    {input.periods.map((period, pi) => (
                        <tr key={pi} className="border-t border-neutral-100">
                            <th className="p-2 text-left align-top text-caption font-normal text-neutral-500">
                                {period.start}
                                <span className="block">{period.end}</span>
                            </th>
                            {input.days.map((day, di) => {
                                const p = at(di, pi);
                                if (!p)
                                    return (
                                        <td key={day} className="p-1 align-top">
                                            <span className="block p-2 text-caption text-neutral-400">
                                                {t('make.empty')}
                                            </span>
                                        </td>
                                    );
                                const others = [
                                    by !== 'BATCH' ? nameOf(p.batchId) : null,
                                    by !== 'TEACHER' ? nameOf(p.teacherId) : null,
                                    by !== 'ROOM' && p.roomId ? nameOf(p.roomId) : null,
                                ].filter(Boolean);
                                const what = `${p.subject}, ${t(`day.${day}`)} ${period.start}`;
                                return (
                                    <td key={day} className="p-1 align-top">
                                        <button
                                            type="button"
                                            aria-pressed={p.locked}
                                            aria-label={t(p.locked ? 'make.unlock' : 'make.lock', {
                                                what,
                                            })}
                                            title={[p.subject, ...others].join('\n')}
                                            onClick={() => onToggleLock(p)}
                                            className={cn(
                                                'flex w-full min-w-0 flex-col gap-0.5 overflow-hidden rounded-md border p-2 text-left',
                                                p.locked
                                                    ? 'border-primary-400 bg-primary-50'
                                                    : 'border-neutral-200 bg-white hover:border-primary-200'
                                            )}
                                        >
                                            <span className="flex items-center gap-1 text-caption font-semibold text-neutral-700">
                                                {p.locked && (
                                                    <Lock className="shrink-0 text-primary-500" />
                                                )}
                                                <span className="truncate">{p.subject}</span>
                                            </span>
                                            {others.map((o) => (
                                                <span
                                                    key={o}
                                                    className="break-words text-caption text-neutral-500"
                                                >
                                                    {o}
                                                </span>
                                            ))}
                                        </button>
                                    </td>
                                );
                            })}
                        </tr>
                    ))}
                </tbody>
            </table>
        </div>
    );
}
