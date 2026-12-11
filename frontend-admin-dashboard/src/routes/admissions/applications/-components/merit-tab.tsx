/** Everybody who wants one course, best first, and the decision on each of them. */
import { useMemo, useState } from 'react';
import type { ColumnDef } from '@tanstack/react-table';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import { DecisionBadge } from '@/components/shared/applications/application-badges';
import {
    applicationNumber,
    canDecideOn,
    courseName,
    seatsLeft,
    useMeritList,
    type ApplicationIntake,
    type MeritRow,
    type StaffDecision,
} from '@/components/shared/applications/applications';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { ReportLeadName } from '@/routes/audience-manager/reports/-components/report-lead-name';
import { DecideDialog } from './decide-dialog';
import { nextInLine } from './next-in-line';
import { selectColumn } from './select-column';

const DECISIONS: StaffDecision[] = ['OFFERED', 'WAITLISTED', 'NOT_SELECTED', 'PENDING'];

export function MeritTab({
    intake,
    course,
}: {
    intake: ApplicationIntake;
    course?: ApplicationIntake['programmes'][number];
}) {
    const { t } = useTranslation('applications');
    const terms = instituteTerms();
    const [readyOnly, setReadyOnly] = useState(true);
    const [page, setPage] = useState(0);
    const [chosen, setChosen] = useState<string[]>([]);
    const [deciding, setDeciding] = useState<StaffDecision | null>(null);
    const list = useMeritList(course?.id ?? '', readyOnly, page);
    const rows = list.data?.content ?? [];
    const left = course ? seatsLeft(course) : null;
    const next = nextInLine(rows, left);

    const columns = useMemo<ColumnDef<MeritRow>[]>(
        () => [
            ...(intake.can_decide
                ? [
                      selectColumn<MeritRow>({
                          rows,
                          idOf: (r) => r.application_id,
                          canPick: canDecideOn,
                          chosen,
                          onChange: setChosen,
                          label: (r) =>
                              t('select', {
                                  name: r ? r.name ?? applicationNumber(r) : t('everyone'),
                              }),
                      }),
                  ]
                : []),
            {
                id: 'rank',
                header: t('columns.rank'),
                size: 70,
                cell: ({ row }) => (
                    <span className="text-body font-semibold tabular-nums text-neutral-900">
                        {row.original.rank ?? '—'}
                    </span>
                ),
            },
            {
                id: 'person',
                header: t('columns.applicant'),
                size: 210,
                cell: ({ row: { original: r } }) => (
                    <div className="flex min-w-0 flex-col items-start text-body">
                        <ReportLeadName lead={{ userId: r.user_id, name: r.name ?? t('noName') }} />
                        <span className="text-caption text-neutral-500">
                            {applicationNumber(r)}
                        </span>
                    </div>
                ),
            },
            {
                id: 'score',
                header: t('columns.score'),
                size: 220,
                cell: ({ row: { original: r } }) => (
                    <div className="flex flex-col">
                        <span className="text-body font-medium tabular-nums text-neutral-900">
                            {r.score === null ? t('noMarks') : `${r.score}%`}
                        </span>
                        {r.marks.length > 1 && (
                            <span className="text-caption text-neutral-500">
                                {r.marks.map((m) => `${m.step_name} ${m.percent}%`).join(' · ')}
                            </span>
                        )}
                    </div>
                ),
            },
            {
                id: 'preference',
                header: t('columns.preference'),
                size: 110,
                cell: ({ row }) => (
                    <span className="text-body tabular-nums text-neutral-700">
                        {row.original.preference}
                    </span>
                ),
            },
            {
                id: 'decision',
                header: t('columns.decision'),
                size: 220,
                cell: ({ row: { original: r } }) => (
                    <div className="flex flex-col gap-1">
                        <DecisionBadge choice={r} />
                        {!r.ready && r.current_step_name && (
                            <span className="text-caption text-neutral-500">
                                {t('atStep', { step: r.current_step_name })}
                            </span>
                        )}
                    </div>
                ),
            },
        ],
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [t, intake.can_decide, rows, chosen]
    );

    if (!course) {
        return (
            <p className="rounded-lg border border-neutral-200 bg-white p-12 text-center text-body text-neutral-500">
                {t('merit.pickCourse', { course: terms.course.toLowerCase() })}
            </p>
        );
    }

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-col gap-1">
                    <h2 className="text-title font-semibold text-neutral-900">
                        {courseName(course)}
                    </h2>
                    <p className="text-caption text-neutral-500">{t('merit.hint')}</p>
                </div>
                <div className="flex items-center gap-2">
                    <Switch
                        id="merit-ready"
                        checked={readyOnly}
                        onCheckedChange={(on) => {
                            setReadyOnly(on);
                            setPage(0);
                            setChosen([]);
                        }}
                    />
                    <Label htmlFor="merit-ready" className="cursor-pointer text-body">
                        {t('merit.readyOnly')}
                    </Label>
                </div>
            </div>
            {intake.can_decide && rows.length > 0 && (
                <div className="flex flex-wrap items-center gap-2 rounded-lg border border-neutral-200 bg-white p-3">
                    <span className="text-body text-neutral-600">
                        {t('merit.chosen', { count: chosen.length })}
                    </span>
                    {next.length > 0 && chosen.length === 0 && (
                        <MyButton buttonType="text" scale="small" onClick={() => setChosen(next)}>
                            {t('merit.selectNext', { count: next.length })}
                        </MyButton>
                    )}
                    {chosen.length > 0 &&
                        DECISIONS.map((d) => (
                            <MyButton
                                key={d}
                                buttonType={d === 'OFFERED' ? 'primary' : 'secondary'}
                                scale="small"
                                onClick={() => setDeciding(d)}
                            >
                                {t(`decide.${d}.action`)}
                            </MyButton>
                        ))}
                </div>
            )}
            {list.isError ? (
                <p className="rounded-lg border border-danger-200 bg-danger-50 p-8 text-center text-body text-danger-700">
                    {t('loadError')}
                </p>
            ) : list.data && rows.length === 0 ? (
                <p className="rounded-lg border border-neutral-200 bg-white p-12 text-center text-body text-neutral-500">
                    {t(readyOnly ? 'merit.noneReady' : 'merit.none')}
                </p>
            ) : (
                <div className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
                    <MyTable<MeritRow>
                        data={list.data}
                        columns={columns}
                        isLoading={list.isLoading}
                        error={list.error}
                        currentPage={page}
                        fillContainer
                    />
                </div>
            )}
            {(list.data?.total_pages ?? 0) > 1 && (
                <MyPagination
                    currentPage={page}
                    totalPages={list.data?.total_pages ?? 0}
                    onPageChange={(to) => {
                        setPage(to);
                        setChosen([]);
                    }}
                />
            )}
            {deciding && (
                <DecideDialog
                    decision={deciding}
                    course={course}
                    applicationIds={chosen}
                    newOffers={
                        rows.filter(
                            (r) =>
                                chosen.includes(r.application_id) &&
                                (r.decision !== 'OFFERED' || r.expired)
                        ).length
                    }
                    onClose={() => setDeciding(null)}
                    onDone={() => setChosen([])}
                />
            )}
        </div>
    );
}
