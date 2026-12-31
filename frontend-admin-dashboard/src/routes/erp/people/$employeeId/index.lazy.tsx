import { PageHeader } from '@/components/design-system/page-header';
import { useEffect, useState } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useHrRole } from '@/hooks/use-hr-role';
import { useDepartments, useDesignations, useEmployee } from '../-hooks/use-hr-people';
import { EmploymentStatusChip, type EmployeeDetailTab } from '../-components/EmployeeFields';
import { EmployeeEmploymentTab } from '../-components/EmployeeEmploymentTab';
import { EmployeeFormDialog } from '../-components/EmployeeFormDialog';
import { EmployeeProfileTab } from '../-components/EmployeeProfileTab';
import { EmployeeSalaryTab } from '../-components/EmployeeSalaryTab';
import { HrErrorState, HrLoadingRows, HrNoAccessCard, HrEmptyState } from '../-components/HrStates';

export const Route = createLazyFileRoute('/erp/people/$employeeId/')({
    component: EmployeeDetailRoute,
});

function EmployeeDetailRoute() {
    return (
        <LayoutContainer>
            <EmployeeDetailPage />
        </LayoutContainer>
    );
}

function EmployeeDetailPage() {
    const { t } = useTranslation('erpEmployeeDetail');
    const { employeeId } = Route.useParams();
    const { tab = 'profile' } = Route.useSearch();
    const navigate = useNavigate();

    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(t('navHeading'));
    }, [setNavHeading, t]);

    const { isHrAdmin, isHrStaff } = useHrRole();
    const employeeQuery = useEmployee(employeeId);
    const departments = useDepartments();
    const designations = useDesignations();
    const [editOpen, setEditOpen] = useState(false);

    const setTab = (next: EmployeeDetailTab) =>
        navigate({
            to: '.',
            search: next === 'profile' ? {} : { tab: next },
            replace: true,
        });

    if (!isHrStaff) {
        return (
            <div>
                <HrNoAccessCard />
            </div>
        );
    }

    const employee = employeeQuery.data;

    return (
        <div className="flex flex-col gap-6">
            {employeeQuery.isLoading ? (
                <HrLoadingRows rows={4} />
            ) : employeeQuery.isError ? (
                <HrErrorState
                    message={t('errorMessage')}
                    onRetry={() => employeeQuery.refetch()}
                />
            ) : !employee ? (
                <HrEmptyState
                    title={t('emptyTitle')}
                    description={t('emptyDescription')}
                />
            ) : (
                <>
                    <PageHeader
                        title={employee.full_name || employee.employee_code || t('fallbackName')}
                        meta={<EmploymentStatusChip status={employee.employment_status} />}
                        description={employee.full_name ? employee.employee_code : undefined}
                        onBack={() => navigate({ to: '/erp/people' })}
                    />

                    <Tabs value={tab} onValueChange={(value) => setTab(value as EmployeeDetailTab)}>
                        <TabsList variant="line">
                            <TabsTrigger value="profile">{t('tabs.profile')}</TabsTrigger>
                            <TabsTrigger value="salary">{t('tabs.salary')}</TabsTrigger>
                            <TabsTrigger value="employment">{t('tabs.employment')}</TabsTrigger>
                        </TabsList>

                        <TabsContent value="profile" className="mt-6">
                            <EmployeeProfileTab
                                employee={employee}
                                canEdit={isHrAdmin}
                                onEdit={() => setEditOpen(true)}
                            />
                        </TabsContent>
                        <TabsContent value="salary" className="mt-6">
                            <EmployeeSalaryTab employeeId={employeeId} />
                        </TabsContent>
                        <TabsContent value="employment" className="mt-6">
                            <EmployeeEmploymentTab employee={employee} canEdit={isHrAdmin} />
                        </TabsContent>
                    </Tabs>

                    {/*
                     * Bank details, documents and leave balances are separate endpoints and
                     * separate screens — deliberately not stubbed here as empty tabs.
                     */}

                    {isHrAdmin && (
                        <EmployeeFormDialog
                            open={editOpen}
                            onOpenChange={setEditOpen}
                            employee={employee}
                            departments={departments.data ?? []}
                            designations={designations.data ?? []}
                        />
                    )}
                </>
            )}
        </div>
    );
}
