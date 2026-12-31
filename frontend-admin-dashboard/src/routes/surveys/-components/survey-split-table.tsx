import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import type { BreakdownResult, SectionResult } from '../-types/survey-types';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

/** A favourable share at or above this is a strength; below WEAK it is a concern. */
export const STRONG_FROM = 70;
export const WEAK_BELOW = 40;

export type Tone = 'strong' | 'weak' | 'middle' | 'none';

/** Tints a score so strong and weak spots stand out. The number is always shown as well. */
export const toneFor = (percent: number | null | undefined): Tone => {
    if (percent == null) return 'none';
    if (percent >= STRONG_FROM) return 'strong';
    if (percent < WEAK_BELOW) return 'weak';
    return 'middle';
};

const TONE_CLASS: Record<Tone, string> = {
    strong: 'bg-success-50',
    weak: 'bg-danger-50',
    middle: '',
    none: '',
};

const pct = (n: number | null | undefined) => (n == null ? '—' : `${Math.round(n)}%`);

/**
 * Results split by the answers to one question: a row per group, a column per scored
 * section. A survey can have a dozen sections, so the table scrolls sideways and keeps the
 * group names in view, instead of squeezing every column into the page width.
 */
export function SurveySplitTable({
    breakdown,
    sections,
}: {
    breakdown: BreakdownResult;
    sections: SectionResult[];
}) {
    const { t } = useTranslation('survey');
    const wide = sections.length > 5;

    return (
        <div className="flex flex-col gap-2">
            <div className="rounded-xl border border-neutral-200">
                <Table className="w-max min-w-full">
                        <TableHeader>
                            <TableRow>
                                <TableHead
                                    scope="col"
                                    className="sticky start-0 z-10 min-w-52 bg-neutral-50"
                                >
                                    {breakdown.title}
                                </TableHead>
                                {sections.map((s) => (
                                    <TableHead
                                        key={s.section_id}
                                        scope="col"
                                        className="w-32 min-w-32 max-w-32 text-end align-bottom"
                                    >
                                        {s.title}
                                    </TableHead>
                                ))}
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {breakdown.groups.map((g) => (
                                <TableRow
                                    key={g.option_id ?? g.label}
                                >
                                    <TableHead
                                        scope="row"
                                        className="h-auto py-2.5 text-body text-neutral-900 sticky start-0 z-10 min-w-52 bg-white"
                                    >
                                        <span className="block text-body font-medium text-neutral-900">
                                            {g.label}
                                        </span>
                                        {g.shown ? (
                                            <span className="block text-caption text-neutral-500">
                                                {t('results.groupResponses', { count: g.responses ?? 0 })}
                                            </span>
                                        ) : null}
                                    </TableHead>
                                    {sections.map((s) => {
                                        if (!g.shown) {
                                            return (
                                                <TableCell
                                                    key={s.section_id}
                                                    className="text-end text-caption text-neutral-500"
                                                >
                                                    {t('results.hiddenShort')}
                                                </TableCell>
                                            );
                                        }
                                        const score = g.sections?.find((x) => x.section_id === s.section_id);
                                        return (
                                            <TableCell
                                                key={s.section_id}
                                                className={cn(
                                                    'text-end text-neutral-900',
                                                    TONE_CLASS[toneFor(score?.favourable_percent)]
                                                )}
                                            >
                                                {pct(score?.favourable_percent)}
                                            </TableCell>
                                        );
                                    })}
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>
            </div>
            <p className="text-caption text-neutral-500">
                {t('results.toneKey', { strong: STRONG_FROM, weak: WEAK_BELOW })}
                {wide ? ` ${t('results.scrollHint')}` : ''}
            </p>
        </div>
    );
}
