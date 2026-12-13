import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import {
    BRANCH_ACCESS_QUERY_KEY,
    fetchStaffSeeOnlyAssignedBranches,
    saveStaffSeeOnlyAssignedBranches,
} from '@/services/branch-access-settings';

const NAMESPACE = 'settingsBillingIdentities';

/**
 * Whether staff who are not institute admins see every centre or only the centres assigned to
 * them. Rendered only for an institute that has centres (the parent decides).
 */
export function BranchAccessCard({
    instituteId,
    centreTerm,
    centresTerm,
}: {
    instituteId: string;
    centreTerm: string;
    centresTerm: string;
}) {
    const { t } = useTranslation(NAMESPACE);
    const queryClient = useQueryClient();
    const terms = { centre: centreTerm, centres: centresTerm };
    const [saving, setSaving] = useState(false);

    const query = useQuery({
        queryKey: [BRANCH_ACCESS_QUERY_KEY, instituteId],
        queryFn: () => fetchStaffSeeOnlyAssignedBranches(instituteId),
        retry: 1,
        refetchOnWindowFocus: false,
    });

    const change = async (checked: boolean) => {
        setSaving(true);
        try {
            const saved = await saveStaffSeeOnlyAssignedBranches(instituteId, checked);
            queryClient.setQueryData([BRANCH_ACCESS_QUERY_KEY, instituteId], saved);
            toast.success(t('branchAccess.saved'));
        } catch {
            toast.error(t('branchAccess.saveFailed'));
        } finally {
            setSaving(false);
        }
    };

    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('branchAccess.title', terms)}</CardTitle>
                <CardDescription>{t('branchAccess.description', terms)}</CardDescription>
            </CardHeader>
            <CardContent>
                {query.isPending && <Skeleton className="h-10 w-full" />}
                {query.isError && (
                    <div className="flex flex-wrap items-center gap-3 text-body text-danger-600">
                        {t('branchAccess.loadFailed')}
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={() => void query.refetch()}
                        >
                            {t('retry')}
                        </MyButton>
                    </div>
                )}
                {query.isSuccess && (
                    <div className="flex items-start justify-between gap-4">
                        <div className="flex min-w-0 flex-col gap-1">
                            <label htmlFor="branch-access-switch" className="text-subtitle font-medium">
                                {t('branchAccess.label', terms)}
                            </label>
                            <p className="text-caption text-neutral-500">
                                {t('branchAccess.help', terms)}
                            </p>
                        </div>
                        <Switch
                            id="branch-access-switch"
                            checked={query.data}
                            disabled={saving}
                            onCheckedChange={(checked) => void change(checked)}
                        />
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
