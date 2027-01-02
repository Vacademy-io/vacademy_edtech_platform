import { useState, useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { getInstituteId } from '@/constants/helper';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import {
    fetchFeeTypesForInstitute,
    getFeeTypesQueryKey,
    fetchDashboardCollectionData,
    getCollectionDashboardQueryKey,
    DashboardCollectionRequest,
    DashboardCollectionResponse
} from '@/services/manage-finances';
import { formatCurrency } from '@/utils/finance-utils';
import type { TFunction } from 'i18next';
import { useOfflinePaymentModes } from '@/services/offline-payment-modes';
import type { CollectionSummaryCard } from '../-components/SummaryCards';

type VendorCategory = 'ONLINE_PORTAL' | 'CASH' | 'BANK_TRANSFER' | 'OFFLINE_UNSPECIFIED' | 'OTHER';

// The breakdown key is the recorded offline payment mode when there is one (UPI, CHEQUE ...),
// otherwise the vendor. Gateways map to a category; a manual payment recorded without a mode
// is "Offline (not specified)" — it used to be shown as Cash, which a cheque is not.
const VENDOR_CATEGORY_MAP: Record<string, VendorCategory> = {
    RAZORPAY: 'ONLINE_PORTAL',
    CASHFREE: 'ONLINE_PORTAL',
    EASEBUZZ: 'ONLINE_PORTAL',
    STRIPE: 'ONLINE_PORTAL',
    PHONEPE: 'ONLINE_PORTAL',
    OFFLINE: 'OFFLINE_UNSPECIFIED',
    MANUAL: 'OFFLINE_UNSPECIFIED',
    EWAY: 'BANK_TRANSFER',
    CASH: 'CASH',
    BANK_TRANSFER: 'BANK_TRANSFER',
};

/** The server keeps fee bills that belong to no class in one row with this id (it names it 'Unassigned'). */
export const UNLINKED_CLASS_ID = 'UNASSIGNED';

export interface ClassCollection {
    className: string;
    /** The row of fee bills that belong to no class. */
    unlinked: boolean;
    projectedRevenue: number;
    expectedToDate: number;
    collectedToDate: number;
    collectionRate: number;
}

/** One way of paying, and its share of the money that came in, in percent. */
export interface PaymentModeShare {
    name: string;
    share: number;
}

function categoryLabel(category: VendorCategory, t: TFunction): string {
    switch (category) {
        case 'ONLINE_PORTAL':
            return t('vendorLabels.onlinePortal');
        case 'CASH':
            return t('vendorLabels.cash');
        case 'BANK_TRANSFER':
            return t('vendorLabels.bankTransfer');
        case 'OFFLINE_UNSPECIFIED':
            return t('vendorLabels.offlineUnspecified');
        default:
            return t('vendorLabels.other');
    }
}

function calcRate(collected: number, expected: number): number {
    if (!expected || expected === 0) return 0;
    return (collected / expected) * 100;
}

export const useCollectionDashboard = () => {
    const { t } = useTranslation('financialManagementUseCollectionDashboard');
    const { getAllSessions } = useInstituteDetailsStore();
    const availableSessions = getAllSessions() || [];

    const [sessionId, setSessionId] = useState<string>('');
    const [selectedFeeTypeIds, setSelectedFeeTypeIds] = useState<string[]>([]);
    const instituteId = getInstituteId() || '';

    // --- Fee Types ---
    const { data: feeTypeOptions = [] } = useQuery({
        queryKey: getFeeTypesQueryKey(),
        queryFn: fetchFeeTypesForInstitute,
        staleTime: 300000,
        enabled: !!instituteId
    });

    // --- Dashboard Data ---
    const requestBody: DashboardCollectionRequest = useMemo(() => ({
        instituteId,
        sessionId,
        feeTypeIds: selectedFeeTypeIds
    }), [instituteId, sessionId, selectedFeeTypeIds]);

    const { data: dashboardData, isLoading, isFetching, isError, refetch } = useQuery({
        queryKey: getCollectionDashboardQueryKey(requestBody),
        queryFn: () => fetchDashboardCollectionData(requestBody),
        staleTime: 60000,
        enabled: !!instituteId
    });

    // --- Derived Data for UI ---
    const totalDue = useMemo(() => {
        if (!dashboardData) return 0;
        return dashboardData.projectedRevenue - dashboardData.collectedToDate;
    }, [dashboardData]);

    const collectionRate = useMemo(() => {
        if (!dashboardData) return 0;
        return calcRate(dashboardData.collectedToDate, dashboardData.expectedToDate);
    }, [dashboardData]);

    const summaryCards = useMemo<CollectionSummaryCard[]>(() => {
        if (!dashboardData) return [];
        return [
            { title: t('summaryCards.projectedRevenue'), value: formatCurrency(dashboardData.projectedRevenue) },
            { title: t('summaryCards.tillNowExpected'), value: formatCurrency(dashboardData.expectedToDate) },
            { title: t('summaryCards.tillNowCollected'), value: formatCurrency(dashboardData.collectedToDate) },
            {
                title: t('summaryCards.totalOverdue'),
                value: formatCurrency(dashboardData.totalOverdue),
                tone: dashboardData.totalOverdue > 0 ? 'danger' : 'neutral',
            },
            { title: t('summaryCards.totalDue'), value: formatCurrency(totalDue) },
        ];
    }, [dashboardData, totalDue, t]);

    const classRows = useMemo<ClassCollection[]>(
        () =>
            (dashboardData?.classWiseBreakdown ?? []).map((row) => ({
                className:
                    row.packageSessionId === UNLINKED_CLASS_ID ? t('unlinked.name') : row.className,
                unlinked: row.packageSessionId === UNLINKED_CLASS_ID,
                projectedRevenue: row.projectedRevenue,
                expectedToDate: row.expectedToDate,
                collectedToDate: row.collectedToDate,
                collectionRate: calcRate(row.collectedToDate, row.expectedToDate),
            })),
        [dashboardData, t]
    );

    const { data: offlineModes } = useOfflinePaymentModes(instituteId);

    const paymentModes = useMemo<PaymentModeShare[]>(() => {
        if (!dashboardData?.paymentModeBreakdown?.length) return [];

        // Add up into parts: gateway categories, and one part per institute offline mode
        // (labelled as the institute named it). Several keys can land in the same part.
        const slices = new Map<string, { name: string; amount: number }>();
        let grandTotal = 0;
        for (const entry of dashboardData.paymentModeBreakdown) {
            const key = (entry.vendor || '').toUpperCase();
            const category = VENDOR_CATEGORY_MAP[key];
            const mode = category ? undefined : offlineModes?.modes.find((m) => m.code === key);
            const sliceKey = category ?? (mode ? `MODE:${key}` : 'OTHER');
            const existing = slices.get(sliceKey);
            if (existing) {
                existing.amount += entry.amount;
            } else {
                slices.set(sliceKey, {
                    name: mode ? mode.label : categoryLabel(category ?? 'OTHER', t),
                    amount: entry.amount,
                });
            }
            grandTotal += entry.amount;
        }

        if (grandTotal === 0) return [];

        return Array.from(slices.values())
            .map((s) => ({
                name: s.name,
                share: parseFloat(((s.amount / grandTotal) * 100).toFixed(1)),
            }))
            .sort((a, b) => b.share - a.share);
    }, [dashboardData, offlineModes, t]);

    return {
        sessionId,
        setSessionId,
        availableSessions,
        selectedFeeTypeIds,
        setSelectedFeeTypeIds,
        feeTypeOptions,
        dashboardData,
        isLoading,
        isFetching,
        isError,
        refetch,
        summaryCards,
        classRows,
        paymentModes,
        collectionRate,
    };
};
