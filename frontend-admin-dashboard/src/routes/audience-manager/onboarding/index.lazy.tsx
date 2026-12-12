import { useMemo } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { cn } from '@/lib/utils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { ApplicationsPage } from '@/routes/admissions/applications/-components/applications-page';
import { DepartmentsPage } from '@/routes/admissions/departments/-components/departments-page';
import { ElectivesPage } from '@/routes/admissions/electives/-components/electives-page';
import { AdmissionSetupCard } from '@/components/shared/admission-setup/admission-setup-card';
import { IntakesPage } from '@/routes/admissions/intakes/-components/intakes-page';
import { useOnboardingSettings } from '@/hooks/use-onboarding-settings';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import type { AdmissionsTab } from './index';
import { AdmissionsSwitchedOff } from './-components/admissions-switched-off';
import { OnboardingFlowsPage } from './-components/onboarding-flows-page';
import { OnboardingTodoPage } from './-components/onboarding-todo-page';
import { OnboardingDashboardPage } from './-components/onboarding-dashboard-page';
import { getTokenFromCookie, getTokenDecodedData } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';

/**
 * Building flows is admin-only server-side; working the instances on them is not — a role a
 * step's access grid names (a COUNSELLOR, a custom role) reaches the to-do list and the Dashboard
 * but would get a 403 from every builder call. So non-admins are not shown the flows.
 *
 * Deliberately case-INSENSITIVE, unlike `isUserAdmin()`: role_id 1 is spelled "Admin" in some
 * institutes, and the backend's own admin test is equalsIgnoreCase — matching it here keeps an
 * admin from being shown the counsellor view.
 */
function callerIsInstituteAdmin(instituteId: string): boolean {
    try {
        const tokenData = getTokenDecodedData(getTokenFromCookie(TokenKey.accessToken));
        const roles: string[] = tokenData?.authorities?.[instituteId]?.roles ?? [];
        return roles.some((role) => String(role).trim().toUpperCase() === 'ADMIN');
    } catch {
        return false;
    }
}

export const Route = createLazyFileRoute('/audience-manager/onboarding/')({
    component: OnboardingRoute,
});

function OnboardingRoute() {
    const { t } = useTranslation('audienceManagerOnboardingIndexLazy');
    const { instituteDetails } = useInstituteDetailsStore();
    const instituteId = instituteDetails?.id ?? '';
    const isAdmin = useMemo(() => callerIsInstituteAdmin(instituteId), [instituteId]);
    const settings = useOnboardingSettings();
    const search = Route.useSearch();
    const navigate = Route.useNavigate();

    // Intakes and steps are set up by admins; everyone else works the applications on them.
    const ids: AdmissionsTab[] = isAdmin
        ? ['applications', 'intakes', 'flows', 'departments', 'electives', 'todo', 'dashboard']
        : ['applications', 'todo', 'dashboard'];
    const tab = search.tab && ids.includes(search.tab) ? search.tab : 'applications';

    return (
        <LayoutContainer>
            <div className="flex flex-col gap-2 p-2">
                {settings.isLoading ? (
                    <DashboardLoader />
                ) : !settings.enabled ? (
                    <AdmissionsSwitchedOff canSwitchOn={isAdmin} />
                ) : (
                    <>
                        {isAdmin && (
                            <AdmissionSetupCard
                                instituteId={instituteId}
                                instituteType={instituteDetails?.type}
                            />
                        )}
                        <div
                            role="tablist"
                            aria-label={t('tablistAriaLabel')}
                            className="flex gap-1 overflow-x-auto border-b border-neutral-200 px-2"
                        >
                            {ids.map((id) => (
                                <button
                                    key={id}
                                    type="button"
                                    role="tab"
                                    aria-selected={tab === id}
                                    onClick={() => void navigate({ search: { tab: id } })}
                                    className={cn(
                                        'shrink-0 rounded-t-md px-3.5 py-2 text-body font-medium transition-colors',
                                        tab === id
                                            ? 'border-b-2 border-primary-500 text-primary-600'
                                            : 'text-neutral-500 hover:text-neutral-800'
                                    )}
                                >
                                    {t(`tabs.${id}`)}
                                </button>
                            ))}
                        </div>
                        {tab === 'applications' ? (
                            <ApplicationsPage
                                search={search}
                                onSearchChange={(next) =>
                                    void navigate({
                                        search: { ...next, tab: 'applications' },
                                        replace: true,
                                    })
                                }
                            />
                        ) : tab === 'intakes' ? (
                            <IntakesPage />
                        ) : tab === 'flows' ? (
                            <OnboardingFlowsPage startTemplate={search.template} />
                        ) : tab === 'departments' ? (
                            <DepartmentsPage />
                        ) : tab === 'electives' ? (
                            <ElectivesPage />
                        ) : tab === 'todo' ? (
                            <OnboardingTodoPage instituteId={instituteId} />
                        ) : (
                            <OnboardingDashboardPage instituteId={instituteId} />
                        )}
                    </>
                )}
            </div>
        </LayoutContainer>
    );
}
