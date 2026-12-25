import { useMemo, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowClockwise, Footprints } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Progress } from '@/components/ui/progress';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { cn } from '@/lib/utils';
import {
    fetchSimAttempt,
    fetchSimRecord,
    setSimAttemptCounted,
    type SimAttemptRow,
    type SimEvent,
    type SimPart,
    type SimStep,
} from './activity-api';
import { ALL_BATCHES, BatchFilter } from './activity-shell';

const PAGE = 20;
const BLOCKS = new Set(['look', 'say', 'decide', 'point', 'amount', 'step', 'control', 'system']);
const MARKS = new Set(['good', 'unsafe', 'late', 'missed', 'info']);

type Tone = 'neutral' | 'danger' | 'warning' | 'success';

const TONE: Record<Tone, string> = {
    neutral: 'border-neutral-200 bg-neutral-50 text-neutral-600',
    danger: 'border-danger-200 bg-danger-50 text-danger-700',
    warning: 'border-warning-200 bg-warning-50 text-warning-700',
    success: 'border-success-200 bg-success-50 text-success-700',
};

function Chip({ tone = 'neutral', children }: { tone?: Tone; children: ReactNode }) {
    return (
        // Not through cn(): tailwind-merge takes the size `text-caption` for a colour and drops
        // it when the tone's text colour follows.
        <span
            className={`inline-flex shrink-0 items-center whitespace-nowrap rounded-md border px-2 py-0.5 text-caption ${TONE[tone]}`}
        >
            {children}
        </span>
    );
}

const markTone = (mark: string | null): Tone =>
    mark === 'unsafe'
        ? 'danger'
        : mark === 'late' || mark === 'missed'
          ? 'warning'
          : mark === 'good'
            ? 'success'
            : 'neutral';

/** 75_400 → "1:15". Null when the page gave no time. */
export function simClock(ms: number | null | undefined): string | null {
    if (ms == null || !Number.isFinite(ms) || ms < 0) return null;
    const total = Math.round(ms / 1000);
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    const s = String(total % 60).padStart(2, '0');
    return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${m}:${s}`;
}

/**
 * A recorded fact as one line: its `text` (what the learner typed or said) first, then
 * `key: value` pairs. `max` is the room there is; each pair gets a quarter of it.
 */
export function simFactText(value: unknown, max = 240): string {
    if (value == null) return '';
    const clip = (s: string, n: number) => (s.length > n ? `${s.slice(0, n - 1)}…` : s);
    if (typeof value !== 'object') return clip(String(value), max);
    const each = Math.max(60, Math.floor(max / 4));
    if (Array.isArray(value)) return clip(value.map((v) => simFactText(v, each)).join(', '), max);
    const entries = Object.entries(value as Record<string, unknown>).filter(
        ([, v]) => v != null && v !== ''
    );
    const said = entries.find(([k, v]) => k === 'text' && typeof v === 'string');
    const rest = entries
        .filter(([k]) => !(said && k === 'text'))
        .slice(0, 8)
        .map(([k, v]) => `${k.replace(/_/g, ' ')}: ${simFactText(v, each)}`);
    const head = said ? `“${String(said[1])}”` : '';
    return clip([head, ...rest].filter(Boolean).join(' · '), max);
}

/** One point of a path a learner steered: metres, seen from above, with the height. */
export interface SimPathPoint {
    x: number;
    z: number;
    h: number;
}

// A plain number of metres: at most six digits before the point and three after. No exponent
// form and no endless digit runs, so no span of a path can overflow into NaN or Infinity.
const PATH_NUMBER = String.raw`-?\d{1,6}(?:\.\d{1,3})?`;
const PATH_POINT = new RegExp(`^${PATH_NUMBER},${PATH_NUMBER},${PATH_NUMBER}$`);

/**
 * The path a live-control step carries in its state as `path_xzh`: "x,z,height;x,z,height;…"
 * in metres. Null unless there are 2 to 200 points and every one is three plain numbers:
 * a string in any other shape is shown as the text it is.
 */
export function simPath(state: unknown): SimPathPoint[] | null {
    if (!state || typeof state !== 'object' || Array.isArray(state)) return null;
    const raw = (state as Record<string, unknown>).path_xzh;
    if (typeof raw !== 'string' || raw.length > 2000) return null;
    const parts = raw.split(';');
    if (parts.length < 2 || parts.length > 200) return null;
    const points: SimPathPoint[] = [];
    for (const part of parts) {
        if (!PATH_POINT.test(part)) return null;
        const [x, z, h] = part.split(',').map(Number) as [number, number, number];
        points.push({ x, z, h });
    }
    return points;
}

const SKETCH = {
    width: 220,
    height: 132,
    pad: 12,
    // a path smaller than this many metres is not blown up to fill the frame
    least: 2,
    // a climb smaller than this many metres is level flight
    level: 0.5,
    // line widths from the lowest quarter of the climb to the highest
    widths: [1.5, 2.25, 3, 4],
} as const;

/** Where each point of a path falls in the drawing: one scale for both directions, centred. */
export function simPathLayout(points: SimPathPoint[]) {
    const xs = points.map((p) => p.x);
    const zs = points.map((p) => p.z);
    const hs = points.map((p) => p.h);
    const minX = Math.min(...xs);
    const minZ = Math.min(...zs);
    const spanX = Math.max(...xs) - minX;
    const spanZ = Math.max(...zs) - minZ;
    const low = Math.min(...hs);
    const high = Math.max(...hs);
    const roomX = SKETCH.width - 2 * SKETCH.pad;
    const roomZ = SKETCH.height - 2 * SKETCH.pad;
    // A hover is a knot of points a few centimetres apart: it must stay a knot, not fill the frame.
    const scale = Math.min(
        roomX / Math.max(spanX, SKETCH.least),
        roomZ / Math.max(spanZ, SKETCH.least)
    );
    const left = SKETCH.pad + (roomX - spanX * scale) / 2;
    const top = SKETCH.pad + (roomZ - spanZ * scale) / 2;
    // Centimetres of wobble in a hover are not a climb: the line must not show steps for them.
    const level = high - low < SKETCH.level;
    return {
        low,
        high,
        level,
        across: Math.max(spanX, spanZ),
        dots: points.map((p) => ({
            x: left + (p.x - minX) * scale,
            y: top + (p.z - minZ) * scale,
            // 0 = the lowest point of this path, 1 = the highest; level flight sits in between
            lift: level ? 0.5 : (p.h - low) / (high - low),
        })),
    };
}

const tenth = (v: number): number => Math.round(v * 10) / 10;

/**
 * The line of a path as one stroke per width: each stretch goes to the width of its height, a
 * thicker line being higher. The strokes are one solid colour, so where a path crosses itself or
 * its points crowd (a slow stretch, a hover) the ink cannot add up and look higher than it was.
 * A handful of elements whatever the number of points: a long attempt stays cheap to open.
 */
export function simPathStrokes(dots: { x: number; y: number; lift: number }[]): string[] {
    const strokes = SKETCH.widths.map(() => '');
    const top = SKETCH.widths.length - 1;
    for (let i = 1; i < dots.length; i++) {
        const from = dots[i - 1];
        const to = dots[i];
        if (!from || !to) continue;
        const band = Math.min(top, Math.floor(((from.lift + to.lift) / 2) * SKETCH.widths.length));
        strokes[band] += `M${tenth(from.x)} ${tenth(from.y)}L${tenth(to.x)} ${tenth(to.y)}`;
    }
    return strokes;
}

const metres = (v: number): string =>
    Math.abs(v) >= 10 ? String(Math.round(v)) : String(Math.round(v * 10) / 10);

/** The path of one live-control step, seen from above. A thicker line is higher. */
export function SimPathSketch({ points }: { points: SimPathPoint[] }) {
    const { t } = useTranslation('slideActivity');
    const { dots, low, high, level, across } = simPathLayout(points);
    const first = dots[0];
    const last = dots[dots.length - 1];
    if (!first || !last) return null;
    return (
        <figure className="flex flex-col gap-1">
            <svg
                viewBox={`0 0 ${SKETCH.width} ${SKETCH.height}`}
                width={SKETCH.width}
                height={SKETCH.height}
                role="img"
                aria-label={t('sim.path.label')}
                className="max-w-full rounded-md border border-neutral-200 bg-neutral-50"
            >
                {/* Dark neutral ink: it reads on any institute colour. */}
                {simPathStrokes(dots).map(
                    (d, band) =>
                        d && (
                            <path
                                key={band}
                                d={d}
                                fill="none"
                                className="stroke-neutral-600"
                                strokeWidth={SKETCH.widths[band]}
                                strokeLinecap="round"
                                strokeLinejoin="round"
                            />
                        )
                )}
                {/* An open ring wider than the dot: a path that ends where it began shows both,
                    and the line under the ring stays visible. */}
                <circle
                    cx={first.x}
                    cy={first.y}
                    r={5}
                    fill="none"
                    className="stroke-neutral-900"
                    strokeWidth={1.5}
                />
                <circle cx={last.x} cy={last.y} r={3} className="fill-neutral-900" />
            </svg>
            <figcaption className="text-caption text-neutral-500">
                {level
                    ? t('sim.path.captionLevel', {
                          across: metres(across),
                          height: metres((low + high) / 2),
                      })
                    : t('sim.path.caption', {
                          across: metres(across),
                          low: metres(low),
                          high: metres(high),
                      })}
            </figcaption>
        </figure>
    );
}

const when = (iso: string | null): string => {
    if (!iso) return '';
    const d = new Date(iso);
    return Number.isNaN(d.getTime())
        ? ''
        : d.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
};

/**
 * What learners did in a simulation page, for staff: every attempt step by step, and what
 * the class did as a whole. Shown on a Simulation slide, and on an HTML slide whose page
 * reports its steps (`vacademy:sim`); the page, not the app, decides what a step is.
 */
export function SimulationRecordPanel({
    slideId,
    defaultOpen = false,
    canGiveBack = false,
}: {
    slideId: string;
    defaultOpen?: boolean;
    /** Staff may stop an assessment attempt from counting, or count it again. */
    canGiveBack?: boolean;
}) {
    const { t } = useTranslation('slideActivity');
    const [open, setOpen] = useState(defaultOpen);
    const [batch, setBatch] = useState(ALL_BATCHES);
    const [shown, setShown] = useState(PAGE);
    const [attempt, setAttempt] = useState<SimAttemptRow | null>(null);
    const query = useQuery({
        queryKey: ['slide-sim-record', slideId, batch],
        queryFn: () => fetchSimRecord(slideId, batch === ALL_BATCHES ? undefined : batch),
        staleTime: 15_000,
        retry: false,
    });
    const data = query.data;
    const attempts = data?.attempts ?? [];
    // The total leaves previews out, but a preview is still a row to look at.
    const hasRecord = !!data && (data.totalAttempts > 0 || attempts.length > 0);
    const listed = attempts.filter((a) => !a.preview).length;

    return (
        <section className="rounded-lg border border-neutral-200 bg-white p-3">
            <div className="flex flex-wrap items-center gap-3">
                <span className="flex size-9 shrink-0 items-center justify-center rounded-full bg-primary-50 text-primary-500">
                    <Footprints size={20} weight="duotone" aria-hidden />
                </span>
                <div className="flex min-w-0 flex-1 flex-col">
                    <h3 className="text-subtitle font-semibold text-neutral-700">
                        {t('sim.title')}
                    </h3>
                    <p className="text-caption text-neutral-500">
                        {query.isPending
                            ? t('sim.loading')
                            : query.isError
                              ? t('sim.error')
                              : data && hasRecord
                                ? `${t('sim.learners', { n: data.learners })} · ${t('sim.attempts', { n: data.totalAttempts })}`
                                : t('sim.empty')}
                    </p>
                </div>
                {query.isError ? (
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => void query.refetch()}
                    >
                        {t('sim.retry')}
                    </MyButton>
                ) : (
                    hasRecord && (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            aria-expanded={open}
                            onClick={() => setOpen((v) => !v)}
                        >
                            {open ? t('sim.hide') : t('sim.show')}
                        </MyButton>
                    )
                )}
            </div>

            {!query.isPending && !query.isError && !hasRecord && (
                <p className="mt-2 text-caption text-neutral-500">{t('sim.emptyHint')}</p>
            )}

            {open && data && hasRecord && (
                <div className="mt-4 space-y-3">
                    <Tabs defaultValue="attempts">
                        <div className="flex flex-wrap items-center justify-between gap-2">
                            <TabsList>
                                <TabsTrigger value="attempts">{t('sim.tabs.attempts')}</TabsTrigger>
                                <TabsTrigger value="class">{t('sim.tabs.class')}</TabsTrigger>
                            </TabsList>
                            <div className="flex items-center gap-2">
                                <BatchFilter
                                    batches={data.batches}
                                    value={batch}
                                    onChange={(v) => {
                                        setBatch(v);
                                        setShown(PAGE);
                                    }}
                                />
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    disabled={query.isFetching}
                                    onClick={() => void query.refetch()}
                                >
                                    <ArrowClockwise size={16} aria-hidden />
                                    {t('sim.refresh')}
                                </MyButton>
                            </div>
                        </div>
                        <TabsContent value="attempts" className="mt-3 space-y-3">
                            <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                                {attempts.slice(0, shown).map((a) => (
                                    <li key={a.attemptId}>
                                        <AttemptButton attempt={a} onSelect={() => setAttempt(a)} />
                                    </li>
                                ))}
                            </ul>
                            {attempts.length > shown && (
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="small"
                                    onClick={() => setShown((n) => n + PAGE)}
                                >
                                    {t('sim.showMore')}
                                </MyButton>
                            )}
                            {data.totalAttempts > listed && attempts.length <= shown && (
                                <p className="text-caption text-neutral-500">
                                    {t('sim.newestOnly', {
                                        shown: listed,
                                        total: data.totalAttempts,
                                    })}
                                </p>
                            )}
                        </TabsContent>
                        <TabsContent value="class" className="mt-3">
                            <ClassSteps parts={data.parts} steps={data.steps} />
                        </TabsContent>
                    </Tabs>
                    <p className="text-caption text-neutral-500">{t('sim.selfReported')}</p>
                </div>
            )}

            {attempt && (
                <AttemptDialog
                    slideId={slideId}
                    attempt={attempt}
                    canGiveBack={canGiveBack}
                    onClose={() => setAttempt(null)}
                />
            )}
        </section>
    );
}

/** What sets an attempt apart: a preview, an assessment, or one that was given back. */
function AttemptTags({ attempt }: { attempt: SimAttemptRow }) {
    const { t } = useTranslation('slideActivity');
    return (
        <>
            {attempt.preview && <Chip>{t('sim.tag.preview')}</Chip>}
            {!attempt.preview && attempt.mode === 'ASSESSMENT' && (
                <Chip>{t('sim.tag.assessment')}</Chip>
            )}
            {attempt.counted === false && <Chip tone="warning">{t('sim.tag.notCounted')}</Chip>}
        </>
    );
}

function AttemptButton({ attempt, onSelect }: { attempt: SimAttemptRow; onSelect: () => void }) {
    const { t } = useTranslation('slideActivity');
    const clock = simClock(attempt.activeMs);
    const finished = attempt.status === 'FINISHED';
    return (
        <button
            type="button"
            onClick={onSelect}
            className="flex w-full flex-col gap-1 p-3 text-start transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
        >
            <span className="flex flex-wrap items-center gap-2">
                <span className="min-w-0 truncate text-body font-medium text-neutral-900">
                    {attempt.name || t('sim.learner')}
                </span>
                {(attempt.partLabel || attempt.part) && (
                    <span className="min-w-0 truncate text-body text-neutral-600">
                        {attempt.partLabel || attempt.part}
                    </span>
                )}
                <Chip tone={finished ? 'success' : 'neutral'}>
                    {finished
                        ? attempt.outcomeLabel || attempt.outcome || t('sim.status.FINISHED')
                        : t('sim.status.IN_PROGRESS')}
                </Chip>
                {attempt.flagged > 0 && (
                    <Chip tone="warning">{t('sim.flagged', { n: attempt.flagged })}</Chip>
                )}
                <AttemptTags attempt={attempt} />
            </span>
            <span className="text-caption text-neutral-500">
                {[
                    when(attempt.startedAt),
                    t('sim.steps', { n: attempt.steps }),
                    clock ? t('sim.time', { time: clock }) : '',
                ]
                    .filter(Boolean)
                    .join(' · ')}
            </span>
        </button>
    );
}

function ClassSteps({ parts, steps }: { parts: SimPart[]; steps: SimStep[] }) {
    const { t } = useTranslation('slideActivity');
    const byPart = useMemo(() => {
        const map = new Map<string, SimStep[]>();
        for (const s of steps) {
            const list = map.get(s.part) ?? [];
            list.push(s);
            map.set(s.part, list);
        }
        return map;
    }, [steps]);
    if (steps.length === 0) return <p className="text-body text-neutral-500">{t('sim.noSteps')}</p>;
    return (
        <div className="space-y-5">
            <p className="text-caption text-neutral-500">{t('sim.classHint')}</p>
            {parts.map((p) => {
                const rows = byPart.get(p.part) ?? [];
                if (rows.length === 0) return null;
                return (
                    <div key={p.part} className="space-y-2">
                        <div className="flex flex-wrap items-baseline gap-2">
                            <h4 className="text-body font-semibold text-neutral-900">
                                {p.partLabel || p.part || t('sim.wholeSimulation')}
                            </h4>
                            <span className="text-caption text-neutral-500">
                                {[
                                    t('sim.learners', { n: p.learners }),
                                    t('sim.attempts', { n: p.attempts }),
                                    t('sim.finished', { n: p.finished }),
                                ].join(' · ')}
                            </span>
                        </div>
                        <ul className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                            {rows.map((s) => {
                                const share =
                                    p.learners > 0 ? Math.min(1, s.learners / p.learners) : 0;
                                return (
                                    <li
                                        key={`${s.block}|${s.action}|${s.target}`}
                                        className="flex flex-wrap items-center gap-3 p-3"
                                    >
                                        <span className="flex min-w-0 flex-1 items-center gap-2">
                                            <Chip>
                                                {t(
                                                    `sim.block.${BLOCKS.has(s.block) ? s.block : 'other'}`
                                                )}
                                            </Chip>
                                            <span className="min-w-0 truncate text-body text-neutral-900">
                                                {s.label ||
                                                    [s.action, s.target]
                                                        .filter(Boolean)
                                                        .join(' · ')}
                                            </span>
                                        </span>
                                        {s.flagged > 0 && (
                                            <Chip tone="warning">
                                                {t('sim.flagged', { n: s.flagged })}
                                            </Chip>
                                        )}
                                        <span className="flex w-full items-center gap-2 sm:w-64">
                                            <Progress
                                                value={Math.round(share * 100)}
                                                className="h-2 flex-1 !bg-neutral-100"
                                                aria-hidden
                                            />
                                            <span className="shrink-0 text-caption tabular-nums text-neutral-600">
                                                {t('sim.ofLearners', {
                                                    n: s.learners,
                                                    total: p.learners,
                                                })}
                                            </span>
                                        </span>
                                    </li>
                                );
                            })}
                        </ul>
                    </div>
                );
            })}
        </div>
    );
}

function AttemptDialog({
    slideId,
    attempt,
    canGiveBack,
    onClose,
}: {
    slideId: string;
    attempt: SimAttemptRow;
    canGiveBack: boolean;
    onClose: () => void;
}) {
    const { t } = useTranslation('slideActivity');
    const queryClient = useQueryClient();
    const query = useQuery({
        queryKey: ['slide-sim-attempt', attempt.attemptId],
        queryFn: () => fetchSimAttempt(attempt.attemptId),
        staleTime: 15_000,
        retry: false,
    });
    const setCounted = useMutation({
        mutationFn: (counted: boolean) => setSimAttemptCounted(attempt.attemptId, counted),
        // Keep the button busy until the row on screen is the one the server now holds.
        onSuccess: () =>
            Promise.all([
                queryClient.invalidateQueries({
                    queryKey: ['slide-sim-attempt', attempt.attemptId],
                }),
                queryClient.invalidateQueries({ queryKey: ['slide-sim-record', slideId] }),
            ]),
        onError: () => toast.error(t('sim.countFailed')),
    });
    const row = query.data?.attempt ?? attempt;
    const counted = row.counted !== false;
    const clock = simClock(row.activeMs);
    const finished = row.status === 'FINISHED';
    const name = row.name || t('sim.learner');
    const part = row.partLabel || row.part;
    return (
        <MyDialog
            heading={part ? t('sim.attemptHeading', { name, part }) : name}
            open
            onOpenChange={(o) => {
                if (!o) onClose();
            }}
            dialogWidth="max-w-3xl"
        >
            <div className="space-y-4">
                <div className="flex flex-wrap items-center gap-2">
                    <Chip tone={finished ? 'success' : 'neutral'}>
                        {finished
                            ? row.outcomeLabel || row.outcome || t('sim.status.FINISHED')
                            : t('sim.status.IN_PROGRESS')}
                    </Chip>
                    {row.flagged > 0 && (
                        <Chip tone="warning">{t('sim.flagged', { n: row.flagged })}</Chip>
                    )}
                    <AttemptTags attempt={row} />
                    <span className="text-caption text-neutral-500">
                        {[
                            when(row.startedAt),
                            t('sim.steps', { n: row.steps }),
                            clock ? t('sim.time', { time: clock }) : '',
                        ]
                            .filter(Boolean)
                            .join(' · ')}
                    </span>
                </div>
                {canGiveBack && !row.preview && row.mode === 'ASSESSMENT' && (
                    <div className="flex flex-wrap items-center justify-between gap-3 rounded-md border border-neutral-200 bg-neutral-50 p-3">
                        <p className="min-w-0 flex-1 text-caption text-neutral-600">
                            {counted ? t('sim.countedHint') : t('sim.notCountedHint')}
                        </p>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disabled={setCounted.isPending}
                            onClick={() => setCounted.mutate(!counted)}
                        >
                            {counted ? t('sim.doNotCount') : t('sim.countAgain')}
                        </MyButton>
                    </div>
                )}
                {query.isPending ? (
                    <div className="space-y-2" role="status" aria-label={t('sim.loading')}>
                        <Skeleton className="h-10 rounded-lg" />
                        <Skeleton className="h-10 rounded-lg" />
                        <Skeleton className="h-10 rounded-lg" />
                    </div>
                ) : query.isError ? (
                    <div className="flex flex-col items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-4">
                        <p className="text-body text-danger-700">{t('sim.error')}</p>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() => void query.refetch()}
                        >
                            {t('sim.retry')}
                        </MyButton>
                    </div>
                ) : query.data.events.length === 0 ? (
                    <p className="text-body text-neutral-500">{t('sim.noEvents')}</p>
                ) : (
                    <ol className="divide-y divide-neutral-100 rounded-md border border-neutral-200">
                        {query.data.events.map((e) => (
                            <EventRow key={e.n} event={e} />
                        ))}
                    </ol>
                )}
            </div>
        </MyDialog>
    );
}

function EventRow({ event }: { event: SimEvent }) {
    const { t } = useTranslation('slideActivity');
    const system = event.block === 'system';
    // Everything that was kept: a typed answer or a reflection is read in full here.
    const fact = simFactText(event.value, 2000);
    // A steered path is drawn; the rest of the situation stays one line of text.
    const path = simPath(event.state);
    const situation =
        path && event.state && typeof event.state === 'object'
            ? Object.fromEntries(
                  Object.entries(event.state as Record<string, unknown>).filter(
                      ([k]) => k !== 'path_xzh'
                  )
              )
            : event.state;
    const moment = simFactText(situation, 160);
    const text =
        event.label || [event.action.replace(/_/g, ' '), event.target].filter(Boolean).join(' · ');
    return (
        <li className={cn('flex gap-3 p-3', system && 'bg-neutral-50')}>
            <span className="w-12 shrink-0 pt-0.5 text-caption tabular-nums text-neutral-500">
                {simClock(event.atMs) ?? ''}
            </span>
            <div className="flex min-w-0 flex-1 flex-col gap-1">
                <div className="flex flex-wrap items-center gap-2">
                    <Chip>{t(`sim.block.${BLOCKS.has(event.block) ? event.block : 'other'}`)}</Chip>
                    <span
                        className={`min-w-0 break-words text-body ${system ? 'text-neutral-600' : 'text-neutral-900'}`}
                    >
                        {text}
                    </span>
                    {event.mark && MARKS.has(event.mark) && (
                        <Chip tone={markTone(event.mark)}>{t(`sim.mark.${event.mark}`)}</Chip>
                    )}
                </div>
                {fact && <p className="break-words text-caption text-neutral-700">{fact}</p>}
                {path && <SimPathSketch points={path} />}
                {moment && (
                    <p className="break-words text-caption text-neutral-500">
                        {t('sim.moment', { state: moment })}
                    </p>
                )}
            </div>
        </li>
    );
}
