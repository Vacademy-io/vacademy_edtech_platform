/** Applications to one intake: seats by course, everyone who applied, and the merit list of a course. */
import { useEffect, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { ClipboardText, Plus } from '@phosphor-icons/react';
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
            <div className="flex min-w-0 flex-col gap-4 p-2">
                <div className="flex flex-wrap items-start justify-between gap-3">
                    <div className="flex max-w-2xl flex-col gap-1">
                        <h1 className="text-h2 font-semibold text-neutral-900">{t('title')}</h1>
                        <p className="text-body text-neutral-500">{t('subtitle')}</p>
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                        {intakes.length > 1 && (
                            <SearchableSelect
                                options={intakes.map((i) => ({ value: i.id, label: i.name }))}
                                value={intake?.id ?? ''}
                                onChange={(id) => onSearchChange({ intake: id, view: search.view })}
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
                    </div>
                </div>

                {isLoading ? (
                    <p className="p-8 text-center text-body text-neutral-500">{t('loading')}</p>
                ) : isError ? (
                    <div className="flex flex-col items-center gap-3 rounded-lg border border-danger-200 bg-danger-50 p-8">
                        <p className="text-body text-danger-700">{t('loadError')}</p>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => void refetch()}
                        >
                            {t('retry')}
                        </MyButton>
                    </div>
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
        <div className="flex flex-col items-center gap-3 rounded-lg border border-neutral-200 bg-white px-6 py-12 text-center">
            <ClipboardText size={32} weight="duotone" className="text-primary-500" />
            <h2 className="text-title font-semibold text-neutral-900">{t('empty.title')}</h2>
            <p className="max-w-md text-body text-neutral-500">{t('empty.hint')}</p>
            <Link
                to="/audience-manager/onboarding"
                search={{ tab: 'intakes' }}
                className="text-body font-medium text-primary-500 hover:underline"
            >
                {t('empty.open')}
            </Link>
        </div>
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
        <div className="overflow-x-auto rounded-lg border border-neutral-200 bg-white">
            <table className="w-full text-body">
                <thead>
                    <tr className="border-b border-neutral-100 text-left text-caption text-neutral-500">
                        <th className="min-w-56 px-4 py-2 font-medium">{terms.course}</th>
                        {columns.map((c) => (
                            <th key={c} className="w-28 px-4 py-2 text-right font-medium">
                                {t(`seats.${c}`)}
                            </th>
                        ))}
                    </tr>
                </thead>
                <tbody className="divide-y divide-neutral-100">
                    {byDepartment(intake.programmes).flatMap((group) => [
                        group.department !== null && (
                            <tr key={`department-${group.department}`} className="bg-neutral-50">
                                <td
                                    colSpan={columns.length + 1}
                                    className="px-4 py-1.5 text-caption font-medium text-neutral-600"
                                >
                                    {group.department || t('noDepartment')}
                                </td>
                            </tr>
                        ),
                        ...group.programmes.map((p) => {
                            const active = p.id === courseId;
                            const left = seatsLeft(p);
                            return (
                                <tr key={p.id} className={cn(active && 'bg-primary-50')}>
                                    <td className="px-4 py-2">
                                        <button
                                            type="button"
                                            aria-pressed={active}
                                            onClick={() => onPick(active ? undefined : p.id)}
                                            className="text-left font-medium text-primary-500 hover:underline"
                                        >
                                            {courseName(p)}
                                        </button>
                                    </td>
                                    {[
                                        p.seats,
                                        p.applicants,
                                        p.offered,
                                        p.accepted,
                                        p.waitlisted,
                                    ].map((n, i) => (
                                        <td
                                            key={columns[i]}
                                            className="px-4 py-2 text-right tabular-nums text-neutral-700"
                                        >
                                            {n ?? '—'}
                                        </td>
                                    ))}
                                    <td
                                        className={cn(
                                            'px-4 py-2 text-right font-medium tabular-nums',
                                            left !== null && left < 0
                                                ? 'text-danger-600'
                                                : 'text-neutral-900'
                                        )}
                                    >
                                        {left ?? '—'}
                                    </td>
                                </tr>
                            );
                        }),
                    ])}
                </tbody>
            </table>
        </div>
    );
}
