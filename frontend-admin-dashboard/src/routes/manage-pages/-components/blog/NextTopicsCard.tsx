import { useState } from 'react';
import { format } from 'date-fns';
import { ArrowsClockwise, CaretDown, CaretUp, CircleNotch } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import type { QueuedTopic } from '../../-services/blog-topics-api';
import { TopicInsights } from './TopicInsights';

/**
 * Blog engine → Next topics: the topics picked ahead (5), each with when it is
 * written and why it was picked. Nobody has to approve them: at its time the
 * engine writes it, unless someone changes it here first. Changing one sets it
 * aside and puts the next best topic of the same type in its place.
 */

const TYPE: Record<string, string> = {
    COMPARISON: 'Comparison',
    ALTERNATIVES: 'Alternatives',
    BEST_LIST: 'Best-of list',
    HOW_TO: 'How-to guide',
    TREND: 'Trend / news',
    CASE_STUDY: 'Case study',
};

const whenText = (iso: string | null) => {
    if (!iso) return 'When the engine is on';
    const d = new Date(iso);
    return Number.isNaN(d.getTime()) ? 'Next' : format(d, 'EEE d MMM, HH:mm');
};

interface NextTopicsCardProps {
    queue: QueuedTopic[];
    size: number;
    enabled: boolean;
    canManage: boolean;
    planning: boolean;
    busy: boolean;
    note?: string | null;
    onPlan: () => void;
    onChange: (topicId: string, reason: string | null) => void;
    changingId: string | null;
}

const Row = ({
    item,
    index,
    canManage,
    onChange,
    changing,
    locked,
}: {
    item: QueuedTopic;
    index: number;
    canManage: boolean;
    onChange: (reason: string | null) => void;
    changing: boolean;
    /** a post is being written now: it may be taking one of these */
    locked: boolean;
}) => {
    const [open, setOpen] = useState(false);
    const [asking, setAsking] = useState(false);
    const [reason, setReason] = useState('');
    return (
        <li className="rounded-lg border border-neutral-200 px-3 py-2.5">
            <div className="flex flex-wrap items-start justify-between gap-2">
                <div className="min-w-0">
                    <p className="text-sm font-medium text-neutral-800">
                        <span className="mr-1.5 text-neutral-400">{index + 1}.</span>
                        {item.title}
                    </p>
                    <p className="text-xs text-neutral-500">
                        {whenText(item.planned_for)}
                        {item.format && TYPE[item.format] ? ` · ${TYPE[item.format]}` : ''}
                        {item.keyword ? ` · keyword “${item.keyword}”` : ''}
                    </p>
                </div>
                {canManage && !asking && (
                    <MyButton
                        buttonType="secondary"
                        scale="small"
                        disable={changing || locked}
                        title={
                            locked
                                ? 'A post is being written now. Change a topic when it finishes.'
                                : undefined
                        }
                        onClick={() => setAsking(true)}
                    >
                        {changing ? (
                            <CircleNotch className="size-4 animate-spin" />
                        ) : (
                            <ArrowsClockwise className="size-4" />
                        )}
                        Change topic
                    </MyButton>
                )}
            </div>
            {asking && (
                <div className="mt-2 flex flex-wrap items-center gap-2">
                    <input
                        value={reason}
                        onChange={(e) => setReason(e.target.value)}
                        placeholder="Why not this one? (optional, helps the engine learn)"
                        aria-label="Why change this topic"
                        className="min-w-0 flex-1 rounded-lg border border-neutral-300 px-2.5 py-1.5 text-sm"
                    />
                    <MyButton
                        buttonType="primary"
                        scale="small"
                        disable={locked}
                        onClick={() => {
                            onChange(reason.trim() || null);
                            setAsking(false);
                            setReason('');
                        }}
                    >
                        Change it
                    </MyButton>
                    <MyButton buttonType="text" scale="small" onClick={() => setAsking(false)}>
                        Keep it
                    </MyButton>
                </div>
            )}
            {(item.why || item.research) && (
                <div className="mt-1.5">
                    <button
                        type="button"
                        className="flex items-center gap-1 text-xs font-medium text-primary-600"
                        aria-expanded={open}
                        onClick={() => setOpen((v) => !v)}
                    >
                        Why this topic{' '}
                        {open ? <CaretUp className="size-3" /> : <CaretDown className="size-3" />}
                    </button>
                    {open && (
                        <div className="mt-2">
                            <TopicInsights trail={item.research} why={item.why} />
                        </div>
                    )}
                </div>
            )}
        </li>
    );
};

export const NextTopicsCard = ({
    queue,
    size,
    enabled,
    canManage,
    planning,
    busy,
    note,
    onPlan,
    onChange,
    changingId,
}: NextTopicsCardProps) => (
    <section className="rounded-xl border border-neutral-200 bg-white p-4">
        <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
                <p className="text-sm font-semibold text-neutral-800">Next topics</p>
                <p className="mt-0.5 text-xs text-neutral-500">
                    {enabled
                        ? 'Each is written automatically at its time. Change any you do not want before then.'
                        : 'Turn the engine on to write these on its schedule. You can change any of them first.'}
                </p>
            </div>
            {canManage && queue.length < size && (
                <MyButton
                    buttonType="secondary"
                    scale="small"
                    disable={planning || busy}
                    onClick={onPlan}
                >
                    {planning ? <CircleNotch className="size-4 animate-spin" /> : null}
                    {planning
                        ? 'Picking topics…'
                        : queue.length
                          ? 'Pick more topics'
                          : 'Pick the next topics'}
                </MyButton>
            )}
        </div>
        {planning && (
            <p className="mt-3 text-sm text-neutral-600">
                Researching what your buyers search for and picking the next {size} topics. A few
                minutes; you can leave this page.
            </p>
        )}
        {!planning && note && queue.length < size && (
            <p className="mt-3 text-sm text-amber-700">{note}</p>
        )}
        {busy && !planning && queue.length > 0 && (
            <p className="mt-3 text-sm text-neutral-600">
                A post is being written now. You can change topics again when it finishes.
            </p>
        )}
        {queue.length > 0 ? (
            <ol className="mt-3 space-y-2">
                {queue.map((q, i) => (
                    <Row
                        key={q.topic_id}
                        item={q}
                        index={i}
                        canManage={canManage}
                        changing={changingId === q.topic_id}
                        locked={busy && !planning}
                        onChange={(reason) => onChange(q.topic_id, reason)}
                    />
                ))}
            </ol>
        ) : (
            !planning && (
                <p className="mt-3 text-sm text-neutral-500">
                    No topics picked yet. They are picked when the engine is turned on, after each
                    post, or now.
                </p>
            )
        )}
    </section>
);
