/**
 * Fee controls: approvals waiting, refunds and returned payments, and day close. Each tab
 * exists only while its switch is on (Settings → Fee controls) and the signed-in user may use
 * it; with every switch off, or nothing they may use, the page says so and offers nothing else.
 */
import { useEffect, useMemo } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { Skeleton } from '@/components/ui/skeleton';
import { Tabs, TabsContent, TabsList, TabsTrigger, TabCount } from '@/components/ui/tabs';
import { FEE_CONTROLS_NS, NothingHere } from '@/components/fee-controls/parts';
import {
    useFeeControlMe,
    useFeeControls,
    usePendingApprovals,
} from '@/components/fee-controls/useFeeControls';
import { canCloseSomewhere } from '@/services/fee-controls';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { ApprovalsTab } from './-components/ApprovalsTab';
import { DayCloseTab } from './-components/DayCloseTab';
import { RefundsTab } from './-components/RefundsTab';
import type { FeeControlsTabId } from './index';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/financial-management/fee-controls/')({
    component: () => (
        <LayoutContainer>
            <FeeControlsPage />
        </LayoutContainer>
    ),
});

function FeeControlsPage() {
    const { t, ready } = useTranslation(FEE_CONTROLS_NS);
    const { setNavHeading } = useNavHeadingStore();
    const navigate = useNavigate();
    const search = Route.useSearch();
    const {
        instituteId,
        values,
        anyScreen,
        isAdmin,
        isLoading: settingsLoading,
    } = useFeeControls();
    const rights = useFeeControlMe();
    const approvals = usePendingApprovals();
    const { me } = rights;
    const isLoading = settingsLoading || rights.isLoading;
    const mayCloseDays = canCloseSomewhere(me);

    useEffect(() => {
        setNavHeading(t('page.title'));
        // `ready` is here so the heading is set again once the wording has loaded: `t` itself
        // does not always change when it does, which left the raw key in the heading.
    }, [setNavHeading, t, ready]);

    const tabs = useMemo<FeeControlsTabId[]>(() => {
        const list: FeeControlsTabId[] = [];
        // A tab exists only when its switch is on and the server says this user may use it.
        if (approvals.enabled) list.push('approvals');
        if (values.refunds && me.can_view_refunds) list.push('refunds');
        if (values.dayClose && mayCloseDays) list.push('day-close');
        return list;
    }, [approvals.enabled, values.refunds, values.dayClose, me.can_view_refunds, mayCloseDays]);

    const active = search.tab && tabs.includes(search.tab) ? search.tab : tabs[0];

    const labels: Record<FeeControlsTabId, string> = {
        approvals: t('tabs.approvals'),
        refunds: t('tabs.refunds'),
        'day-close': t('tabs.dayClose'),
    };

    return (
        <>
            <Helmet>
                <title>{t('page.title')}</title>
            </Helmet>
            <div className="flex w-full flex-col gap-5">
                <PageHeader title={t('page.title')} />
                {isLoading && (!anyScreen || tabs.length === 0) && (
                    <div className="flex flex-col gap-4">
                        <Skeleton className="h-10 w-full sm:w-96" />
                        <Skeleton className="h-64 w-full" />
                    </div>
                )}

                {!isLoading && (!anyScreen || tabs.length === 0) && (
                    <NothingHere
                        title={anyScreen ? t('page.noAccess.title') : t('page.off.title')}
                        body={
                            anyScreen
                                ? t('page.noAccess.body')
                                : isAdmin
                                  ? t('page.off.bodyAdmin')
                                  : t('page.off.body')
                        }
                    />
                )}

                {active && (
                    <Tabs
                        value={active}
                        onValueChange={(next) =>
                            void navigate({
                                to: '/financial-management/fee-controls',
                                search: { tab: next as FeeControlsTabId },
                                replace: true,
                            })
                        }
                    >
                        {tabs.length > 1 && (
                            <TabsList className="h-auto flex-wrap justify-start">
                                {tabs.map((tab) => (
                                    <TabsTrigger key={tab} value={tab} className="gap-2">
                                        {labels[tab]}
                                        {tab === 'approvals' && approvals.count > 0 && (
                                            <TabCount className="text-danger-600">
                                                {approvals.count > 99 ? '99+' : approvals.count}
                                            </TabCount>
                                        )}
                                    </TabsTrigger>
                                ))}
                            </TabsList>
                        )}
                        {tabs.includes('approvals') && (
                            <TabsContent value="approvals" className="mt-4">
                                <ApprovalsTab />
                            </TabsContent>
                        )}
                        {tabs.includes('refunds') && (
                            <TabsContent value="refunds" className="mt-4">
                                <RefundsTab instituteId={instituteId} />
                            </TabsContent>
                        )}
                        {tabs.includes('day-close') && (
                            <TabsContent value="day-close" className="mt-4">
                                <DayCloseTab instituteId={instituteId} me={me} />
                            </TabsContent>
                        )}
                    </Tabs>
                )}
            </div>
        </>
    );
}
