/** Everyone who applied to the intake, how far they are, and closing the ones that ended. */
import { useEffect, useMemo, useState } from 'react';
import type { ColumnDef } from '@tanstack/react-table';
import { useTranslation } from 'react-i18next';
import { useDebounce } from 'use-debounce';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MyPagination } from '@/components/design-system/pagination';
import { MyTable } from '@/components/design-system/table';
import {
    ApplicationStateBadge,
    ChoiceList,
} from '@/components/shared/applications/application-badges';
import {
    APPLICATION_STATES,
    STATE_TONE,
    applicationNumber,
    useApplicationStates,
    useApplications,
    type Application,
    type ApplicationIntake,
    type ApplicationState,
} from '@/components/shared/applications/applications';
import { QuickViews, type QuickView } from '@/components/shared/crm-enhance';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { formatDate } from '@/lib/formatters';
import { ReportLeadName } from '@/routes/audience-manager/reports/-components/report-lead-name';
import { CloseApplicationsDialog } from './close-applications-dialog';
import { selectColumn } from './select-column';

/** Always shown, so the row of counts does not jump about; the rest only when somebody is in it. */
const ALWAYS: ApplicationState[] = ['IN_PROGRESS', 'OFFERED', 'ACCEPTED', 'ENROLLED'];

export function ApplicantsTab({
    intake,
    course,
}: {
    intake: ApplicationIntake;
    course?: ApplicationIntake['programmes'][number];
}) {
    const { t } = useTranslation('applications');
    const terms = instituteTerms();
    const [state, setState] = useState<ApplicationState>();
    const [typed, setTyped] = useState('');
    const [search] = useDebounce(typed.trim(), 300);
    const [page, setPage] = useState(0);
    const [chosen, setChosen] = useState<string[]>([]);
    const [closing, setClosing] = useState(false);
    useEffect(() => {
        setPage(0);
        setChosen([]);
    }, [state, search, course?.id]);

    const { data: counts } = useApplicationStates(intake.id, course?.id);
    const list = useApplications({
        intakeId: intake.id,
        programmeId: course?.id,
        state,
        search: search || undefined,
        pageNo: page,
    });
    const rows = list.data?.content ?? [];

    const views: QuickView[] = [
        {
            key: 'all',
            label: t('everyone'),
            count: counts && Object.values(counts).reduce((sum, n) => sum + (n ?? 0), 0),
            active: !state,
            onSelect: () => setState(undefined),
        },
        ...APPLICATION_STATES.filter((s) => ALWAYS.includes(s) || s === state || counts?.[s]).map(
            (s) => ({
                key: s,
                label: t(`state.${s}`),
                count: counts ? counts[s] ?? 0 : undefined,
                tone: STATE_TONE[s],
                active: state === s,
                onSelect: () => setState(s),
            })
        ),
    ];

    const columns = useMemo<ColumnDef<Application>[]>(
        () => [
            ...(intake.can_decide
                ? [
                      selectColumn<Application>({
                          rows,
                          idOf: (a) => a.id,
                          canPick: (a) => a.state !== 'CLOSED' && a.state !== 'COMPLETED',
                          chosen,
                          onChange: setChosen,
                          label: (a) =>
                              t('select', {
                                  name: a ? a.name ?? applicationNumber(a) : t('everyone'),
                              }),
                      }),
                  ]
                : []),
            {
                id: 'person',
                header: t('columns.applicant'),
                size: 220,
                cell: ({ row: { original: a } }) => (
                    <div className="flex min-w-0 flex-col items-start text-body">
                        <ReportLeadName
                            lead={{
                                userId: a.user_id,
                                name: a.name ?? t('noName'),
                                phone: a.mobile,
                                email: a.email,
                            }}
                        />
                        <span className="max-w-full break-words text-caption text-neutral-500">
                            {[applicationNumber(a), a.mobile || a.email]
                                .filter(Boolean)
                                .join(' · ')}
                        </span>
                    </div>
                ),
            },
            {
                id: 'courses',
                header: terms.courses,
                size: 300,
                cell: ({ row }) => <ChoiceList choices={row.original.choices} />,
            },
            {
                id: 'state',
                header: t('columns.state'),
                size: 190,
                cell: ({ row: { original: a } }) => (
                    <div className="flex flex-col gap-1">
                        <ApplicationStateBadge state={a.state} />
                        {a.current_step_name && a.state !== 'CLOSED' && (
                            <span className="text-caption text-neutral-500">
                                {t('atStep', { step: a.current_step_name })}
                            </span>
                        )}
                    </div>
                ),
            },
            {
                id: 'applied',
                header: t('columns.applied'),
                size: 130,
                cell: ({ row }) => (
                    <span className="text-body text-neutral-600">
                        {formatDate(row.original.created_at)}
                    </span>
                ),
            },
        ],
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [t, intake.can_decide, rows, chosen]
    );

    return (
        <div className="flex flex-col gap-4">
            <QuickViews views={views} />
            <div className="flex flex-wrap items-center justify-between gap-3">
                <MyInput
                    inputType="text"
                    inputPlaceholder={t('search')}
                    aria-label={t('search')}
                    input={typed}
                    onChangeFunction={(e) => setTyped(e.target.value)}
                    className="sm:w-80"
                />
                {chosen.length > 0 && (
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => setClosing(true)}
                    >
                        {t('close.action', { count: chosen.length })}
                    </MyButton>
                )}
            </div>
            {list.isError ? (
                <p className="rounded-lg border border-danger-200 bg-danger-50 p-8 text-center text-body text-danger-700">
                    {t('loadError')}
                </p>
            ) : list.data && rows.length === 0 ? (
                <p className="rounded-lg border border-neutral-200 bg-white p-12 text-center text-body text-neutral-500">
                    {state || search || course ? t('noMatch') : t('noneYet')}
                </p>
            ) : (
                <div className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
                    <MyTable<Application>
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
                    onPageChange={(next) => {
                        setPage(next);
                        setChosen([]);
                    }}
                />
            )}
            {closing && (
                <CloseApplicationsDialog
                    applicationIds={chosen}
                    onClose={() => setClosing(false)}
                    onDone={() => setChosen([])}
                />
            )}
        </div>
    );
}
