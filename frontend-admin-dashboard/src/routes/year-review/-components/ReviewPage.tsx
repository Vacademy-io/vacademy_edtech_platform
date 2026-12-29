import { useTranslation } from 'react-i18next';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { formatCount, type InstituteReview, type ReviewTheme } from '../-services/year-review';
import { Chart } from './Charts';
import { DetailedReview } from './DetailedReview';

const HEADING = 'text-h3 font-semibold text-neutral-700';

/** The institute's year for its admins: what happened, what to do about it, how it was counted. */
export function ReviewPage({
    review,
    theme,
    year,
}: {
    review: InstituteReview;
    theme: ReviewTheme;
    year: number;
}) {
    const { t } = useTranslation('yearReview');
    if (review.detail) {
        return <DetailedReview detail={review.detail} period={review.period} theme={theme} />;
    }
    return (
        <>
            <header className="flex flex-col gap-6">
                <p className="text-body text-neutral-500">
                    {t('period', { school: theme.name, period: review.period })}
                </p>
                <div
                    className="flex flex-col gap-4 rounded-xl p-6 md:flex-row md:items-center md:gap-10 md:p-10"
                    // The institute's own colours, from its record.
                    style={{ backgroundColor: theme.bg, color: theme.fg }}
                >
                    <strong className="text-6xl font-semibold md:text-8xl">
                        {review.hero.value}
                    </strong>
                    <div className="min-w-0">
                        <h2 className="text-h2 font-semibold text-inherit">{review.hero.title}</h2>
                        <p className="mt-2 max-w-prose text-subtitle text-inherit">
                            {review.hero.text}
                        </p>
                    </div>
                </div>
                <dl className="grid grid-cols-2 gap-x-6 gap-y-5 border-y border-neutral-200 py-5 lg:grid-cols-4">
                    {review.tiles.map((tile) => (
                        <div key={tile.label} className="flex flex-col-reverse justify-end">
                            <dt className="text-body text-neutral-500">{tile.label}</dt>
                            <dd className="text-h1 font-semibold text-neutral-700">{tile.value}</dd>
                        </div>
                    ))}
                </dl>
            </header>

            {review.sections.map((section) => (
                <section key={section.title}>
                    <h2 className={HEADING}>{section.title}</h2>
                    <p className="mt-1 max-w-prose text-subtitle text-neutral-500">
                        {section.text}
                    </p>
                    <div
                        className={
                            section.charts.length > 1
                                ? 'mt-5 grid grid-cols-1 gap-5 md:grid-cols-2'
                                : 'mt-5'
                        }
                    >
                        {section.charts.map((chart) => (
                            <Chart key={chart.title} chart={chart} color={theme.chart} />
                        ))}
                    </div>
                </section>
            ))}

            <section>
                <h2 className={HEADING}>{t('opportunity')}</h2>
                <div className="mt-4 flex flex-col gap-4 rounded-xl border border-neutral-200 bg-white p-6 md:flex-row md:items-center md:gap-8">
                    <strong className="text-6xl font-semibold text-neutral-700">
                        {review.opportunity.value}
                    </strong>
                    <div className="min-w-0">
                        <h3 className="text-title font-semibold text-neutral-700">
                            {review.opportunity.title}
                        </h3>
                        <p className="mt-1 max-w-prose text-subtitle text-neutral-500">
                            {review.opportunity.text}
                        </p>
                    </div>
                </div>
            </section>

            <section>
                <h2 className={HEADING}>
                    {t('next', { count: review.next.length, year: String(year + 1) })}
                </h2>
                <ol className="mt-4 divide-y divide-neutral-200 border-t border-neutral-200">
                    {review.next.map((step, index) => (
                        <li key={step.title} className="flex gap-5 py-4">
                            <span className="w-4 text-title font-semibold text-neutral-700">
                                {index + 1}
                            </span>
                            <div>
                                <h3 className="text-subtitle font-semibold text-neutral-700">
                                    {step.title}
                                </h3>
                                <p className="max-w-prose text-subtitle text-neutral-500">
                                    {step.text}
                                </p>
                            </div>
                        </li>
                    ))}
                </ol>
            </section>

            <details>
                <summary className="cursor-pointer text-subtitle font-semibold text-neutral-700">
                    {t('counted.title')}
                </summary>
                <p className="mt-3 max-w-prose text-body text-neutral-500">{review.note}</p>
                <MonthlyTable review={review} />
            </details>
        </>
    );
}

function MonthlyTable({ review }: { review: InstituteReview }) {
    const { t } = useTranslation('yearReview');
    const months = review.table[0]?.data ?? [];
    return (
        <Table className="mt-4 w-auto">
            <TableHeader>
                <TableRow>
                    <TableHead>{t('counted.month')}</TableHead>
                    {review.table.map((series) => (
                        <TableHead key={series.title} className="text-end">
                            {series.title}
                        </TableHead>
                    ))}
                </TableRow>
            </TableHeader>
            <TableBody>
                {months.map(([month], row) => (
                    <TableRow key={month}>
                        <TableCell>{month}</TableCell>
                        {review.table.map((series) => (
                            <TableCell key={series.title} className="text-end tabular-nums">
                                {formatCount(series.data[row]?.[1] ?? 0)}
                            </TableCell>
                        ))}
                    </TableRow>
                ))}
            </TableBody>
        </Table>
    );
}
