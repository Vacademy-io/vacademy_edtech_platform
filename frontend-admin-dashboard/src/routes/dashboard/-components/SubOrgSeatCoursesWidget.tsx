import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Skeleton } from '@/components/ui/skeleton';
import {
    getScopedInvites,
    getSubOrgFinanceDetail,
} from '@/routes/manage-custom-teams/-services/custom-team-services';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getValidSelectedSubOrgId, getFacultyAccessData } from '@/lib/auth/facultyAccessUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { formatInstituteMoney, resolveInstituteCurrency } from '@/utils/institute-currency';
import { BarRow } from '@/components/design-system/bar-row';
import { CardLink } from '@/components/design-system/card-link';
import { EmptyState } from '@/components/design-system/empty-state';
import { Initials } from '@/components/design-system/initials';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill } from '@/components/design-system/status-chips';
import { formatDate } from '@/lib/formatters';

const nfmt = (n: number) => n.toLocaleString('en-IN');
// Dues carry no currency of their own — follow the institute's, unsymbolled when undeterminable.
const toTime = (v: string | number | null | undefined): number | null => {
    if (v == null) return null;
    if (typeof v === 'number') return v < 1e12 ? v * 1000 : v;
    const t = Date.parse(v);
    return Number.isNaN(t) ? null : t;
};
const shortDate = (v: string | number | null | undefined): string => {
    const time = toTime(v);
    return time == null ? '—' : formatDate(time, { year: undefined });
};

interface CourseRow {
    id: string;
    name: string;
    sub: string;
}
const buildCoursesFromInvites =
    (t: TFunction) =>
    (invites: unknown): CourseRow[] => {
        if (!Array.isArray(invites)) return [];
        const byId = new Map<string, CourseRow>();
        invites.forEach((inv) => {
            const pss = (
                inv as {
                    package_sessions?: {
                        id?: string;
                        package_name?: string;
                        level_name?: string;
                        session_name?: string;
                    }[];
                }
            )?.package_sessions;
            if (Array.isArray(pss)) {
                pss.forEach((ps) => {
                    if (!ps?.id || byId.has(ps.id)) return;
                    byId.set(ps.id, {
                        id: ps.id,
                        name: (ps.package_name ?? '').trim() || t('courses.fallbackName'),
                        sub: [ps.level_name, ps.session_name].filter(Boolean).join(' · '),
                    });
                });
            }
        });
        return [...byId.values()];
    };

/**
 * SUB-ORG admin widget: recent learner enrollments + the org's course catalogue,
 * side by side. Scoped to the caller's validated sub-org. Seats moved to the
 * hero KPI cards, so this focuses on "who joined" and "what we offer".
 */
export default function SubOrgSeatCoursesWidget() {
    const { t } = useTranslation('dashboardSubOrgSeatCoursesWidget');
    const instituteDetails = useInstituteDetailsStore((state) => state.instituteDetails);
    const inr = (n: number) => formatInstituteMoney(n, resolveInstituteCurrency(instituteDetails));
    const instituteId = getCurrentInstituteId();
    const subOrgId =
        getValidSelectedSubOrgId() ?? getFacultyAccessData()?.subOrgs?.[0]?.subOrgId ?? null;

    const { data: finance, isLoading, isError } = useQuery({
        queryKey: ['sub-org-self-finance', subOrgId, instituteId],
        queryFn: () => getSubOrgFinanceDetail(subOrgId || '', instituteId || undefined),
        enabled: !!subOrgId,
        staleTime: 60_000,
        retry: false,
    });
    const { data: scopedInvites } = useQuery({
        queryKey: ['sub-org-self-scoped-invites', subOrgId],
        queryFn: () => getScopedInvites(subOrgId || ''),
        enabled: !!subOrgId,
        staleTime: 60_000,
        retry: false,
    });

    const learners = useMemo(() => finance?.learners ?? [], [finance]);

    // Learner count per course (package session) — course-wise distribution.
    const learnerByCourse = useMemo(() => {
        const m = new Map<string, number>();
        for (const l of learners) {
            const psIds = new Set<string>();
            if (l.package_session_id) psIds.add(l.package_session_id);
            (l.package_session_ids ?? []).forEach((id) => psIds.add(id));
            psIds.forEach((id) => m.set(id, (m.get(id) ?? 0) + 1));
        }
        return m;
    }, [learners]);

    // Courses ranked by how many learners they have (active courses first).
    const courses = useMemo(() => {
        return buildCoursesFromInvites(t)(scopedInvites)
            .map((c) => ({ ...c, learners: learnerByCourse.get(c.id) ?? 0 }))
            .sort((a, b) => b.learners - a.learners);
    }, [scopedInvites, learnerByCourse, t]);

    const recent = useMemo(
        () =>
            [...learners]
                .sort((a, b) => (toTime(b.enrolled_date) ?? 0) - (toTime(a.enrolled_date) ?? 0))
                .slice(0, 5),
        [learners]
    );
    const owing = useMemo(
        () => learners.filter((l) => (l.outstanding_amount ?? 0) > 0).length,
        [learners]
    );

    if (!subOrgId || isError) return null;

    return (
        <SectionCard
            title={t('heading')}
            actions={<CardLink href="/manage-suborg-teams">{t('manage')}</CardLink>}
            flush={!isLoading}
        >
            {isLoading ? (
                <Skeleton className="h-40 w-full rounded-md" />
            ) : (
                <div className="grid grid-cols-1 divide-y divide-neutral-200 sm:grid-cols-2 sm:divide-x sm:divide-y-0 rtl:sm:divide-x-reverse">
                    <div className="flex flex-col gap-3 p-4 md:px-5">
                        <div className="flex items-baseline justify-between gap-2">
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('recentEnrollments.label')}
                            </h3>
                            {owing > 0 && (
                                <span className="text-caption font-medium text-warning-700">
                                    {t('recentEnrollments.oweFees', { count: owing })}
                                </span>
                            )}
                        </div>
                        {recent.length === 0 ? (
                            <EmptyState compact title={t('recentEnrollments.empty')} />
                        ) : (
                            <ul className="flex flex-col gap-3">
                                {recent.map((l, i) => {
                                    const due = l.outstanding_amount ?? 0;
                                    const name =
                                        (l.full_name ?? '').trim() ||
                                        t('recentEnrollments.learnerFallback');
                                    return (
                                        <li key={l.user_id || i} className="flex items-center gap-3">
                                            <Initials name={name} className="size-8" />
                                            <div className="min-w-0 flex-1">
                                                <p className="truncate text-body font-medium text-neutral-900">
                                                    {name}
                                                </p>
                                                <p className="text-caption text-neutral-500">
                                                    {t('recentEnrollments.joined', {
                                                        date: shortDate(l.enrolled_date),
                                                    })}
                                                </p>
                                            </div>
                                            <StatusPill tone={due > 0 ? 'warning' : 'success'}>
                                                {due > 0
                                                    ? t('recentEnrollments.due', { amount: inr(due) })
                                                    : t('recentEnrollments.paid')}
                                            </StatusPill>
                                        </li>
                                    );
                                })}
                            </ul>
                        )}
                    </div>

                    <div className="flex flex-col gap-3 p-4 md:px-5">
                        <div className="flex items-baseline justify-between gap-2">
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('courses.label')}
                            </h3>
                            <span className="text-body tabular-nums text-neutral-600">
                                {nfmt(courses.length)}
                            </span>
                        </div>
                        {courses.length === 0 ? (
                            <EmptyState compact title={t('courses.empty')} />
                        ) : (
                            <ul className="flex max-h-72 flex-col overflow-y-auto">
                                {courses.slice(0, 8).map((c) => (
                                    <li key={c.id}>
                                        <BarRow
                                            stacked
                                            label={[c.name, c.sub].filter(Boolean).join(' · ')}
                                            value={c.learners}
                                            max={Math.max(1, courses[0]?.learners ?? 1)}
                                            display={t('courses.learnerCountTitle', {
                                                count: c.learners,
                                            })}
                                        />
                                    </li>
                                ))}
                            </ul>
                        )}
                    </div>
                </div>
            )}
        </SectionCard>
    );
}
