import { CheckCircle } from '@phosphor-icons/react';
import type { FindValue, FindWhy } from '../../-services/blog-topics-api';

/**
 * Why a topic was picked: what it is worth, its reasons, who it competes with
 * and the topics it beat. Shown by Find topics and under each Blog engine run.
 */

const money = (v: number, currency?: string | null) => {
    const cur = (currency || 'INR').toUpperCase();
    try {
        return new Intl.NumberFormat(cur === 'INR' ? 'en-IN' : undefined, {
            style: 'currency',
            currency: cur,
            maximumFractionDigits: 0,
        }).format(v);
    } catch {
        return `${cur} ${Math.round(v).toLocaleString()}`;
    }
};

export const ValueBox = ({ value }: { value: FindValue }) => (
    <div className="rounded-xl border border-emerald-100 bg-emerald-50/50 p-4">
        <p className="text-xs font-medium uppercase tracking-wide text-emerald-700">Worth to you</p>
        {value.monthly != null ? (
            <>
                <p className="mt-1 text-xl font-semibold text-neutral-800">
                    About {money(value.monthly, value.currency)} a month
                </p>
                <p className="mt-0.5 text-sm text-neutral-600">
                    About {value.leads} enquiries a month for {value.course}, about {value.students}{' '}
                    of them becoming students
                </p>
            </>
        ) : (
            <p className="mt-1 text-xl font-semibold text-neutral-800">
                About {money(value.per_lead, value.currency)} per enquiry
            </p>
        )}
        <p className="mt-1 text-xs text-neutral-500">
            From your own numbers: one student{' '}
            {value.value_from === 'paid' ? 'pays' : 'is priced at'}{' '}
            {money(value.student_value, value.currency)}, and about 1 in{' '}
            {Math.round(1 / value.rate)}{' '}
            {value.rate_from === 'course'
                ? `enquiries for ${value.course}`
                : 'of all your enquiries'}{' '}
            becomes a student. Enquiry rates are estimates.
        </p>
    </div>
);

export const TopicWhy = ({ why }: { why: FindWhy }) => (
    <div className="space-y-4">
                {why.value && <ValueBox value={why.value} />}

                {why.reasons.length > 0 && (
                    <div>
                        <p className="text-sm font-medium text-neutral-800">Why this topic</p>
                        <ul className="mt-1.5 space-y-1">
                            {why.reasons.map((r) => (
                                <li key={r} className="flex gap-2 text-sm text-neutral-700">
                                    <CheckCircle
                                        weight="fill"
                                        className="mt-0.5 size-4 shrink-0 text-emerald-500"
                                    />
                                    {r}
                                </li>
                            ))}
                        </ul>
                    </div>
                )}

                {(why.competing_with ?? []).length > 0 && (
                    <div>
                        <p className="text-sm font-medium text-neutral-800">Competing with</p>
                        <ul className="mt-1.5 space-y-1">
                            {(why.competing_with ?? []).map((r) => (
                                <li key={r.name} className="text-sm text-neutral-700">
                                    {r.name}
                                    {r.rating != null && (
                                        <span className="text-neutral-500">
                                            {' '}
                                            · {r.rating}★ ({(r.reviews ?? 0).toLocaleString()} reviews)
                                        </span>
                                    )}
                                    {r.rank != null && (
                                        <span className="text-neutral-500">
                                            {' '}
                                            · ranks #{r.rank} for this today
                                        </span>
                                    )}
                                    {r.source === 'leads' && (
                                        <span className="text-neutral-500">
                                            {' '}
                                            · your leads mention them
                                        </span>
                                    )}
                                </li>
                            ))}
                        </ul>
                    </div>
                )}

                {why.versus.length > 0 && (
                    <div>
                        <p className="text-sm font-medium text-neutral-800">Chosen over</p>
                        <ul className="mt-1.5 space-y-1">
                            {why.versus.map((v) => (
                                <li key={v.id} className="text-sm text-neutral-600">
                                    <span className="text-neutral-800">{v.title}</span>
                                    <span className="text-neutral-500"> · {v.lost_on}</span>
                                </li>
                            ))}
                        </ul>
                    </div>
                )}

                {why.context && (
                    <p className="rounded-lg bg-primary-50/50 p-3 text-xs text-neutral-700">
                        <span className="font-medium text-neutral-800">From your context: </span>
                        {why.context}
                    </p>
                )}

                {why.plan && (
                    <p className="rounded-lg bg-neutral-50 p-3 text-xs text-neutral-600">
                        <span className="font-medium text-neutral-700">Your growth plan: </span>
                        {why.plan}
                    </p>
                )}
    </div>
);
