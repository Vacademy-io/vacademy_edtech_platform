import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import { getAllRoles } from '@/routes/manage-custom-teams/-services/custom-team-services';
import {
    CONTENT_OWNERSHIP_QUERY_KEY,
    cleanRoleNames,
    fetchContentOwnership,
    isRoleSelected,
    saveContentOwnership,
    type ContentOwnershipValues,
} from '@/services/content-ownership-settings';

const NAMESPACE = 'settingsCourseSettings';

/** Built-in roles the branch rule never limits, so they are not offered. */
const BUILT_IN_ROLES = new Set(['ADMIN', 'TEACHER', 'STUDENT']);

/**
 * Branch lectures: limit branch staff to their own lectures, and pick the roles
 * that may still change shared content. Admins only; renders nothing for anyone else.
 */
export function BranchLecturesCard() {
    const instituteId = getCurrentInstituteId() ?? '';
    const isAdmin = isAdminForInstitute(instituteId);
    if (!instituteId || !isAdmin) return null;
    return <BranchLecturesCardBody instituteId={instituteId} />;
}

function BranchLecturesCardBody({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation(NAMESPACE);
    const queryClient = useQueryClient();

    const query = useQuery({
        queryKey: [CONTENT_OWNERSHIP_QUERY_KEY, instituteId],
        queryFn: () => fetchContentOwnership(instituteId),
        retry: 1,
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
    });
    const rolesQuery = useQuery({
        queryKey: ['branch-lectures-roles', instituteId],
        queryFn: getAllRoles,
        retry: 1,
        refetchOnWindowFocus: false,
    });

    const [draft, setDraft] = useState<ContentOwnershipValues | null>(null);
    const [saving, setSaving] = useState(false);
    useEffect(() => {
        if (query.data) setDraft(query.data);
    }, [query.data]);

    // The institute's roles, plus any saved name no longer listed so it can be cleared.
    const roleNames = useMemo(() => {
        const listed: string[] = Array.isArray(rolesQuery.data)
            ? cleanRoleNames(
                  (rolesQuery.data as Array<{ name?: string | null }>).map((r) => r?.name ?? '')
              )
            : [];
        const offered = listed.filter((name) => !BUILT_IN_ROLES.has(name.trim().toUpperCase()));
        (draft?.sharedContentRoles ?? []).forEach((name) => {
            if (!isRoleSelected(offered, name)) offered.push(name);
        });
        return offered;
    }, [rolesQuery.data, draft?.sharedContentRoles]);

    const dirty =
        !!draft &&
        !!query.data &&
        (draft.branchLectures !== query.data.branchLectures ||
            draft.sharedContentRoles.length !== query.data.sharedContentRoles.length ||
            draft.sharedContentRoles.some((n) => !isRoleSelected(query.data.sharedContentRoles, n)));

    const toggleRole = (name: string, checked: boolean) => {
        setDraft((prev) => {
            if (!prev) return prev;
            const others = prev.sharedContentRoles.filter((n) => !isRoleSelected([name], n));
            return { ...prev, sharedContentRoles: checked ? [...others, name] : others };
        });
    };

    const save = async () => {
        if (!draft) return;
        setSaving(true);
        try {
            const saved = await saveContentOwnership(instituteId, draft);
            queryClient.setQueryData([CONTENT_OWNERSHIP_QUERY_KEY, instituteId], saved);
            setDraft(saved);
            toast.success(t('branchLectures.saved'));
        } catch {
            toast.error(t('branchLectures.saveFailed'));
        } finally {
            setSaving(false);
        }
    };

    return (
        <Card>
            <CardHeader>
                <CardTitle>{t('branchLectures.title')}</CardTitle>
                <CardDescription>{t('branchLectures.description')}</CardDescription>
            </CardHeader>
            <CardContent>
                {query.isPending && (
                    <div className="flex flex-col gap-4">
                        <Skeleton className="h-10 w-full" />
                        <Skeleton className="h-10 w-full" />
                    </div>
                )}
                {query.isError && (
                    <div className="flex flex-wrap items-center gap-3 text-body text-danger-600">
                        {t('branchLectures.loadFailed')}
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={() => void query.refetch()}
                        >
                            {t('branchLectures.retry')}
                        </MyButton>
                    </div>
                )}
                {query.isSuccess && draft && (
                    <div className="flex flex-col gap-5">
                        <div className="flex items-start justify-between gap-4">
                            <div className="flex min-w-0 flex-col gap-1">
                                <Label htmlFor="branch-lectures-switch">
                                    {t('branchLectures.limit.label')}
                                </Label>
                                <p className="text-caption text-neutral-500">
                                    {t('branchLectures.limit.help')}
                                </p>
                            </div>
                            <Switch
                                id="branch-lectures-switch"
                                checked={draft.branchLectures}
                                onCheckedChange={(checked) =>
                                    setDraft((prev) =>
                                        prev ? { ...prev, branchLectures: checked } : prev
                                    )
                                }
                            />
                        </div>
                        {draft.branchLectures && (
                            <div className="flex flex-col gap-3">
                                <div className="flex flex-col gap-1">
                                    <span className="text-subtitle font-semibold">
                                        {t('branchLectures.shared.label')}
                                    </span>
                                    <p className="text-caption text-neutral-500">
                                        {t('branchLectures.shared.help')}
                                    </p>
                                </div>
                                {rolesQuery.isPending && <Skeleton className="h-8 w-full" />}
                                {rolesQuery.isError && (
                                    <p className="text-caption text-danger-600">
                                        {t('branchLectures.shared.rolesFailed')}
                                    </p>
                                )}
                                {rolesQuery.isSuccess && roleNames.length === 0 && (
                                    <p className="text-caption text-neutral-500">
                                        {t('branchLectures.shared.noRoles')}
                                    </p>
                                )}
                                {roleNames.length > 0 && (
                                    <div className="flex flex-col gap-2">
                                        {roleNames.map((name, index) => {
                                            const id = `shared-content-role-${index}`;
                                            return (
                                                <div key={name} className="flex items-center gap-2">
                                                    <Checkbox
                                                        id={id}
                                                        checked={isRoleSelected(
                                                            draft.sharedContentRoles,
                                                            name
                                                        )}
                                                        onCheckedChange={(checked) =>
                                                            toggleRole(name, checked === true)
                                                        }
                                                    />
                                                    <Label htmlFor={id} className="font-normal">
                                                        {name}
                                                    </Label>
                                                </div>
                                            );
                                        })}
                                    </div>
                                )}
                            </div>
                        )}
                        <div className="flex justify-end">
                            <MyButton
                                type="button"
                                buttonType="primary"
                                disable={!dirty || saving}
                                onClick={() => void save()}
                            >
                                {saving ? t('branchLectures.saving') : t('branchLectures.save')}
                            </MyButton>
                        </div>
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
