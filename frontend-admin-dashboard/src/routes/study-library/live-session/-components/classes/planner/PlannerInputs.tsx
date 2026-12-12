import { useState } from 'react';
import { Copy, Plus, Trash, X } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { cn } from '@/lib/utils';
import type { PlanBatch, PlanInput, PlanTeacher, SlotRef } from '@/services/class-planner';
import type { ClassVenue } from '@/services/class-timetable';
import { Problem, Step } from '../upload/PublishClasses';
import type { useBranches } from '../useBranches';
import {
    ALL_DAYS,
    copyNeeds,
    isPeriodOk,
    knownSubjects,
    nextPeriod,
    periodsOverlap,
    sameSubject,
    subjectsOf,
} from './plan-utils';

type Option = { value: string; label: string };

interface InputsProps {
    input: PlanInput;
    onChange: (next: PlanInput) => void;
}

const toNumber = (value: string): number | null => {
    const n = Number.parseInt(value, 10);
    return Number.isFinite(n) && n > 0 ? n : null;
};

export function WeekStep({ input, onChange }: InputsProps) {
    const { t } = useTranslation('classPlanner');
    const toggleDay = (day: string) =>
        onChange({
            ...input,
            days: input.days.includes(day)
                ? input.days.filter((d) => d !== day)
                : [...input.days, day],
            // Day indexes shift, so locks no longer point at the right day.
            locks: [],
        });
    const setPeriod = (i: number, field: 'start' | 'end', value: string) =>
        onChange({
            ...input,
            periods: input.periods.map((p, j) => (j === i ? { ...p, [field]: value } : p)),
        });
    return (
        <Step title={t('week.title')} hint={t('week.hint')}>
            <div className="flex flex-col gap-2">
                <span className="text-body text-neutral-600">{t('week.days')}</span>
                <div className="flex flex-wrap gap-2">
                    {ALL_DAYS.map((day) => {
                        const on = input.days.includes(day);
                        return (
                            <button
                                key={day}
                                type="button"
                                aria-pressed={on}
                                onClick={() => toggleDay(day)}
                                className={cn(
                                    'rounded-md border px-3 py-1 text-body',
                                    on
                                        ? 'border-primary-500 bg-primary-50 text-primary-600'
                                        : 'border-neutral-300 text-neutral-600'
                                )}
                            >
                                {t(`day.${day}`)}
                            </button>
                        );
                    })}
                </div>
            </div>
            <div className="flex flex-col gap-2">
                {input.periods.map((p, i) => (
                    <div key={i} className="flex flex-wrap items-end gap-3">
                        <span className="w-full pb-2 text-body text-neutral-700 sm:w-24">
                            {t('week.period', { n: i + 1 })}
                        </span>
                        {(['start', 'end'] as const).map((field) => (
                            <MyInput
                                key={field}
                                inputType="time"
                                label={t(`week.${field}`)}
                                input={p[field]}
                                onChangeFunction={(e) => setPeriod(i, field, e.target.value)}
                                error={isPeriodOk(p) ? null : ' '}
                                className="w-32 sm:w-32"
                            />
                        ))}
                        <MyButton
                            type="button"
                            buttonType="text"
                            layoutVariant="icon"
                            aria-label={t('week.remove', { n: i + 1 })}
                            disable={input.periods.length <= 1}
                            onClick={() =>
                                onChange({
                                    ...input,
                                    periods: input.periods.filter((_, j) => j !== i),
                                    locks: [],
                                })
                            }
                        >
                            <Trash />
                        </MyButton>
                    </div>
                ))}
                <div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        disable={input.periods.length >= 20}
                        onClick={() =>
                            onChange({
                                ...input,
                                periods: [...input.periods, nextPeriod(input.periods)],
                            })
                        }
                    >
                        <Plus /> {t('week.add')}
                    </MyButton>
                </div>
                {periodsOverlap(input.periods) && <Problem text={t('week.overlap')} />}
            </div>
        </Step>
    );
}

export function BatchesStep({
    input,
    onChange,
    batchOptions,
    teacherOptions,
    branches,
    guessedBranch,
}: InputsProps & {
    batchOptions: Option[];
    teacherOptions: Option[];
    branches: ReturnType<typeof useBranches>;
    /** Where most of each batch's students joined, by batch id. */
    guessedBranch: Record<string, string>;
}) {
    const { t } = useTranslation('classPlanner');
    const week = input.days.length * input.periods.length;
    const setBatch = (batchId: string, next: Partial<PlanBatch>) =>
        onChange({
            ...input,
            batches: input.batches.map((b) => (b.batchId === batchId ? { ...b, ...next } : b)),
        });
    const pick = (ids: string[]) =>
        onChange({
            ...input,
            batches: ids.map(
                (id) =>
                    input.batches.find((b) => b.batchId === id) ?? {
                        batchId: id,
                        name: batchOptions.find((o) => o.value === id)?.label ?? id,
                        branch: guessedBranch[id] ?? null,
                        needs: [{ subject: '', perWeek: 0, teacherIds: [] }],
                    }
            ),
        });
    // Batches added before their branch could be guessed, e.g. in a plan saved earlier.
    const unplaced = branches.hasBranches
        ? input.batches.filter((b) => !b.branch && guessedBranch[b.batchId])
        : [];
    const fillBranches = () =>
        onChange({
            ...input,
            batches: input.batches.map((b) =>
                b.branch ? b : { ...b, branch: guessedBranch[b.batchId] ?? null }
            ),
        });
    return (
        <Step title={t('batches.title')} hint={t('batches.hint')}>
            <MultiSelect
                options={batchOptions}
                selected={input.batches.map((b) => b.batchId)}
                onChange={pick}
                placeholder={t('batches.pick')}
                className="w-full sm:w-96"
            />
            {unplaced.length > 0 && (
                <div>
                    <MyButton type="button" buttonType="secondary" onClick={fillBranches}>
                        {t('batches.fillBranches', { count: unplaced.length })}
                    </MyButton>
                </div>
            )}
            {input.batches.map((b) => {
                const total = b.needs.reduce((sum, n) => sum + (n.perWeek || 0), 0);
                return (
                    <div
                        key={b.batchId}
                        className="flex flex-col gap-3 rounded-lg border border-neutral-200 p-4"
                    >
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <span className="text-subtitle font-semibold text-neutral-700">
                                {b.name}
                            </span>
                            <div className="flex items-center gap-2">
                                <span
                                    className={cn(
                                        'text-caption',
                                        total > week ? 'text-danger-600' : 'text-neutral-500'
                                    )}
                                >
                                    {t('batches.total', { count: total, slots: week })}
                                </span>
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    layoutVariant="icon"
                                    aria-label={t('batches.removeBatch', { name: b.name })}
                                    onClick={() =>
                                        pick(
                                            input.batches
                                                .map((x) => x.batchId)
                                                .filter((id) => id !== b.batchId)
                                        )
                                    }
                                >
                                    <X />
                                </MyButton>
                            </div>
                        </div>
                        <div className="flex flex-wrap items-end gap-3">
                            <MyInput
                                inputType="number"
                                label={t('batches.size')}
                                input={b.size ? String(b.size) : ''}
                                onChangeFunction={(e) =>
                                    setBatch(b.batchId, { size: toNumber(e.target.value) })
                                }
                                className="w-32 sm:w-32"
                            />
                            {branches.hasBranches && (
                                <label className="flex w-full flex-col gap-1 sm:w-64">
                                    <span className="text-subtitle font-regular">
                                        {t('batches.branch')}
                                    </span>
                                    <SearchableSelect
                                        options={[
                                            { value: '', label: t('batches.noBranch') },
                                            ...branches.options,
                                        ]}
                                        value={b.branch ?? ''}
                                        onChange={(value) =>
                                            setBatch(b.batchId, { branch: value || null })
                                        }
                                        placeholder={t('batches.noBranch')}
                                    />
                                </label>
                            )}
                        </div>
                        {b.needs.map((n, i) => {
                            const setNeed = (next: Partial<typeof n>) =>
                                setBatch(b.batchId, {
                                    needs: b.needs.map((x, j) => (j === i ? { ...x, ...next } : x)),
                                });
                            return (
                                <div key={i} className="flex flex-wrap items-end gap-3">
                                    <MyInput
                                        inputType="text"
                                        label={t('batches.subject')}
                                        inputPlaceholder={t('batches.subjectPlaceholder')}
                                        input={n.subject}
                                        onChangeFunction={(e) =>
                                            setNeed({ subject: e.target.value })
                                        }
                                        className="w-full sm:w-48"
                                    />
                                    <MyInput
                                        inputType="number"
                                        label={t('batches.perWeek')}
                                        input={n.perWeek ? String(n.perWeek) : ''}
                                        onChangeFunction={(e) =>
                                            setNeed({
                                                perWeek: Math.min(
                                                    140,
                                                    toNumber(e.target.value) ?? 0
                                                ),
                                            })
                                        }
                                        className="w-32 sm:w-32"
                                    />
                                    <label className="flex w-full flex-col gap-1 sm:w-72">
                                        <span className="text-subtitle font-regular">
                                            {t('batches.teachers')}
                                        </span>
                                        <MultiSelect
                                            options={teacherOptions}
                                            selected={n.teacherIds}
                                            onChange={(teacherIds) => setNeed({ teacherIds })}
                                            placeholder={t('batches.anyTeacher')}
                                        />
                                    </label>
                                    <MyButton
                                        type="button"
                                        buttonType="text"
                                        layoutVariant="icon"
                                        aria-label={t('batches.removeSubject', {
                                            subject: n.subject || i + 1,
                                        })}
                                        onClick={() =>
                                            setBatch(b.batchId, {
                                                needs: b.needs.filter((_, j) => j !== i),
                                            })
                                        }
                                    >
                                        <Trash />
                                    </MyButton>
                                </div>
                            );
                        })}
                        <div className="flex flex-wrap gap-2">
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                onClick={() =>
                                    setBatch(b.batchId, {
                                        needs: [
                                            ...b.needs,
                                            { subject: '', perWeek: 0, teacherIds: [] },
                                        ],
                                    })
                                }
                            >
                                <Plus /> {t('batches.addSubject')}
                            </MyButton>
                            {input.batches.length > 1 && (
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    onClick={() => onChange(copyNeeds(input, b.batchId))}
                                >
                                    <Copy /> {t('batches.copy')}
                                </MyButton>
                            )}
                        </div>
                    </div>
                );
            })}
        </Step>
    );
}

export function TeachersStep({
    input,
    onChange,
    teacherOptions,
    known,
}: InputsProps & {
    teacherOptions: Option[];
    /** Subjects each teacher already teaches, by user id. */
    known: Record<string, string[]>;
}) {
    const { t } = useTranslation('classPlanner');
    const [open, setOpen] = useState<string | null>(null);
    const subjects = subjectsOf(input).map((s) => ({ value: s, label: s }));
    const setTeacher = (userId: string, next: Partial<PlanTeacher>) =>
        onChange({
            ...input,
            teachers: input.teachers.map((x) => (x.userId === userId ? { ...x, ...next } : x)),
        });
    const pick = (ids: string[]) =>
        onChange({
            ...input,
            teachers: ids.map(
                (id) =>
                    input.teachers.find((x) => x.userId === id) ?? {
                        userId: id,
                        name: teacherOptions.find((o) => o.value === id)?.label ?? id,
                        subjects: knownSubjects(input, known[id]),
                        unavailable: [],
                    }
            ),
        });
    // Teachers added before their subjects were known, or before the batches' subjects were filled in.
    const fillable = input.teachers.filter(
        (x) => !x.subjects.length && knownSubjects(input, known[x.userId]).length
    );
    const fill = () =>
        onChange({
            ...input,
            teachers: input.teachers.map((x) =>
                x.subjects.length ? x : { ...x, subjects: knownSubjects(input, known[x.userId]) }
            ),
        });
    const toggleSlot = (teacher: PlanTeacher, slot: SlotRef) => {
        const has = teacher.unavailable.some((s) => s.day === slot.day && s.period === slot.period);
        setTeacher(teacher.userId, {
            unavailable: has
                ? teacher.unavailable.filter(
                      (s) => !(s.day === slot.day && s.period === slot.period)
                  )
                : [...teacher.unavailable, slot],
        });
    };
    return (
        <Step title={t('teachers.title')} hint={t('teachers.hint')}>
            <MultiSelect
                options={teacherOptions}
                selected={input.teachers.map((x) => x.userId)}
                onChange={pick}
                placeholder={t('teachers.pick')}
                className="w-full sm:w-96"
            />
            {Object.keys(known).length > 0 && (
                <p className="text-caption text-neutral-500">{t('teachers.knownHint')}</p>
            )}
            {fillable.length > 0 && (
                <div>
                    <MyButton type="button" buttonType="secondary" onClick={fill}>
                        {t('teachers.fill', { count: fillable.length })}
                    </MyButton>
                </div>
            )}
            {input.teachers.map((teacher) => {
                const teaches = subjects.filter((s) =>
                    teacher.subjects.some((x) => sameSubject(x, s.value))
                );
                return (
                    <div
                        key={teacher.userId}
                        className="flex flex-col gap-3 border-b border-neutral-100 pb-3 last:border-0"
                    >
                        <div className="flex flex-wrap items-end gap-3">
                            <span className="w-full pb-2 text-body font-semibold text-neutral-700 sm:w-48">
                                {teacher.name}
                            </span>
                            <label className="flex w-full flex-col gap-1 sm:w-64">
                                <span className="text-subtitle font-regular">
                                    {t('teachers.subjects')}
                                </span>
                                <MultiSelect
                                    options={subjects}
                                    selected={teaches.map((s) => s.value)}
                                    onChange={(picked) =>
                                        setTeacher(teacher.userId, { subjects: picked })
                                    }
                                    placeholder={t('teachers.subjectsPlaceholder')}
                                />
                            </label>
                            {(['maxPerWeek', 'maxPerDay'] as const).map((field) => (
                                <MyInput
                                    key={field}
                                    inputType="number"
                                    label={t(
                                        field === 'maxPerWeek'
                                            ? 'teachers.maxWeek'
                                            : 'teachers.maxDay'
                                    )}
                                    inputPlaceholder={t('teachers.noLimit')}
                                    input={teacher[field] ? String(teacher[field]) : ''}
                                    onChangeFunction={(e) =>
                                        setTeacher(teacher.userId, {
                                            [field]: toNumber(e.target.value),
                                        })
                                    }
                                    className="w-28 sm:w-28"
                                />
                            ))}
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                aria-expanded={open === teacher.userId}
                                onClick={() =>
                                    setOpen(open === teacher.userId ? null : teacher.userId)
                                }
                            >
                                {teacher.unavailable.length
                                    ? t('teachers.notFreeCount', {
                                          count: teacher.unavailable.length,
                                      })
                                    : t('teachers.notFree')}
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="text"
                                layoutVariant="icon"
                                aria-label={t('teachers.remove', { name: teacher.name })}
                                onClick={() =>
                                    pick(
                                        input.teachers
                                            .map((x) => x.userId)
                                            .filter((id) => id !== teacher.userId)
                                    )
                                }
                            >
                                <X />
                            </MyButton>
                        </div>
                        {subjects.length > 0 && !teaches.length && (
                            <p className="text-caption text-warning-700">
                                {t('teachers.noSubjects', { name: teacher.name })}
                            </p>
                        )}
                        {open === teacher.userId && (
                            <SlotPicker
                                input={input}
                                picked={teacher.unavailable}
                                onToggle={(slot) => toggleSlot(teacher, slot)}
                            />
                        )}
                    </div>
                );
            })}
        </Step>
    );
}

function SlotPicker({
    input,
    picked,
    onToggle,
}: {
    input: PlanInput;
    picked: SlotRef[];
    onToggle: (slot: SlotRef) => void;
}) {
    const { t } = useTranslation('classPlanner');
    return (
        <div className="flex flex-col gap-2">
            <p className="text-caption text-neutral-500">{t('teachers.notFreeHint')}</p>
            <div className="overflow-x-auto">
                <table className="border-separate border-spacing-1">
                    <thead>
                        <tr>
                            <th />
                            {input.days.map((day) => (
                                <th
                                    key={day}
                                    className="text-caption font-semibold text-neutral-600"
                                >
                                    {t(`day.${day}`)}
                                </th>
                            ))}
                        </tr>
                    </thead>
                    <tbody>
                        {input.periods.map((p, period) => (
                            <tr key={period}>
                                <th className="pr-2 text-left text-caption font-normal text-neutral-500">
                                    {p.start}
                                </th>
                                {input.days.map((day, d) => {
                                    const off = picked.some(
                                        (s) => s.day === d && s.period === period
                                    );
                                    return (
                                        <td key={day}>
                                            <button
                                                type="button"
                                                aria-pressed={off}
                                                aria-label={`${t(`day.${day}`)} ${p.start}`}
                                                onClick={() => onToggle({ day: d, period })}
                                                className={cn(
                                                    'size-8 rounded border',
                                                    off
                                                        ? 'border-danger-300 bg-danger-100'
                                                        : 'border-neutral-200 bg-white hover:bg-neutral-50'
                                                )}
                                            >
                                                {off ? (
                                                    <X className="mx-auto text-danger-600" />
                                                ) : null}
                                            </button>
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

export function RoomsStep({
    input,
    onChange,
    venues,
    branches,
}: InputsProps & { venues: ClassVenue[]; branches: ReturnType<typeof useBranches> }) {
    const { t } = useTranslation('classPlanner');
    const options = venues
        .filter((v) => v.id)
        .map((v) => ({
            value: v.id as string,
            label: [
                v.name,
                branches.hasBranches ? branches.nameOf(v.subOrgId) || t('rooms.anyBranch') : null,
                v.capacity ? t('rooms.capacity', { count: v.capacity }) : t('rooms.noCapacity'),
            ]
                .filter(Boolean)
                .join(' · '),
        }));
    return (
        <Step title={t('rooms.title')} hint={t('rooms.hint')}>
            {venues.length ? (
                <MultiSelect
                    options={options}
                    selected={input.rooms.map((r) => r.roomId)}
                    onChange={(ids) =>
                        onChange({
                            ...input,
                            rooms: ids.map((id) => {
                                const v = venues.find((x) => x.id === id);
                                return {
                                    roomId: id,
                                    name: v?.name ?? id,
                                    capacity: v?.capacity ?? null,
                                    branch: v?.subOrgId ?? null,
                                };
                            }),
                        })
                    }
                    placeholder={t('rooms.pick')}
                    className="w-full sm:w-96"
                />
            ) : (
                <p className="text-body text-neutral-500">{t('rooms.none')}</p>
            )}
        </Step>
    );
}
