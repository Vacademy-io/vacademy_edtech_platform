import { useRef, useState, type KeyboardEvent } from 'react';
import { Lock, LockOpen } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import type { Placement, PlanInput } from '@/services/class-planner';
import { movePlacement, ownerOf, type GridBy, type MoveProblem } from './move';

export type { GridBy } from './move';

interface PlanGridProps {
    input: PlanInput;
    placements: Placement[];
    by: GridBy;
    id: string;
    nameOf: (id: string) => string;
    onToggleLock: (p: Placement) => void;
    /** A period moved by hand: the whole new list, moved periods locked. */
    onMove: (next: Placement[]) => void;
}

/**
 * One batch's, teacher's or room's week. A period can be dragged to another slot, or picked with a click or tap
 * and then placed with a second one; a period already there swaps. Moves that would clash are refused with the
 * reason. The small lock button keeps a period where it is when planning again.
 */
export function PlanGrid({
    input,
    placements,
    by,
    id,
    nameOf,
    onToggleLock,
    onMove,
}: PlanGridProps) {
    const { t } = useTranslation('classPlanner');
    const [picked, setPicked] = useState<number | null>(null);
    const [message, setMessage] = useState('');
    const [refused, setRefused] = useState(false);
    // Set when a drag ends on a slot, so a drag dropped outside the grid quietly puts the period back.
    const dropped = useRef(false);

    const indexAt = (day: number, period: number) =>
        placements.findIndex((p) => ownerOf(p, by) === id && p.day === day && p.period === period);
    const slotName = (day: number, period: number) =>
        `${t(`day.${input.days[day]}`)} ${input.periods[period]?.start ?? ''}`;
    const pickedOk = picked !== null && ownerOf(placements[picked]!, by) === id ? picked : null;

    const reason = (p: MoveProblem) => {
        const other = 'other' in p ? p.other : null;
        return t(`move.problem.${p.kind}`, {
            name: nameOf(p.id),
            subject: other?.subject ?? '',
            batch: other ? nameOf(other.batchId) : '',
            limit: 'limit' in p ? p.limit : 0,
        });
    };
    const tryMove = (from: number, day: number, period: number) =>
        movePlacement(input, placements, from, { day, period }, by);
    const place = (from: number, day: number, period: number) => {
        const r = tryMove(from, day, period);
        dropped.current = true;
        setPicked(null);
        if (!r.ok) {
            setRefused(true);
            setMessage(
                t('move.refused', {
                    subject: placements[from]!.subject,
                    when: slotName(day, period),
                    reasons: r.problems.map(reason).join(' '),
                })
            );
            return;
        }
        if (!r.moved.length) {
            setMessage('');
            return;
        }
        setRefused(false);
        const swapped = r.moved[1] !== undefined ? placements[r.moved[1]] : undefined;
        setMessage(
            swapped
                ? t('move.swapped', {
                      subject: placements[from]!.subject,
                      other: swapped.subject,
                  })
                : t('move.moved', {
                      subject: placements[from]!.subject,
                      when: slotName(day, period),
                  })
        );
        onMove(r.placements);
    };
    const pick = (i: number) => {
        setRefused(false);
        setPicked(i);
        setMessage(
            t('move.picked', {
                subject: placements[i]!.subject,
                when: slotName(placements[i]!.day, placements[i]!.period),
            })
        );
    };
    const fits = (day: number, period: number) =>
        pickedOk !== null && tryMove(pickedOk, day, period).ok;
    const escape = (e: KeyboardEvent) => {
        if (e.key === 'Escape' && pickedOk !== null) {
            setPicked(null);
            setMessage('');
        }
    };

    return (
        <div className="flex flex-col gap-2" onKeyDown={escape}>
            <p
                aria-live="polite"
                className={cn(
                    'min-h-5 text-caption',
                    refused ? 'text-danger-600' : 'text-neutral-600'
                )}
            >
                {message}
            </p>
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
                                    const index = indexAt(di, pi);
                                    const p = index >= 0 ? placements[index]! : null;
                                    const isPicked = index >= 0 && index === pickedOk;
                                    const target = !isPicked && fits(di, pi);
                                    const drop = {
                                        onDragOver: (e: React.DragEvent) => {
                                            // Every slot takes the drop, so a refused one can say why.
                                            if (pickedOk !== null) e.preventDefault();
                                        },
                                        onDrop: (e: React.DragEvent) => {
                                            e.preventDefault();
                                            if (pickedOk !== null) place(pickedOk, di, pi);
                                        },
                                    };
                                    if (!p)
                                        return (
                                            <td key={day} className="p-1 align-top" {...drop}>
                                                {pickedOk !== null ? (
                                                    <button
                                                        type="button"
                                                        onClick={() => place(pickedOk, di, pi)}
                                                        aria-label={t('move.here', {
                                                            when: slotName(di, pi),
                                                        })}
                                                        className={cn(
                                                            'block w-full rounded-md border border-dashed p-2 text-left',
                                                            target
                                                                ? 'border-primary-400 bg-primary-50 text-primary-500'
                                                                : 'border-neutral-200 text-neutral-400'
                                                        )}
                                                    >
                                                        <span className="text-caption">
                                                            {t(
                                                                target
                                                                    ? 'move.dropHere'
                                                                    : 'make.empty'
                                                            )}
                                                        </span>
                                                    </button>
                                                ) : (
                                                    <span className="block p-2 text-caption text-neutral-400">
                                                        {t('make.empty')}
                                                    </span>
                                                )}
                                            </td>
                                        );
                                    const others = [
                                        by !== 'BATCH' ? nameOf(p.batchId) : null,
                                        by !== 'TEACHER' ? nameOf(p.teacherId) : null,
                                        by !== 'ROOM' && p.roomId ? nameOf(p.roomId) : null,
                                    ].filter(Boolean);
                                    const what = `${p.subject}, ${slotName(di, pi)}`;
                                    return (
                                        <td key={day} className="p-1 align-top" {...drop}>
                                            <div
                                                className={cn(
                                                    'relative rounded-md border',
                                                    isPicked
                                                        ? 'border-primary-500 bg-primary-100 ring-2 ring-primary-300'
                                                        : target
                                                          ? 'border-dashed border-primary-400 bg-primary-50'
                                                          : p.locked
                                                            ? 'border-primary-400 bg-primary-50'
                                                            : 'border-neutral-200 bg-white hover:border-primary-200'
                                                )}
                                            >
                                                <button
                                                    type="button"
                                                    draggable
                                                    onDragStart={(e) => {
                                                        e.dataTransfer.effectAllowed = 'move';
                                                        e.dataTransfer.setData('text/plain', what);
                                                        dropped.current = false;
                                                        pick(index);
                                                    }}
                                                    onDragEnd={() => {
                                                        setPicked(null);
                                                        if (!dropped.current) setMessage('');
                                                    }}
                                                    onClick={() =>
                                                        pickedOk === null
                                                            ? pick(index)
                                                            : isPicked
                                                              ? setPicked(null)
                                                              : place(pickedOk, di, pi)
                                                    }
                                                    aria-pressed={isPicked}
                                                    aria-label={
                                                        pickedOk !== null && !isPicked
                                                            ? t('move.swapWith', { what })
                                                            : t('move.pick', { what })
                                                    }
                                                    title={[p.subject, ...others].join('\n')}
                                                    className="flex w-full min-w-0 cursor-grab flex-col gap-0.5 overflow-hidden p-2 pr-7 text-left active:cursor-grabbing"
                                                >
                                                    <span className="truncate text-caption font-semibold text-neutral-700">
                                                        {p.subject}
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
                                                <button
                                                    type="button"
                                                    onClick={() => onToggleLock(p)}
                                                    aria-pressed={p.locked}
                                                    aria-label={t(
                                                        p.locked ? 'make.unlock' : 'make.lock',
                                                        { what }
                                                    )}
                                                    title={t(
                                                        p.locked ? 'make.unlock' : 'make.lock',
                                                        {
                                                            what,
                                                        }
                                                    )}
                                                    className={cn(
                                                        'absolute right-1 top-1 rounded p-1',
                                                        p.locked
                                                            ? 'text-primary-500'
                                                            : 'text-neutral-300 hover:text-neutral-500'
                                                    )}
                                                >
                                                    {p.locked ? <Lock /> : <LockOpen />}
                                                </button>
                                            </div>
                                        </td>
                                    );
                                })}
                            </tr>
                        ))}
                    </tbody>
                </table>
            </div>
        </div>
    );
}
