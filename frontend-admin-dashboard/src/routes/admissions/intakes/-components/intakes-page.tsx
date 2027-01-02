/** Intakes: every session taking new people, what is on offer, and how many people asked. */
import { useEffect, useMemo, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Archive, CalendarPlus, LinkSimple, PencilSimple, Plus } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { formatDate } from '@/lib/formatters';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import {
    intakeState,
    intakesKey,
    intakesToRollOver,
    localToday,
    nextYearDate,
    nextYearName,
    programmeName,
    undecidedValue,
    updateIntake,
    useIntakes,
    type Intake,
    type IntakeState,
    type SaveIntake,
} from '@/components/shared/intakes/intakes';
import { LeadListIntakeDialog } from '@/components/shared/intakes/lead-list-intake-dialog';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import { useFlowRuleOptions } from '@/routes/audience-manager/onboarding/-services/flow-rules';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { EMPTY_INTAKE, IntakeDialog } from './intake-dialog';
import { PageTitle } from '@/components/design-system/page-header';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

const TONE: Record<IntakeState, StatusType> = {
    open: 'SUCCESS',
    upcoming: 'INFO',
    closed: 'WARNING',
    archived: 'INFO',
};
const ORDER: IntakeState[] = ['open', 'upcoming', 'closed', 'archived'];

const toSave = (i: Intake): SaveIntake => ({
    name: i.name,
    session_id: i.session_id,
    sub_org_id: i.sub_org_id,
    opens_on: i.opens_on,
    closes_on: i.closes_on,
    programmes: i.programmes.map(({ package_id, level_id, seats }) => ({
        package_id,
        level_id,
        seats,
    })),
    applications: i.applications,
});

/** All Leads, narrowed to one intake, course or "not decided", whatever the date. */
function LeadsLink({ interest, people }: { interest: string; people: number | null }) {
    if (people === null) return <span className="text-neutral-400">—</span>;
    return (
        <Link
            to="/audience-manager/recent-leads"
            search={{ interest, range: 'ALL' }}
            className="font-medium tabular-nums text-primary-500 hover:underline"
        >
            {people}
        </Link>
    );
}

export function IntakesPage() {
    const { t } = useTranslation('intakes');
    const terms = instituteTerms();
    const setNavHeading = useNavHeadingStore((s) => s.setNavHeading);
    useEffect(() => setNavHeading(t('title')), [setNavHeading, t]);

    const queryClient = useQueryClient();
    const instituteId = useInstituteDetailsStore((s) => s.instituteDetails?.id) ?? '';
    const isAdmin = isAdminForInstitute(instituteId);
    const { intakes, isLoading, isError, refetch } = useIntakes(instituteId);
    const { lists } = useFlowRuleOptions(instituteId);
    const [showArchived, setShowArchived] = useState(false);
    const [connecting, setConnecting] = useState<string | null>(null);
    const [dialog, setDialog] = useState<{
        id: string | null;
        start: SaveIntake;
        names: Intake['programmes'];
    } | null>(null);

    const today = localToday();
    const shown = useMemo(
        () =>
            intakes
                .map((intake) => ({ intake, state: intakeState(intake, today) }))
                .filter((x) => showArchived || x.state !== 'archived')
                .sort((a, b) => ORDER.indexOf(a.state) - ORDER.indexOf(b.state)),
        [intakes, showArchived, today]
    );
    const hasArchived = intakes.some((i) => i.status === 'ARCHIVED');

    const { mutate: setStatus } = useMutation({
        mutationFn: ({ intake, status }: { intake: Intake; status: Intake['status'] }) =>
            updateIntake(intake.id, { ...toSave(intake), status }),
        onSuccess: () => void queryClient.invalidateQueries({ queryKey: intakesKey(instituteId) }),
        onError: () => toast.error(t('form.saveError')),
    });

    const day = (date: string) => formatDate(`${date}T00:00:00`);
    const dates = (i: Intake) => {
        if (i.opens_on && i.closes_on)
            return t('dates.both', { from: day(i.opens_on), to: day(i.closes_on) });
        if (i.opens_on) return t('dates.from', { from: day(i.opens_on) });
        if (i.closes_on) return t('dates.until', { to: day(i.closes_on) });
        return t('dates.always');
    };
    const startNew = () => setDialog({ id: null, start: EMPTY_INTAKE, names: [] });
    const copyToNextYear = (intake: Intake) =>
        setDialog({
            id: null,
            start: {
                ...toSave(intake),
                name: nextYearName(intake.name),
                session_id: null,
                opens_on: nextYearDate(intake.opens_on),
                closes_on: nextYearDate(intake.closes_on),
            },
            names: intake.programmes,
        });
    // Closed with nothing after it: time to open next year's.
    const toRollOver = isAdmin ? intakesToRollOver(intakes, localToday()) : [];

    return (
        <div className="flex flex-col gap-4 p-2">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="flex max-w-2xl flex-col gap-1">
                    <PageTitle>{t('title')}</PageTitle>
                    <p className="text-body text-neutral-500">
                        {t('subtitle', { courses: terms.courses.toLowerCase() })}
                    </p>
                </div>
                <div className="flex items-center gap-2">
                    {hasArchived && (
                        <MyButton
                            buttonType="text"
                            scale="medium"
                            onClick={() => setShowArchived((v) => !v)}
                        >
                            {showArchived ? t('hideArchived') : t('showArchived')}
                        </MyButton>
                    )}
                    {isAdmin && intakes.length > 0 && (
                        <MyButton buttonType="primary" scale="medium" onClick={startNew}>
                            <Plus size={16} /> {t('form.new')}
                        </MyButton>
                    )}
                </div>
            </div>

            {toRollOver.map((intake) => (
                <div
                    key={intake.id}
                    className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning-200 bg-warning-50 px-4 py-3"
                >
                    <p className="min-w-0 text-body text-neutral-800">
                        {t('rollOver.text', {
                            name: intake.name,
                            date: formatDate(intake.closes_on as string),
                        })}
                    </p>
                    <MyButton
                        buttonType="primary"
                        scale="small"
                        onClick={() => copyToNextYear(intake)}
                    >
                        <CalendarPlus size={14} /> {t('copyNext')}
                    </MyButton>
                </div>
            ))}

            {isLoading ? (
                <p className="p-8 text-center text-body text-neutral-500">{t('loading')}</p>
            ) : isError ? (
                <div className="flex flex-col items-center gap-3 rounded-lg border border-danger-200 bg-danger-50 p-8">
                    <p className="text-body text-danger-700">{t('loadError')}</p>
                    <MyButton buttonType="secondary" scale="small" onClick={() => void refetch()}>
                        {t('retry')}
                    </MyButton>
                </div>
            ) : intakes.length === 0 ? (
                <EmptyState
                    title={t('empty.title')}
                    description={t('empty.hint', { courses: terms.courses.toLowerCase() })}
                    action={
                        isAdmin && (
                            <MyButton buttonType="secondary" scale="medium" onClick={startNew}>
                                <Plus size={16} /> {t('form.new')}
                            </MyButton>
                        )
                    }
                />
            ) : (
                shown.map(({ intake, state }) => {
                    const centre = lists.sub_org_ids.find((o) => o.value === intake.sub_org_id);
                    return (
                        <SectionCard
                            key={intake.id}
                            aria-label={intake.name}
                            title={
                                <>
                                    {intake.name}
                                    <StatusChip
                                        text={t(`state.${state}`)}
                                        textSize="text-caption"
                                        status={TONE[state]}
                                        showIcon={false}
                                    />
                                </>
                            }
                            description={[dates(intake), intake.session_name, centre?.label]
                                .filter(Boolean)
                                .join(' · ')}
                            actions={
                                isAdmin && (
                                    <div className="flex flex-wrap gap-2">
                                        <MyButton
                                            buttonType="secondary"
                                            scale="small"
                                            onClick={() =>
                                                setDialog({
                                                    id: intake.id,
                                                    start: toSave(intake),
                                                    names: intake.programmes,
                                                })
                                            }
                                        >
                                            <PencilSimple size={14} /> {t('edit')}
                                        </MyButton>
                                        <MyButton
                                            buttonType="secondary"
                                            scale="small"
                                            onClick={() => copyToNextYear(intake)}
                                        >
                                            <CalendarPlus size={14} /> {t('copyNext')}
                                        </MyButton>
                                        <MyButton
                                            buttonType="text"
                                            scale="small"
                                            onClick={() =>
                                                setStatus({
                                                    intake,
                                                    status:
                                                        state === 'archived'
                                                            ? 'ACTIVE'
                                                            : 'ARCHIVED',
                                                })
                                            }
                                        >
                                            <Archive size={14} />{' '}
                                            {state === 'archived' ? t('restore') : t('archive')}
                                        </MyButton>
                                    </div>
                                )
                            }
                            flush
                        >
                            <Table flush>
                                <TableHeader>
                                    <TableRow>
                                        <TableHead>{terms.course}</TableHead>
                                        <TableHead className="w-28 text-end">
                                            {t('form.seats')}
                                        </TableHead>
                                        <TableHead className="w-40 text-end">
                                            {t('peopleInterested')}
                                        </TableHead>
                                    </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {intake.programmes.map((p) => (
                                        <TableRow key={p.id}>
                                            <TableCell>{programmeName(p)}</TableCell>
                                            <TableCell className="text-end">
                                                {p.seats ?? '—'}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                <LeadsLink interest={p.id} people={p.people} />
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                    {(intake.undecided ?? 0) > 0 && (
                                        <TableRow>
                                            <TableCell className="text-neutral-600">
                                                {t('undecided')}
                                            </TableCell>
                                            <TableCell />
                                            <TableCell className="text-end">
                                                <LeadsLink
                                                    interest={undecidedValue(intake.id)}
                                                    people={intake.undecided}
                                                />
                                            </TableCell>
                                        </TableRow>
                                    )}
                                    <TableRow className="font-medium">
                                        <TableCell className="text-neutral-900">
                                            {t('everyone')}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {intake.programmes.some((p) => p.seats !== null)
                                                ? intake.programmes.reduce(
                                                      (sum, p) => sum + (p.seats ?? 0),
                                                      0
                                                  )
                                                : '—'}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            <LeadsLink
                                                interest={intake.id}
                                                people={intake.people}
                                            />
                                        </TableCell>
                                    </TableRow>
                                </TableBody>
                            </Table>

                            <div className="flex flex-wrap items-center gap-2 border-t border-neutral-100 p-4 text-caption text-neutral-600">
                                <span className="font-medium">{t('leadLists')}</span>
                                {intake.lead_lists.length === 0 ? (
                                    <span className="text-neutral-500">{t('noLeadLists')}</span>
                                ) : (
                                    intake.lead_lists.map((l) => (
                                        <Link
                                            key={l.id}
                                            to="/audience-manager/list/campaign-users"
                                            search={{ campaignId: l.id, campaignName: l.name }}
                                            className="rounded-full border border-neutral-200 px-2.5 py-1 hover:border-primary-300 hover:text-primary-500"
                                        >
                                            {l.name}
                                        </Link>
                                    ))
                                )}
                                {isAdmin && state !== 'archived' && (
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        onClick={() => setConnecting(intake.id)}
                                    >
                                        <LinkSimple size={14} /> {t('connectList')}
                                    </MyButton>
                                )}
                            </div>
                            {intake.applications?.flow_id && (
                                <div className="border-t border-neutral-100 px-4 py-3">
                                    <Link
                                        to="/audience-manager/onboarding"
                                        search={{ tab: 'applications', intake: intake.id }}
                                        className="text-body font-medium text-primary-500 hover:underline"
                                    >
                                        {t('applications.open')}
                                    </Link>
                                </div>
                            )}
                        </SectionCard>
                    );
                })
            )}

            {dialog && (
                <IntakeDialog
                    instituteId={instituteId}
                    intakeId={dialog.id}
                    start={dialog.start}
                    startNames={dialog.names}
                    options={lists}
                    open
                    onOpenChange={(open) => !open && setDialog(null)}
                />
            )}
            <LeadListIntakeDialog
                instituteId={instituteId}
                audienceOptions={lists.audience_ids}
                startIntakeId={connecting ?? undefined}
                open={connecting !== null}
                onOpenChange={(open) => !open && setConnecting(null)}
            />
        </div>
    );
}
