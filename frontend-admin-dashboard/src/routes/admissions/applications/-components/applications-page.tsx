/** Applications to one intake: seats by course, everyone who applied, and the merit list of a course. */
import { useEffect, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { ApplicationDialog } from '@/components/shared/applications/application-dialog';
import {
    courseName,
    byDepartment,
    seatsLeft,
    useApplicationIntakes,
    type ApplicationIntake,
} from '@/components/shared/applications/applications';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { cn } from '@/lib/utils';
import { ReportLeadSheetProvider } from '@/routes/audience-manager/reports/-components/report-lead-sheet';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import type { ApplicationsSearch } from '..';
import { ApplicantsTab } from './applicants-tab';
import { MeritTab } from './merit-tab';
import { PageHeader } from '@/components/design-system/page-header';
import { Skeleton } from '@/components/ui/skeleton';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

export function ApplicationsPage({
    search,
    onSearchChange,
}: {
    search: ApplicationsSearch;
    onSearchChange: (next: ApplicationsSearch) => void;
}) {
    const { t } = useTranslation('applications');
    const setNavHeading = useNavHeadingStore((s) => s.setNavHeading);
    useEffect(() => setNavHeading(t('title')), [setNavHeading, t]);

    const instituteId = useInstituteDetailsStore((s) => s.instituteDetails?.id) ?? '';
    const { data: intakes = [], isLoading, isError, refetch } = useApplicationIntakes(instituteId);
    const [starting, setStarting] = useState(false);

    const intake = intakes.find((i) => i.id === search.intake) ?? intakes[0];
    const open = intakes.filter((i) => i.status === 'ACTIVE');
    const course = intake?.programmes.find((p) => p.id === search.course);

    return (
        <ReportLeadSheetProvider openOnboarding>
            <div className="flex min-w-0 flex-col gap-5">
                <PageHeader
                    title={t('title')}
                    description={t('subtitle')}
                    actions={
                        <>
                            {intakes.length > 1 && (
                                <SearchableSelect
                                    options={intakes.map((i) => ({ value: i.id, label: i.name }))}
                                    value={intake?.id ?? ''}
                                    onChange={(id) =>
                                        onSearchChange({ intake: id, view: search.view })
                                    }
                                    placeholder={t('chooseIntake')}
                                    className="w-64"
                                />
                            )}
                            {open.length > 0 && (
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    onClick={() => setStarting(true)}
                                >
                                    <Plus size={16} /> {t('card.add')}
                                </MyButton>
                            )}
                        </>
                    }
                />

                {isLoading ? (
                    <Skeleton className="h-64 rounded-xl" />
                ) : isError ? (
                    <ErrorState message={t('loadError')} onRetry={() => void refetch()} />
                ) : !intake ? (
                    <NoApplications />
                ) : (
                    <>
                        <CourseSeats
                            intake={intake}
                            courseId={course?.id}
                            onPick={(id) => onSearchChange({ ...search, course: id })}
                        />
                        <Tabs
                            value={search.view ?? 'applicants'}
                            onValueChange={(view) =>
                                onSearchChange({
                                    ...search,
                                    view: view === 'merit' ? 'merit' : undefined,
                                })
                            }
                        >
                            <TabsList>
                                <TabsTrigger value="applicants">{t('tabs.applicants')}</TabsTrigger>
                                {intake.has_selection && (
                                    <TabsTrigger value="merit">{t('tabs.merit')}</TabsTrigger>
                                )}
                            </TabsList>
                            <TabsContent value="applicants">
                                <ApplicantsTab key={intake.id} intake={intake} course={course} />
                            </TabsContent>
                            {intake.has_selection && (
                                <TabsContent value="merit">
                                    <MeritTab
                                        key={course?.id ?? intake.id}
                                        intake={intake}
                                        course={
                                            course ??
                                            (intake.programmes.length === 1
                                                ? intake.programmes[0]
                                                : undefined)
                                        }
                                    />
                                </TabsContent>
                            )}
                        </Tabs>
                    </>
                )}
                {starting && (
                    <ApplicationDialog
                        instituteId={instituteId}
                        intakes={open}
                        startIntakeId={
                            open.some((i) => i.id === intake?.id) ? intake?.id : undefined
                        }
                        onClose={() => setStarting(false)}
                    />
                )}
            </div>
        </ReportLeadSheetProvider>
    );
}

function NoApplications() {
    const { t } = useTranslation('applications');
    return (
        <EmptyState
            title={t('empty.title')}
            description={t('empty.hint')}
            action={
                <Link to="/audience-manager/onboarding" search={{ tab: 'intakes' }}>
                    <MyButton type="button" buttonType="secondary">
                        {t('empty.open')}
                    </MyButton>
                </Link>
            }
        />
    );
}

/** Seats and where they went. Picking a course narrows both tabs to it. */
function CourseSeats({
    intake,
    courseId,
    onPick,
}: {
    intake: ApplicationIntake;
    courseId?: string;
    onPick: (courseId: string | undefined) => void;
}) {
    const { t } = useTranslation('applications');
    const terms = instituteTerms();
    const columns = ['seats', 'applicants', 'offered', 'accepted', 'waitlisted', 'left'] as const;
    return (
        <div className="overflow-x-auto rounded-xl border border-neutral-200">
            <Table>
                <TableHeader className="bg-neutral-50">
                    <TableRow>
                        <TableHead className="min-w-56">{terms.course}</TableHead>
                        {columns.map((c) => (
                            <TableHead key={c} className="w-28 text-end">
                                {t(`seats.${c}`)}
                            </TableHead>
                        ))}
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {byDepartment(intake.programmes).flatMap((group) => [
                        group.department !== null && (
                            <TableRow
                                key={`department-${group.department}`}
                                className="bg-neutral-50"
                            >
                                <TableCell
                                    colSpan={columns.length + 1}
                                    className="text-caption font-medium text-neutral-600"
                                >
                                    {group.department || t('noDepartment')}
                                </TableCell>
                            </TableRow>
                        ),
                        ...group.programmes.map((p) => {
                            const active = p.id === courseId;
                            const left = seatsLeft(p);
                            return (
                                <TableRow key={p.id} className={cn(active && 'bg-primary-50')}>
                                    <TableCell>
                                        <button
                                            type="button"
                                            aria-pressed={active}
                                            onClick={() => onPick(active ? undefined : p.id)}
                                            className="text-left font-medium text-primary-500 hover:underline"
                                        >
                                            {courseName(p)}
                                        </button>
                                    </TableCell>
                                    {[
                                        p.seats,
                                        p.applicants,
                                        p.offered,
                                        p.accepted,
                                        p.waitlisted,
                                    ].map((n, i) => (
                                        <TableCell key={columns[i]} className="text-end">
                                            {n ?? '—'}
                                        </TableCell>
                                    ))}
                                    <TableCell
                                        className={cn(
                                            'text-end font-medium',
                                            left !== null && left < 0
                                                ? 'text-danger-600'
                                                : 'text-neutral-900'
                                        )}
                                    >
                                        {left ?? '—'}
                                    </TableCell>
                                </TableRow>
                            );
                        }),
                    ])}
                </TableBody>
            </Table>
        </div>
    );
}
