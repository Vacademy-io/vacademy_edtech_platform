// @ts-nocheck
import React, { useState, useMemo } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import {
    CaretDown,
    ChalkboardTeacher,
    Plus,
    Receipt,
    Scales,
    Stack,
    WarningCircle,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { StatusPill } from '@/components/design-system/status-chips';
import { Skeleton } from '@/components/ui/skeleton';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { QuickViews, StatStrip } from '@/components/shared/crm-enhance';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { cn } from '@/lib/utils';
import { formatCurrency } from '@/utils/finance-utils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useCPOFullDetails, useCreateCPO, useInstituteCPOList } from '../-services/cpo-service';
import type { CPOPackage, CPOFeeType } from '../-types/cpo-types';
import CreateCPODialog from './CreateCPODialog';
import { buildCreateCPOPayload } from './CreateCPODialog';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { SectionCard } from '@/components/design-system/section-card';
import {
    Table,
    TableBody,
    TableCell,
    TableFooter,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';
import { codeToWords, formatDate } from '@/lib/formatters';
import { SearchField } from '@/components/design-system/search-field';

// Radix Select cannot hold an empty value, so "All classes" uses a sentinel.
const ALL_CLASSES = '__all__';
const ALL_STATUSES = 'ALL';

const planTotal = (pkg: CPOPackage) =>
    (pkg.fee_types ?? []).reduce((sum, ft) => sum + (ft.assigned_fee_value?.amount ?? 0), 0);

// ─── Sub-components ─────────────────────────────────────────────────────────────

/** The full amount: a plan is read to the rupee, not as "1.20 L". */
const rupees = (amount: number) => `₹${amount.toLocaleString('en-IN')}`;

function FeeTypeRow({
    feeType,
    isExpanded,
    onToggle,
    isLoadingInstallments = false,
}: {
    feeType: CPOFeeType;
    isExpanded: boolean;
    onToggle: () => void;
    isLoadingInstallments?: boolean;
}) {
    const { t } = useTranslation('financialManagementInstallmentPlansTab');
    const assigned_fee_value = feeType.assigned_fee_value ?? {
        amount: 0,
        no_of_installments: 0,
        has_installment: false,
        is_refundable: false,
        has_penalty: false,
        penalty_percentage: null,
        installments: [],
        status: 'ACTIVE',
    };
    const installments = assigned_fee_value.installments ?? [];
    const hasInstallments = assigned_fee_value.has_installment && installments.length > 0;
    const facts = [
        feeType.is_optional && t('feeType.optional'),
        assigned_fee_value.is_refundable && t('feeType.refundable'),
        assigned_fee_value.has_penalty &&
            t('feeType.penalty', { percent: assigned_fee_value.penalty_percentage }),
    ].filter(Boolean);

    return (
        <div>
            <button
                type="button"
                onClick={onToggle}
                aria-expanded={isExpanded}
                title={feeType.code}
                className="flex w-full items-center gap-4 px-4 py-3 text-start transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring md:px-5"
            >
                <span className="min-w-0 flex-1">
                    <span className="block truncate text-body font-medium text-neutral-900">
                        {feeType.name}
                    </span>
                    <span className="block truncate text-caption text-neutral-600 empty:hidden">
                        {[feeType.description !== feeType.name && feeType.description, ...facts]
                            .filter(Boolean)
                            .join(' · ')}
                    </span>
                </span>
                <span className="text-end">
                    <span className="block text-body font-medium tabular-nums text-neutral-900">
                        {rupees(assigned_fee_value.amount)}
                    </span>
                    <span className="block text-caption text-neutral-600">
                        {t('feeType.installmentCount', {
                            count: assigned_fee_value.no_of_installments,
                        })}
                    </span>
                </span>
                <CaretDown
                    size={16}
                    className={cn(
                        'shrink-0 text-neutral-500 transition-transform',
                        isExpanded && 'rotate-180'
                    )}
                />
            </button>

            {isExpanded && isLoadingInstallments && (
                <p className="px-4 pb-3 text-body text-neutral-600 md:px-5">
                    {t('feeType.loadingInstallments')}
                </p>
            )}

            {isExpanded && !isLoadingInstallments && hasInstallments && (
                <div className="border-t border-neutral-100 bg-neutral-50 px-1 md:px-2">
                    <Table>
                        <TableHeader>
                            <TableRow>
                                <TableHead>{t('feeType.columns.number')}</TableHead>
                                <TableHead>{t('feeType.columns.dueDate')}</TableHead>
                                <TableHead>{t('feeType.columns.startDate')}</TableHead>
                                <TableHead>{t('feeType.columns.endDate')}</TableHead>
                                <TableHead>{t('feeType.columns.status')}</TableHead>
                                <TableHead className="text-end">
                                    {t('feeType.columns.amount')}
                                </TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {installments.map((inst) => (
                                <TableRow key={inst.id}>
                                    <TableCell className="tabular-nums">
                                        {inst.installment_number}
                                    </TableCell>
                                    <TableCell className="font-medium">
                                        {formatDate(inst.due_date)}
                                    </TableCell>
                                    <TableCell>
                                        {inst.start_date ? formatDate(inst.start_date) : '–'}
                                    </TableCell>
                                    <TableCell>
                                        {inst.end_date ? formatDate(inst.end_date) : '–'}
                                    </TableCell>
                                    <TableCell>
                                        <StatusPill
                                            tone={
                                                inst.status === 'PAID'
                                                    ? 'success'
                                                    : inst.status === 'PENDING'
                                                      ? 'warning'
                                                      : 'neutral'
                                            }
                                        >
                                            {codeToWords(inst.status)}
                                        </StatusPill>
                                    </TableCell>
                                    <TableCell className="text-end font-medium tabular-nums">
                                        {rupees(inst.amount)}
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                        <TableFooter>
                            <TableRow>
                                <TableCell colSpan={5}>{t('feeType.total')}</TableCell>
                                <TableCell className="text-end tabular-nums">
                                    {rupees(installments.reduce((sum, i) => sum + i.amount, 0))}
                                </TableCell>
                            </TableRow>
                        </TableFooter>
                    </Table>
                </div>
            )}

            {isExpanded && !isLoadingInstallments && !hasInstallments && (
                <p className="px-4 pb-3 text-body text-neutral-600 md:px-5">
                    {t('feeType.noSchedule', { amount: rupees(assigned_fee_value.amount) })}
                </p>
            )}
        </div>
    );
}

function PackageCard({ pkg, allBatches = [] }: { pkg: CPOPackage; allBatches?: any[] }) {
    const { t } = useTranslation('financialManagementInstallmentPlansTab');
    const { t: tFlex } = useTranslation('financialManagementFlexibleSchedule');
    const [expandedFeeTypes, setExpandedFeeTypes] = useState<Set<string>>(new Set());
    const shouldFetchFullDetails = expandedFeeTypes.size > 0;

    const {
        data: fullCPO,
        isLoading: isLoadingFullCPO,
        isFetching: isFetchingFullCPO,
    } = useCPOFullDetails(pkg.id, shouldFetchFullDetails);

    const feeTypesForRender = fullCPO?.fee_types?.length ? fullCPO.fee_types : pkg.fee_types ?? [];

    const totalAmount = feeTypesForRender.reduce(
        (sum, ft) => sum + (ft.assigned_fee_value?.amount ?? 0),
        0
    );

    const toggleFeeType = (id: string) => {
        setExpandedFeeTypes((prev) => {
            const next = new Set(prev);
            if (next.has(id)) next.delete(id);
            else next.add(id);
            return next;
        });
    };

    const linkedClasses = (pkg.package_session_links ?? [])
        .map((link) => ({ link, batch: allBatches.find((b) => b.id === link.package_session_id) }))
        .filter(({ batch }) => !batch || batch.is_parent === true || !batch.parent_id)
        .map(({ link, batch }) =>
            batch
                ? `${batch.level.level_name}${batch.name ? ` – ${batch.name}` : ''}`
                : link.package_session_id.slice(0, 8)
        );

    return (
        <SectionCard
            flush
            title={
                <span className="flex flex-wrap items-center gap-2">
                    {pkg.name}
                    <StatusPill tone={pkg.status === 'ACTIVE' ? 'success' : 'warning'}>
                        {codeToWords(pkg.status)}
                    </StatusPill>
                </span>
            }
            description={
                [linkedClasses.join(', '), pkg.schedule_mode === 'FLEXIBLE' && tFlex('badge')]
                    .filter(Boolean)
                    .join(' · ') || undefined
            }
            actions={
                <div className="text-end">
                    <div className="text-body text-neutral-600">
                        <Trans
                            i18nKey="package.totalLabel"
                            ns="financialManagementInstallmentPlansTab"
                            values={{ amount: rupees(totalAmount) }}
                            components={{
                                b: <span className="text-title tabular-nums text-neutral-900" />,
                            }}
                        />
                    </div>
                    <div className="text-caption text-neutral-600">
                        {t('package.feeTypeCount', { count: feeTypesForRender.length })}
                    </div>
                </div>
            }
            bodyClassName="divide-y divide-neutral-100"
        >
            {feeTypesForRender.map((ft) => (
                <FeeTypeRow
                    key={ft.id}
                    feeType={ft}
                    isExpanded={expandedFeeTypes.has(ft.id)}
                    onToggle={() => toggleFeeType(ft.id)}
                    isLoadingInstallments={
                        expandedFeeTypes.has(ft.id) && (isLoadingFullCPO || isFetchingFullCPO)
                    }
                />
            ))}
        </SectionCard>
    );
}

// ─── Main Component ─────────────────────────────────────────────────────────────

export default function InstallmentPlansTab() {
    const { t } = useTranslation('financialManagementInstallmentPlansTab');
    const terms = instituteTerms();
    const [selectedSessionId, setSelectedSessionId] = useState<string>('');
    const [selectedPackageSessionId, setSelectedPackageSessionId] = useState<string | null>(null);
    const [showCreateDialog, setShowCreateDialog] = useState(false);
    // View-only refinements of the already-loaded list (no request).
    const [statusView, setStatusView] = useState<string>(ALL_STATUSES);
    const [search, setSearch] = useState('');

    // Get batches (classes) from institute store
    const instituteDetails = useInstituteDetailsStore((s) => s.instituteDetails);
    const batches = useMemo(() => {
        return instituteDetails?.batches_for_sessions ?? [];
    }, [instituteDetails]);

    // Derive unique sessions from batches
    const sessions = useMemo(() => {
        const map = new Map<string, { id: string; name: string }>();
        batches.forEach((b) => {
            if (!map.has(b.session.id)) {
                map.set(b.session.id, { id: b.session.id, name: b.session.session_name });
            }
        });
        return Array.from(map.values());
    }, [batches]);

    // Default to first session
    React.useEffect(() => {
        if (!selectedSessionId && sessions.length > 0) {
            setSelectedSessionId(sessions[0].id);
        }
    }, [sessions, selectedSessionId]);

    // Build dropdown options from batches (parent/standalone only, filtered by session)
    const batchOptions = useMemo(() => {
        return batches
            .filter((batch) => batch.is_parent === true || !batch.parent_id)
            .filter((batch) => !selectedSessionId || batch.session.id === selectedSessionId)
            .map((batch) => ({
                id: batch.id,
                label: `${batch.package_dto.package_name} – ${batch.level.level_name}${batch.name ? ` – ${batch.name}` : ''}`,
            }));
    }, [batches, selectedSessionId]);

    // Reset package session filter when session changes
    React.useEffect(() => {
        setSelectedPackageSessionId(null);
    }, [selectedSessionId]);

    // Fetch ALL CPOs for the institute (paginated)
    const { data: cpoListResponse, isLoading, isError, error } = useInstituteCPOList(0, 500);

    // Filter by selected session via package_session_links
    const cpoPackages: CPOPackage[] = useMemo(() => {
        const all = (cpoListResponse?.content ?? []).map((pkg) => ({
            ...pkg,
            fee_types: (pkg.fee_types ?? []).map((ft) => ({
                ...ft,
                assigned_fee_value: {
                    ...(ft.assigned_fee_value ?? {}),
                    installments: ft.assigned_fee_value?.installments ?? [],
                },
            })),
            package_session_links: pkg.package_session_links ?? [],
        }));
        if (!selectedPackageSessionId) return all;
        return all.filter((pkg) =>
            pkg.package_session_links?.some(
                (link) => link.package_session_id === selectedPackageSessionId
            )
        );
    }, [cpoListResponse, selectedPackageSessionId]);

    // Cheap numbers for the summary, from the list already on screen.
    const stats = useMemo(() => {
        const active = cpoPackages.filter((p) => p.status === 'ACTIVE').length;
        const totals = cpoPackages.map(planTotal).filter((v) => v > 0);
        const feeTypeNames = new Set<string>();
        const classIds = new Set<string>();
        let unlinked = 0;
        cpoPackages.forEach((p) => {
            (p.fee_types ?? []).forEach((ft) => feeTypeNames.add(ft.name));
            const links = p.package_session_links ?? [];
            if (links.length === 0) unlinked += 1;
            links.forEach((l) => classIds.add(l.package_session_id));
        });
        const statuses = Array.from(new Set(cpoPackages.map((p) => p.status).filter(Boolean)));
        return {
            active,
            avg: totals.length ? totals.reduce((a, b) => a + b, 0) / totals.length : null,
            priced: totals.length,
            feeTypes: feeTypeNames.size,
            classes: classIds.size,
            unlinked,
            statuses,
        };
    }, [cpoPackages]);

    const visiblePackages = useMemo(() => {
        const q = search.trim().toLowerCase();
        return cpoPackages.filter((pkg) => {
            if (statusView !== ALL_STATUSES && pkg.status !== statusView) return false;
            if (!q) return true;
            return [pkg.name, ...(pkg.fee_types ?? []).map((ft) => ft.name)]
                .filter(Boolean)
                .some((v) => v.toLowerCase().includes(q));
        });
    }, [cpoPackages, statusView, search]);

    // Create CPO mutation
    const createCPOMutation = useCreateCPO();

    const handleCreateSave = (formData: Parameters<typeof buildCreateCPOPayload>[0]) => {
        const payload = buildCreateCPOPayload(formData, batches);
        createCPOMutation.mutate(payload, {
            onSuccess: () => {
                setShowCreateDialog(false);
            },
        });
    };

    const hasPlans = !isLoading && !isError && cpoPackages.length > 0;

    return (
        <div className="flex flex-col gap-6">
            <PageHeader
                title={t('header.title')}
                description={t('header.subtitle')}
                actions={
                    <MyButton onClick={() => setShowCreateDialog(true)}>
                        <Plus />
                        {t('actions.createPlan')}
                    </MyButton>
                }
            />

            {/* ─── Summary ─────────────────────────────────────────────────────── */}
            {(isLoading || hasPlans) && (
                <StatStrip
                    items={[
                        {
                            key: 'plans',
                            icon: Receipt,
                            label: t('redesign.stats.plans'),
                            value: cpoPackages.length,
                            detail: t('redesign.stats.plansDetail', { count: stats.active }),
                            loading: isLoading,
                        },
                        {
                            key: 'avg',
                            icon: Scales,
                            tint: 'success',
                            label: t('redesign.stats.avg'),
                            value: stats.avg === null ? '—' : formatCurrency(Math.round(stats.avg)),
                            detail: t('redesign.stats.avgDetail', { count: stats.priced }),
                            loading: isLoading,
                        },
                        {
                            key: 'feeTypes',
                            icon: Stack,
                            tint: 'info',
                            label: t('redesign.stats.feeTypes'),
                            value: stats.feeTypes,
                            detail: t('redesign.stats.feeTypesDetail'),
                            loading: isLoading,
                        },
                        {
                            key: 'classes',
                            icon: stats.unlinked > 0 ? WarningCircle : ChalkboardTeacher,
                            tint: stats.unlinked > 0 ? 'warning' : 'primary',
                            label: t('redesign.stats.classes', { batches: terms.batches }),
                            value: stats.classes,
                            detail:
                                stats.unlinked > 0
                                    ? t('redesign.stats.unlinked', {
                                          count: stats.unlinked,
                                          batch: terms.batch,
                                      })
                                    : t('redesign.stats.classesDetail'),
                            loading: isLoading,
                        },
                    ]}
                />
            )}

            {hasPlans && stats.statuses.length > 1 && (
                <QuickViews
                    views={[
                        {
                            key: ALL_STATUSES,
                            label: t('redesign.views.all'),
                            count: cpoPackages.length,
                            active: statusView === ALL_STATUSES,
                            onSelect: () => setStatusView(ALL_STATUSES),
                        },
                        ...stats.statuses.map((s) => ({
                            key: s,
                            label: codeToWords(s),
                            count: cpoPackages.filter((p) => p.status === s).length,
                            tone: s === 'ACTIVE' ? ('success' as const) : ('warning' as const),
                            active: statusView === s,
                            onSelect: () => setStatusView(s),
                        })),
                    ]}
                />
            )}

            {/* ─── Toolbar: search + session + class ───────────────────────────── */}
            <div className="flex flex-wrap items-center gap-3">
                <SearchField
                    value={search}
                    placeholder={t('redesign.searchPlaceholder')}
                    onChange={(e) => setSearch(e.target.value)}
                />

                {/* Session selector */}
                <Select value={selectedSessionId} onValueChange={(v) => setSelectedSessionId(v)}>
                    <SelectTrigger
                        className="w-full bg-white sm:w-48"
                        aria-label={t('redesign.sessionAria')}
                    >
                        <SelectValue placeholder={t('redesign.sessionAria')} />
                    </SelectTrigger>
                    <SelectContent>
                        {sessions.map((s) => (
                            <SelectItem key={s.id} value={s.id}>
                                {s.name}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>

                {/* Class selector */}
                <Select
                    value={selectedPackageSessionId ?? ALL_CLASSES}
                    onValueChange={(v) => setSelectedPackageSessionId(v === ALL_CLASSES ? null : v)}
                >
                    <SelectTrigger
                        className="w-full bg-white sm:w-64"
                        aria-label={t('filters.allClasses')}
                    >
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        <SelectItem value={ALL_CLASSES}>{t('filters.allClasses')}</SelectItem>
                        {batchOptions.map((opt) => (
                            <SelectItem key={opt.id} value={opt.id}>
                                {opt.label}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>

                {hasPlans && (
                    <span className="text-caption text-neutral-600 sm:ms-auto">
                        {t('summary.packageCount', { count: visiblePackages.length })}
                    </span>
                )}
            </div>

            {/* ─── Loading ──────────────────────────────────────────────────────── */}
            {isLoading && (
                <div className="flex flex-col gap-4" aria-label={t('loading')}>
                    {[0, 1, 2].map((i) => (
                        <Skeleton key={i} className="h-32 w-full rounded-xl" />
                    ))}
                </div>
            )}

            {/* ─── Error ────────────────────────────────────────────────────────── */}
            {isError && (
                <ErrorState
                    title={t('error.prefix')}
                    message={error instanceof Error ? error.message : t('error.genericMessage')}
                />
            )}

            {/* ─── Empty state ──────────────────────────────────────────────────── */}
            {!isLoading && !isError && cpoPackages.length === 0 && (
                <EmptyState
                    title={t('empty.title')}
                    description={
                        <Trans
                            i18nKey="empty.hint"
                            ns="financialManagementInstallmentPlansTab"
                            values={{ createPlan: t('actions.createPlan') }}
                            components={{ b: <strong /> }}
                        />
                    }
                    action={
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setShowCreateDialog(true)}
                        >
                            <Plus />
                            {t('actions.createPlan')}
                        </MyButton>
                    }
                />
            )}

            {/* Search / status left nothing on screen. */}
            {hasPlans && visiblePackages.length === 0 && (
                <EmptyState title={t('redesign.noMatch')} />
            )}

            {/* ─── Package cards ─────────────────────────────────────────────────── */}
            {visiblePackages.length > 0 && (
                <div className="flex flex-col gap-4">
                    {visiblePackages.map((pkg) => (
                        <PackageCard key={pkg.id} pkg={pkg} allBatches={batches} />
                    ))}
                </div>
            )}

            {/* ─── Create CPO Dialog ─────────────────────────────────────────────── */}
            {showCreateDialog && (
                <CreateCPODialog
                    batchOptions={batchOptions}
                    defaultPackageSessionId={selectedPackageSessionId ?? undefined}
                    isSaving={createCPOMutation.isPending}
                    onSave={handleCreateSave}
                    onClose={() => setShowCreateDialog(false)}
                />
            )}
        </div>
    );
}
