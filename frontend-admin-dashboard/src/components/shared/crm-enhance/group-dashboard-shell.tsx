import { useEffect, useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { Skeleton } from '@/components/ui/skeleton';
import { getRolesForCurrentInstitute } from '@/lib/auth/instituteUtils';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';

export const useIsInstituteAdmin = () =>
    useMemo(() => getRolesForCurrentInstitute().includes('ADMIN'), []);

/**
 * Page frame for the admin group dashboards: heading, actions, and the admin-only,
 * loading and error states. The numbers inside cover the whole institute, so
 * anyone who is not an admin sees a short note instead.
 */
export function GroupDashboardShell({
    title,
    subtitle,
    actions,
    isAdmin,
    isLoading,
    isError,
    onRetry,
    children,
}: {
    title: string;
    subtitle: string;
    actions?: React.ReactNode;
    isAdmin: boolean;
    isLoading: boolean;
    isError: boolean;
    /** Asks for the numbers again. */
    onRetry?: () => void;
    children: React.ReactNode;
}) {
    const { t } = useTranslation('crmPages');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(title);
    }, [setNavHeading, title]);
    return (
        <LayoutContainer>
            <div className="flex flex-col gap-5">
                <PageHeader
                    title={title}
                    description={subtitle}
                    actions={
                        isAdmin &&
                        actions && (
                            <div className="flex flex-wrap items-center gap-2">{actions}</div>
                        )
                    }
                />
                {!isAdmin ? (
                    <EmptyState title={t('groupDash.adminOnly')} />
                ) : isLoading ? (
                    <div className="flex flex-col gap-4">
                        <Skeleton className="h-64 rounded-xl" />
                        <Skeleton className="h-64 rounded-xl" />
                    </div>
                ) : isError ? (
                    <ErrorState title={t('groupDash.error')} onRetry={onRetry} />
                ) : (
                    children
                )}
            </div>
        </LayoutContainer>
    );
}

/** A static row list in the shape MyTable expects (no server paging). */
export const staticTableData = <T,>(rows: T[]) => ({
    content: rows,
    total_pages: 1,
    page_no: 0,
    page_size: rows.length,
    total_elements: rows.length,
    last: true,
});

/** Backend timestamps arrive as epoch millis or ISO without a zone (UTC). */
export const toDate = (v: string | number | null | undefined): Date | null => {
    if (v === null || v === undefined || v === '') return null;
    if (typeof v === 'number') return new Date(v);
    const hasTz = /Z$|[+-]\d{2}:?\d{2}$/i.test(v);
    const d = new Date(hasTz ? v : `${v.replace(' ', 'T')}Z`);
    return Number.isNaN(d.getTime()) ? null : d;
};
