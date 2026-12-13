/**
 * Settings → Billing identities (institute ADMIN only).
 *
 * A billing identity is the seller printed on invoices and receipts: name, address, tax number
 * and, with a number prefix, its own number series. Which one applies, first answer wins: the
 * centre's own identity, else the institute's default identity, else Invoice Settings.
 *
 * An institute without centres sees the list and the form only: the centre column, the centre
 * picker and the centre rules card appear once the institute has centres.
 */
import { useMemo, useState, type MouseEvent } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import type { ColumnDef } from '@tanstack/react-table';
import { DotsThree, Info, PencilSimple, Plus, WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyPagination } from '@/components/design-system/pagination';
import { StatusChip } from '@/components/design-system/status-chips';
import { MyTable } from '@/components/design-system/table';
import { Alert, AlertDescription } from '@/components/ui/alert';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { getInstituteId } from '@/constants/helper';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useInstituteCentres } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';
import {
    BILLING_PROFILES_QUERY_KEY,
    billingProfileErrorMessage,
    deleteBillingProfile,
    isActiveProfile,
    listBillingProfiles,
    toBillingProfileWrite,
    updateBillingProfile,
    type BillingProfile,
} from '@/services/billing-profiles';
import { useClientPage } from '../ClassroomPanels/TableParts';
import { BillingIdentityFormDialog } from './BillingIdentityFormDialog';
import { CentreRulesCard } from './CentreRulesCard';
import { BranchAccessCard } from './BranchAccessCard';

const NAMESPACE = 'settingsBillingIdentities';

type FormTarget = { profile: BillingProfile | null } | null;

export default function BillingIdentitySettings() {
    const { t } = useTranslation(NAMESPACE);
    const queryClient = useQueryClient();
    const instituteId = getInstituteId() ?? '';
    const { centres, hasCentres, centreTerm } = useInstituteCentres();
    const centresTerm = getTerminologyPlural(OtherTerms.SubOrg, SystemTerms.SubOrg);

    const [formTarget, setFormTarget] = useState<FormTarget>(null);
    const [deleteTarget, setDeleteTarget] = useState<BillingProfile | null>(null);

    const profilesQuery = useQuery({
        queryKey: [BILLING_PROFILES_QUERY_KEY, instituteId],
        queryFn: () => listBillingProfiles(instituteId),
        enabled: !!instituteId,
        retry: 1,
    });
    const profiles = useMemo(() => profilesQuery.data ?? [], [profilesQuery.data]);
    const hasData = profilesQuery.data !== undefined;
    const refresh = () =>
        queryClient.invalidateQueries({ queryKey: [BILLING_PROFILES_QUERY_KEY, instituteId] });

    const centreNames = useMemo(() => {
        const names: Record<string, string> = {};
        centres.forEach((centre) => {
            names[centre.id] = centre.name;
        });
        return names;
    }, [centres]);

    /** "North, South and 2 others": names this user can see, then a count of the rest. */
    const describeCentres = (centreIds: readonly string[] | null | undefined): string => {
        const ids = centreIds ?? [];
        const known = ids.map((id) => centreNames[id]).filter((name): name is string => !!name);
        const unknown = ids.length - known.length;
        if (unknown > 0) {
            known.push(
                unknown === 1
                    ? t('cells.unknownCentre')
                    : t('cells.unknownCentres', { count: unknown })
            );
        }
        return known.join(', ');
    };

    const makeDefault = async (profile: BillingProfile) => {
        try {
            await updateBillingProfile(
                instituteId,
                profile.id,
                toBillingProfileWrite(profile, { is_default: true })
            );
            toast.success(t('toasts.madeDefault', { name: profile.name }));
        } catch (error) {
            toast.error(billingProfileErrorMessage(error) ?? t('toasts.makeDefaultFailed'));
        } finally {
            await refresh();
        }
    };

    const columns = useMemo<ColumnDef<BillingProfile>[]>(() => {
        const dash = t('cells.none');
        const list: ColumnDef<BillingProfile>[] = [
            {
                id: 'name',
                header: t('columns.name'),
                size: 240,
                cell: ({ row }) => (
                    <div className="flex min-w-0 flex-wrap items-center gap-2">
                        <span className="truncate text-body font-semibold text-neutral-800">
                            {row.original.name}
                        </span>
                        {row.original.is_default && (
                            <StatusChip
                                text={t('badges.default')}
                                textSize="text-caption"
                                status="SUCCESS"
                                showIcon={false}
                            />
                        )}
                        {!isActiveProfile(row.original) && (
                            <StatusChip
                                text={t('badges.inactive')}
                                textSize="text-caption"
                                status="WARNING"
                                showIcon={false}
                            />
                        )}
                    </div>
                ),
            },
            {
                id: 'legal_name',
                header: t('columns.legalName'),
                size: 200,
                cell: ({ row }) => (
                    <span className="block truncate" title={row.original.legal_name ?? undefined}>
                        {row.original.legal_name || dash}
                    </span>
                ),
            },
            {
                id: 'tax_id',
                header: t('columns.taxId'),
                size: 190,
                cell: ({ row }) => {
                    const { tax_id: taxId, tax_id_label: label } = row.original;
                    if (!taxId) return dash;
                    return label ? `${label}: ${taxId}` : taxId;
                },
            },
            {
                id: 'number_prefix',
                header: t('columns.numberPrefix'),
                size: 170,
                cell: ({ row }) =>
                    row.original.number_prefix ? (
                        <span className="font-mono text-body">{row.original.number_prefix}</span>
                    ) : (
                        <span className="text-caption text-neutral-500">
                            {t('cells.sharedSeries')}
                        </span>
                    ),
            },
        ];
        if (hasCentres) {
            list.push({
                id: 'centres',
                header: t('columns.centres', { centres: centresTerm }),
                size: 220,
                cell: ({ row }) => {
                    const names = describeCentres(row.original.centre_ids);
                    return names ? (
                        <span className="block truncate" title={names}>
                            {names}
                        </span>
                    ) : (
                        <span className="text-caption text-neutral-500">
                            {t('cells.noCentres')}
                        </span>
                    );
                },
            });
        }
        list.push(
            {
                id: 'documents_issued',
                header: () => <div className="text-end">{t('columns.documentsIssued')}</div>,
                size: 130,
                cell: ({ row }) => (
                    <div className="text-end tabular-nums">
                        {row.original.documents_issued ?? 0}
                    </div>
                ),
            },
            {
                id: 'actions',
                header: () => <span className="sr-only">{t('columns.actions')}</span>,
                size: 110,
                cell: ({ row }) => (
                    <div className="flex items-center justify-end gap-1">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            layoutVariant="icon"
                            scale="medium"
                            aria-label={`${t('actions.edit')}: ${row.original.name}`}
                            onClick={() => setFormTarget({ profile: row.original })}
                        >
                            <PencilSimple />
                        </MyButton>
                        <DropdownMenu>
                            <DropdownMenuTrigger asChild>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    layoutVariant="icon"
                                    scale="medium"
                                    aria-label={`${t('actions.more')}: ${row.original.name}`}
                                >
                                    <DotsThree />
                                </MyButton>
                            </DropdownMenuTrigger>
                            <DropdownMenuContent align="end">
                                {!row.original.is_default && isActiveProfile(row.original) && (
                                    <DropdownMenuItem
                                        onSelect={() => void makeDefault(row.original)}
                                    >
                                        {t('actions.makeDefault')}
                                    </DropdownMenuItem>
                                )}
                                <DropdownMenuItem
                                    className="text-danger-600 focus:text-danger-600"
                                    onSelect={() => setDeleteTarget(row.original)}
                                >
                                    {t('actions.delete')}
                                </DropdownMenuItem>
                            </DropdownMenuContent>
                        </DropdownMenu>
                    </div>
                ),
            }
        );
        return list;
        // describeCentres and makeDefault are rebuilt each render from the values listed here.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [t, hasCentres, centresTerm, centreNames, instituteId]);

    const { page, setPage, totalPages, pageSize, tableData } = useClientPage(profiles);

    return (
        <div className="flex flex-col gap-6 p-4 sm:p-6">
            <Card>
                <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                    <div className="flex min-w-0 flex-col gap-1">
                        <CardTitle>{t('title')}</CardTitle>
                        <CardDescription>{t('description')}</CardDescription>
                    </div>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        className="shrink-0"
                        disable={!hasData}
                        onClick={() => setFormTarget({ profile: null })}
                    >
                        <Plus />
                        {t('add')}
                    </MyButton>
                </CardHeader>
                <CardContent className="flex flex-col gap-4">
                    <Alert>
                        <Info className="size-4" />
                        <AlertDescription className="flex flex-col gap-1">
                            <span>
                                {hasCentres
                                    ? t('rule.withCentres', { centre: centreTerm })
                                    : t('rule.withoutCentres')}
                            </span>
                            <span>{t('gatewayNote')}</span>
                            <span>{t('historyNote')}</span>
                        </AlertDescription>
                    </Alert>

                    {profilesQuery.isPending && (
                        <MyTable<BillingProfile>
                            data={undefined}
                            columns={columns}
                            isLoading
                            error={null}
                            currentPage={0}
                            enableColumnPinning={false}
                        />
                    )}

                    {profilesQuery.isError && !hasData && (
                        <Alert variant="destructive" role="alert">
                            <AlertDescription className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                                <span>{t('loadFailed')}</span>
                                <MyButton
                                    type="button"
                                    buttonType="secondary"
                                    scale="medium"
                                    className="shrink-0"
                                    onClick={() => void profilesQuery.refetch()}
                                >
                                    {t('retry')}
                                </MyButton>
                            </AlertDescription>
                        </Alert>
                    )}

                    {hasData && profilesQuery.isError && (
                        <div
                            role="status"
                            className="flex flex-wrap items-center gap-2 text-caption text-warning-600"
                        >
                            <WarningCircle className="size-4 shrink-0" />
                            <span>{t('staleNote')}</span>
                            <MyButton
                                type="button"
                                buttonType="text"
                                scale="small"
                                onClick={() => void profilesQuery.refetch()}
                            >
                                {t('retry')}
                            </MyButton>
                        </div>
                    )}

                    {hasData && profiles.length === 0 && (
                        <div className="flex flex-col items-center gap-3 rounded-lg border border-dashed border-neutral-300 p-6 text-center sm:p-8">
                            <p className="text-subtitle font-semibold text-neutral-800">
                                {t('empty.title')}
                            </p>
                            <p className="max-w-xl text-body text-neutral-600">{t('empty.body')}</p>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => setFormTarget({ profile: null })}
                            >
                                <Plus />
                                {t('add')}
                            </MyButton>
                        </div>
                    )}

                    {hasData && profiles.length > 0 && (
                        <>
                            <div className="overflow-x-auto">
                                <MyTable<BillingProfile>
                                    data={tableData}
                                    columns={columns}
                                    isLoading={false}
                                    error={null}
                                    currentPage={page}
                                    enableColumnPinning={false}
                                    fillContainer
                                />
                            </div>
                            {totalPages > 1 && (
                                <MyPagination
                                    currentPage={page}
                                    totalPages={totalPages}
                                    onPageChange={setPage}
                                    totalElements={profiles.length}
                                    pageSize={pageSize}
                                />
                            )}
                        </>
                    )}
                </CardContent>
            </Card>

            {hasCentres && instituteId && (
                <CentreRulesCard instituteId={instituteId} centreTerm={centreTerm} />
            )}

            {hasCentres && instituteId && (
                <BranchAccessCard
                    instituteId={instituteId}
                    centreTerm={centreTerm}
                    centresTerm={centresTerm}
                />
            )}

            <BillingIdentityFormDialog
                open={formTarget !== null}
                instituteId={instituteId}
                profile={formTarget?.profile ?? null}
                profiles={profiles}
                centres={centres}
                hasCentres={hasCentres}
                centreTerm={centreTerm}
                centresTerm={centresTerm}
                onClose={() => setFormTarget(null)}
                onSaved={async ({ created, centresFailed }) => {
                    setFormTarget(null);
                    if (centresFailed) {
                        toast.warning(t('toasts.centresPartlySaved', { centres: centresTerm }));
                    } else {
                        toast.success(created ? t('toasts.created') : t('toasts.updated'));
                    }
                    await refresh();
                }}
            />

            <DeleteIdentityDialog
                target={deleteTarget}
                hasDefault={profiles.some(
                    (p) => p.is_default && isActiveProfile(p) && p.id !== deleteTarget?.id
                )}
                centresTerm={centresTerm}
                describeCentres={describeCentres}
                onCancel={() => setDeleteTarget(null)}
                onConfirm={async (profile) => {
                    await deleteBillingProfile(instituteId, profile.id);
                    setDeleteTarget(null);
                    toast.success(t('toasts.deleted'));
                    await refresh();
                }}
            />
        </div>
    );
}

/**
 * Deleting an identity that centres still use succeeds on the server, so this dialog is the
 * only place the admin is told which centres fall back, and to what.
 */
function DeleteIdentityDialog({
    target,
    hasDefault,
    centresTerm,
    describeCentres,
    onCancel,
    onConfirm,
}: {
    target: BillingProfile | null;
    /** Another identity is the active default, so centres fall back to it. */
    hasDefault: boolean;
    centresTerm: string;
    describeCentres: (centreIds: readonly string[] | null | undefined) => string;
    onCancel: () => void;
    onConfirm: (profile: BillingProfile) => Promise<void>;
}) {
    const { t } = useTranslation(NAMESPACE);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [seenId, setSeenId] = useState<string | null>(null);

    // A new target starts clean (state reset during render, no effect needed).
    if ((target?.id ?? null) !== seenId) {
        setSeenId(target?.id ?? null);
        setBusy(false);
        setError(null);
    }

    const confirm = async (event: MouseEvent) => {
        event.preventDefault();
        if (busy || !target) return;
        setBusy(true);
        setError(null);
        try {
            await onConfirm(target);
        } catch (failure) {
            setError(billingProfileErrorMessage(failure) ?? t('delete.failed'));
        } finally {
            setBusy(false);
        }
    };

    const assigned = target?.centre_ids ?? [];
    return (
        <AlertDialog
            open={target !== null}
            onOpenChange={(next) => {
                if (!next && !busy) onCancel();
            }}
        >
            <AlertDialogContent>
                <AlertDialogHeader>
                    <AlertDialogTitle>
                        {t('delete.title', { name: target?.name ?? '' })}
                    </AlertDialogTitle>
                    <AlertDialogDescription asChild>
                        <div className="flex flex-col gap-2 text-body text-neutral-600">
                            <p>{t('delete.body')}</p>
                            {assigned.length > 0 && (
                                <p className="font-semibold text-neutral-800">
                                    {t(
                                        hasDefault
                                            ? 'delete.centresFallBack'
                                            : 'delete.centresFallBackNoDefault',
                                        { centres: centresTerm, names: describeCentres(assigned) }
                                    )}
                                </p>
                            )}
                            {target?.is_default && isActiveProfile(target) && (
                                <p>{t('delete.isDefault')}</p>
                            )}
                        </div>
                    </AlertDialogDescription>
                </AlertDialogHeader>
                {error && (
                    <Alert variant="destructive" role="alert">
                        <AlertDescription>{error}</AlertDescription>
                    </Alert>
                )}
                <AlertDialogFooter>
                    <AlertDialogCancel disabled={busy}>{t('form.cancel')}</AlertDialogCancel>
                    <AlertDialogAction
                        onClick={confirm}
                        disabled={busy}
                        className="bg-danger-600 text-white hover:bg-danger-500"
                    >
                        {busy ? t('delete.working') : t('delete.confirm')}
                    </AlertDialogAction>
                </AlertDialogFooter>
            </AlertDialogContent>
        </AlertDialog>
    );
}
