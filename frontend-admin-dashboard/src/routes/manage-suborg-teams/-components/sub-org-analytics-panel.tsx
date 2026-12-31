import { useQuery } from '@tanstack/react-query';
import {
    CaretDown,
    Copy,
    CopySimple,
    DotsThreeVertical,
    DownloadSimple,
    Eye,
    PencilSimple,
    Plus,
    XCircle,
} from '@phosphor-icons/react';
import {
    getSubOrgFinanceDetail,
    getScopedInvites,
    getInvoicesByUser,
    type SubOrgFinanceDetail,
    type InvoiceSummary,
} from '@/routes/manage-custom-teams/-services/custom-team-services';
import {
    getInvoiceDownloadUrl,
    fetchInvoiceById,
    fetchUserAccountSummary,
    fetchUserAccountLedger,
    rejectInvoice,
    type InvoiceDTO,
    type UserAccountSummaryDTO,
    type UserAccountLedgerEntryDTO,
} from '@/services/invoice-service';
import { downloadInvoicePdf as downloadNamedInvoicePdf } from '@/services/invoice-pdf';
import { InvoicePreviewDialog } from '@/components/common/invoice/invoice-preview-dialog';
import { getPaymentOptions } from '@/services/payment-options';
import type { PaymentOptionApi } from '@/types/payment';
import { getCurrencySymbol } from '@/routes/settings/-components/Payment/utils/utils';
import { formatPlanPrice } from '@/utils/finance-utils';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import {
    ContentTerms,
    OtherTerms,
    SystemTerms,
} from '@/routes/settings/-components/NamingSettings';
import { subOrgPermission } from '@/lib/display-settings/sub-org-module';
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
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuSeparator,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Skeleton } from '@/components/ui/skeleton';
import { TabCount, Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { cn } from '@/lib/utils';
import { isCallerSubOrgAdmin } from '@/lib/auth/facultyAccessUtils';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { StudentSidebarProvider } from '@/routes/manage-students/students-list/-providers/student-sidebar-provider';
import { useStudentSidebar } from '@/routes/manage-students/students-list/-context/selected-student-sidebar-context';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { useEffect, useState } from 'react';
import { MyButton } from '@/components/design-system/button';
import { MemberHistoryDrawer } from '@/routes/manage-custom-teams/sub-orgs/-components/member-history-drawer';
import { RecordSubOrgPaymentDialog } from '@/routes/manage-custom-teams/sub-orgs/-components/record-sub-org-payment-dialog';
import {
    triggerInvoiceReminderForSfp,
    sendInvoiceReminder,
} from '@/routes/manage-custom-teams/-services/custom-team-services';
import { CreateInvoiceDialog } from '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-payment-history/create-invoice-dialog';

// Add-admin-user form (CPO installment editor + discount card). Used to be mounted
// at deep-page level which made it visible on every tab; it now lives inside the
// Admin Payment tab where the admin enrollment context belongs.
import { AddUserToSubOrgSection } from '@/routes/manage-custom-teams/sub-orgs/-components/sub-org-detail-modal';
import { MarkPaidDialog } from '@/routes/manage-custom-teams/sub-orgs/-components/mark-paid-dialog';
import { CustomTeamsList } from '@/routes/manage-custom-teams/-components/custom-teams-list';
import { AddLearnersToSubOrgDialog } from './add-learners-to-sub-org-dialog';
import { SubOrgCourseCards } from './sub-org-course-cards';
import { SubOrgLearnersTable } from './sub-org-learners-table';
import { EmptyState } from '@/components/design-system/empty-state';
import { MyPagination } from '@/components/design-system/pagination';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { codeToWords, formatDate } from '@/lib/formatters';

interface Props {
    subOrgId: string;
    subOrgName?: string;
    /**
     * When true, the panel only renders the **Admin payment** + **Team** tabs
     * (and their corresponding KPI tile). Used by the sub-org-admin route
     * `/manage-suborg-teams` — sub-org admins don't need to browse course/learner/
     * invoice detail; only their own payment status and their team members.
     *
     * Defaults to `false` (full 5-tab + 4-tile view) so the institute-admin deep
     * route `/manage-custom-teams/sub-orgs/$slug` stays unaffected.
     */
    restrictedView?: boolean;
    /**
     * Page chrome. `'panel'` (default) is the compact card the institute-admin deep
     * route embeds. `'page'` matches the Manage <SubOrgs> list: the underlined strip of
     * filled tab pills, and no tile row — on that layout the headline figures live in
     * the page header (`SubOrgStatCards`) instead, so keeping the tiles here would
     * print the same numbers twice.
     */
    variant?: 'panel' | 'page';
}

/**
 * Pick a working URL for an invoice. Direct `pdf_url` first; otherwise the canonical
 * /v1/invoices/{invoiceId}/download endpoint (which regenerates the PDF on the fly).
 * Synthetic SFP rows with no payment yet return null → "No PDF".
 */
function resolveInvoiceUrl(inv: InvoiceSummary): string | null {
    const direct = inv.pdf_url || inv.pdfUrl;
    if (direct) return direct;
    const fileId = inv.pdf_file_id || inv.pdfFileId || inv.file_id || inv.fileId;
    if (fileId) return getInvoiceDownloadUrl(inv.id);
    if (typeof inv.id === 'string' && !inv.id.startsWith('sfp:')) {
        const status = String(inv.status || '').toUpperCase();
        if (status === 'PAID' || status === 'PARTIAL' || status === 'PARTIAL_PAID') {
            return getInvoiceDownloadUrl(inv.id);
        }
    }
    return null;
}

/**
 * Analytics dashboard for /manage-suborg-teams.
 *
 * Aggregates four data sources (all already endpoints we built earlier):
 *  - `getSubOrgFinanceDetail`  → admin payment + learners
 *  - `getScopedInvites`        → which package sessions the sub-org has access to
 *  - `getInvoicesByUser`       → invoices generated for the admin (per-user list)
 *
 * Renders four tiles + a learner roster + an invoice list. Click "View ledger"
 * to expand the admin's CPO installment table.
 */
export function SubOrgAnalyticsPanel(props: Props) {
    // The Learners tab opens the same learner profile the Students list opens, which needs this
    // provider (it also mounts the profile overlay).
    return (
        <StudentSidebarProvider>
            <SubOrgAnalyticsPanelBody {...props} />
        </StudentSidebarProvider>
    );
}

function SubOrgAnalyticsPanelBody({
    subOrgId,
    subOrgName,
    restrictedView = false,
    variant = 'panel',
}: Props) {
    const { t } = useTranslation('manageSuborgTeamsSubOrgAnalyticsPanel');
    const { openOverlay } = useStudentSidebar();
    const pageChrome = variant === 'page';
    // Institutes rename this concept via Settings → Naming (Channel Partner,
    // Branch, Franchise, VLE …); user-facing labels must follow that.
    const subOrgTerm = getTerminology(OtherTerms.SubOrg, SystemTerms.SubOrg);
    const instituteId = getCurrentInstituteId();

    const { data: finance, isLoading: financeLoading } = useQuery<SubOrgFinanceDetail>({
        queryKey: ['sub-org-finance-detail', subOrgId],
        queryFn: () => getSubOrgFinanceDetail(subOrgId, instituteId || undefined),
        enabled: !!subOrgId,
    });

    const { data: scopedInvites = [] } = useQuery<any[]>({
        queryKey: ['sub-org-scoped-invites', subOrgId],
        queryFn: () => getScopedInvites(subOrgId),
        enabled: !!subOrgId,
    });

    // The org-level SUB_ORG invite carries the configured admin payment option —
    // i.e. the plan a *future* admin will pay via, even before anyone redeems the
    // invite. Used to show the configured plan in the Admin payment tile instead of
    // a bare "No plan" when no admin has enrolled yet.
    const orgInvite =
        (scopedInvites as any[]).find((r) => r?.tag === 'SUB_ORG') || (scopedInvites as any[])[0];

    // Institute payment options (same source as the Edit Sub-Org modal) so we can
    // resolve the configured option's name + price. Gated to the institute-admin
    // (full) view — sub-org admins can't read the parent institute's options.
    const { data: institutePaymentOptions = [] } = useQuery<PaymentOptionApi[]>({
        queryKey: ['sub-org-institute-payment-options', instituteId],
        queryFn: () =>
            getPaymentOptions({
                types: ['ONE_TIME', 'SUBSCRIPTION', 'FREE'],
                source: 'INSTITUTE',
                source_id: instituteId || '',
                require_approval: true,
                not_require_approval: true,
            }),
        enabled: !!instituteId && !restrictedView,
        staleTime: 30000,
    });
    const configuredOption = institutePaymentOptions.find(
        (o) => o.id === orgInvite?.payment_option_id
    );
    const configuredPlan = configuredOption?.payment_plans?.[0];
    const configuredPriceLabel =
        configuredOption?.type === 'FREE'
            ? t('tiles.free')
            : configuredPlan
              ? `${getCurrencySymbol(configuredPlan.currency || '')}${formatPlanPrice(
                    configuredPlan.actual_price
                )}`
              : '';

    const adminUserId = finance?.admin_payment?.user_id;
    const { data: invoices = [] } = useQuery<InvoiceSummary[]>({
        queryKey: ['sub-org-admin-invoices', adminUserId],
        queryFn: () => getInvoicesByUser(adminUserId!),
        enabled: !!adminUserId,
    });

    // Ledger summary for the sub-org admin — total accrued / paid / balance / overdue.
    // Only fetched once we know the admin's userId and the parent instituteId.
    const { data: adminAccountSummary } = useQuery<UserAccountSummaryDTO>({
        queryKey: ['sub-org-admin-account-summary', adminUserId, instituteId],
        queryFn: () => fetchUserAccountSummary(adminUserId!, instituteId!),
        enabled: !!adminUserId && !!instituteId,
        staleTime: 60000,
    });

    const admin = finance?.admin_payment;
    const learners = finance?.learners || [];
    const totals = finance?.totals;

    // Distinct package sessions across all scoped invites.
    const psList = collectPackageSessions(scopedInvites);

    // PS-id → "Course · Level · Session" label for the Learners tab. Primary source is the
    // sub-org's scoped invites (already fetched above and enriched with names); falls back
    // to the institute store, then the raw id for the rare PS not in either.
    const { getDetailsFromPackageSessionId } = useInstituteDetailsStore();
    const psLabelById = new Map<string, string>(
        psList.map((ps) => [ps.id, ps.label] as [string, string])
    );
    const courseLabelFor = (psId: string): string => {
        const fromInvites = psLabelById.get(psId);
        if (fromInvites) return fromInvites;
        const d = getDetailsFromPackageSessionId({ packageSessionId: psId });
        if (d) {
            return buildPsLabel(
                d.package_dto?.package_name,
                d.level?.level_name,
                d.session?.session_name,
                psId
            );
        }
        return psId;
    };

    // Learners per course for the Courses tab cards.
    const learnerCountByCourse = new Map<string, number>();
    learners.forEach((l) => {
        const ids = l.package_session_ids?.length
            ? l.package_session_ids
            : l.package_session_id
              ? [l.package_session_id]
              : [];
        ids.forEach((id) => learnerCountByCourse.set(id, (learnerCountByCourse.get(id) ?? 0) + 1));
    });

    // Effective account summary — ledger data when available, client-side fallback otherwise.
    // Computed here (component level) so it's accessible both above the tabs and inside them.
    const effectiveAdminSummary: UserAccountSummaryDTO | null = (() => {
        const hasLedger =
            adminAccountSummary &&
            (adminAccountSummary.total_accrued > 0 || adminAccountSummary.total_paid > 0);
        if (hasLedger) return adminAccountSummary!;
        // Fallback: derive totals from the invoices list (covers old invoices / pre-migration installs)
        if (invoices.length === 0) return null;
        const currency = (invoices[0]?.currency as string | undefined) || 'INR';
        const totalAccrued = invoices
            .filter((inv) => String(inv.status || '').toUpperCase() !== 'REJECTED')
            .reduce((s, inv) => s + ((inv.total_amount ?? inv.totalAmount ?? 0) as number), 0);
        const totalPaid = invoices
            .filter((inv) => String(inv.status || '').toUpperCase() === 'PAID')
            .reduce((s, inv) => s + ((inv.total_amount ?? inv.totalAmount ?? 0) as number), 0);
        const balance = Math.max(0, totalAccrued - totalPaid);
        const now = Date.now();
        const overdue = invoices
            .filter((inv) => {
                const st = String(inv.status || '').toUpperCase();
                const isPending = st === 'PENDING_PAYMENT' || st === 'GENERATED' || st === 'SENT';
                const pastDue = inv.due_date
                    ? new Date(String(inv.due_date)).getTime() < now
                    : false;
                return isPending && pastDue;
            })
            .reduce((s, inv) => s + ((inv.total_amount ?? inv.totalAmount ?? 0) as number), 0);
        return {
            user_id: adminUserId || '',
            institute_id: instituteId || '',
            total_accrued: totalAccrued,
            total_paid: totalPaid,
            balance,
            overdue,
            currency,
        } as UserAccountSummaryDTO;
    })();

    const ledgerMeta = buildLedgerMeta(t);
    const [ledgerPage, setLedgerPage] = useState(0);
    const LEDGER_PAGE_SIZE = 10;
    const { data: ledgerData } = useQuery({
        queryKey: ['sub-org-admin-ledger', adminUserId, instituteId, ledgerPage],
        queryFn: () =>
            fetchUserAccountLedger(adminUserId!, instituteId!, ledgerPage, LEDGER_PAGE_SIZE),
        enabled: !!adminUserId && !!instituteId,
        staleTime: 60000,
    });
    const ledgerEntries: UserAccountLedgerEntryDTO[] = ledgerData?.content ?? [];
    const ledgerTotalPages = ledgerData?.totalPages ?? 1;

    const [showLedger, setShowLedger] = useState(false);
    const [activeTab, setActiveTab] = useState<
        'admin' | 'courses' | 'learners' | 'invoices' | 'team'
    >('admin');
    const [drawer, setDrawer] = useState<{
        userId: string;
        name?: string;
        subtitle?: string;
        courses?: { id: string; label: string }[];
    } | null>(null);
    const [recordPaymentOpen, setRecordPaymentOpen] = useState(false);
    const [addLearnersOpen, setAddLearnersOpen] = useState(false);
    // Create Invoice CTA in the Invoices tab — surfaces the same dialog the drawer
    // uses, but pre-targeted at the sub-org admin user. Without this the only way
    // to raise an admin invoice was to open the per-user drawer first.
    const [createInvoiceOpen, setCreateInvoiceOpen] = useState(false);
    // Per-row PENDING_PAYMENT actions on the Invoices tab.
    //   markPaidTarget — opens MarkPaidDialog scoped to one invoice
    const [markPaidTarget, setMarkPaidTarget] = useState<{ id: string; number?: string } | null>(
        null
    );
    // "Duplicate" — fetches the full invoice (line items aren't on the summary row) and
    // opens the same Create Invoice dialog pre-filled from it.
    const [duplicateSource, setDuplicateSource] = useState<InvoiceDTO | null>(null);
    const [duplicatingId, setDuplicatingId] = useState<string | null>(null);
    // Which row is currently being rejected (per-row disable while the mutation is in flight).
    const [rejectingId, setRejectingId] = useState<string | null>(null);
    // Pending confirm for the destructive Reject action (AlertDialog, not window.confirm).
    const [rejectTarget, setRejectTarget] = useState<{ id: string; number: string } | null>(null);
    // Inline PDF preview (view the invoice without downloading it).
    const [previewTarget, setPreviewTarget] = useState<InvoiceSummary | null>(null);
    // "Edit" — like Duplicate, needs the full invoice (line items) before opening the dialog.
    const [editSource, setEditSource] = useState<InvoiceDTO | null>(null);
    const [editingId, setEditingId] = useState<string | null>(null);

    const handleCopyInvoiceLink = async (link: string) => {
        try {
            await navigator.clipboard.writeText(link);
            toast.success(t('toasts.linkCopied'));
        } catch (_err) {
            toast.error(t('toasts.copyFailed'));
        }
    };

    const queryClient = useQueryClient();
    // Track which row is currently sending a reminder so we can show a per-row spinner
    // instead of disabling every Remind button on the page. One id space serves both
    // the SFP reminder and the admin-invoice reminder — only one row can be in flight
    // at a time per click.
    const [remindingId, setRemindingId] = useState<string | null>(null);
    const remindMutation = useMutation({
        mutationFn: (sfpId: string) => triggerInvoiceReminderForSfp(sfpId),
        onMutate: (sfpId) => setRemindingId(sfpId),
        onSettled: () => setRemindingId(null),
        onSuccess: (data) => {
            toast.success(
                data?.recipient_email
                    ? t('toasts.reminderSentTo', { email: data.recipient_email })
                    : t('toasts.reminderFired')
            );
            if (adminUserId) {
                queryClient.invalidateQueries({
                    queryKey: ['sub-org-admin-invoices', adminUserId],
                });
            }
        },
        onError: (err: any) => {
            toast.error(err?.response?.data?.message || t('toasts.reminderFailed'));
        },
    });

    // Separate mutation for the admin-invoice reminder (POST /v1/invoices/{id}/send-reminder).
    // Different endpoint + payload shape than the SFP reminder, but shares the
    // remindingId state so the UI only spins one row at a time.
    const invoiceReminderMutation = useMutation({
        mutationFn: (invoiceId: string) => sendInvoiceReminder(invoiceId),
        onMutate: (invoiceId) => setRemindingId(invoiceId),
        onSettled: () => setRemindingId(null),
        onSuccess: (data) => {
            // Report channels honestly — email may be off in INVOICE_SETTING, in
            // which case only the in-app alert fired; admin should know that.
            const channels: string[] = [];
            if (data.alert_sent) channels.push(t('toasts.channelInApp'));
            if (data.email_sent) channels.push(t('toasts.channelEmail'));
            const email = data.recipient_email;
            toast.success(
                channels.length > 0
                    ? email
                        ? t('toasts.reminderSentToEmail', { email, channels: channels.join(' + ') })
                        : t('toasts.reminderSentPlain', { channels: channels.join(' + ') })
                    : email
                      ? t('toasts.reminderNoChannelsToEmail', { email })
                      : t('toasts.reminderNoChannelsPlain')
            );
            if (adminUserId) {
                queryClient.invalidateQueries({
                    queryKey: ['sub-org-admin-invoices', adminUserId],
                });
            }
        },
        onError: (err: any) => {
            toast.error(err?.response?.data?.message || t('toasts.invoiceReminderFailed'));
        },
    });

    // "Duplicate" — the row list only carries a summary, so fetch the full invoice
    // (line items + notes) before opening the Create Invoice dialog pre-filled from it.
    const handleDuplicateInvoice = async (invoiceId: string) => {
        setDuplicatingId(invoiceId);
        try {
            const full = await fetchInvoiceById(invoiceId);
            setDuplicateSource(full);
            setCreateInvoiceOpen(true);
        } catch {
            toast.error(t('toasts.duplicateLoadFailed'));
        } finally {
            setDuplicatingId(null);
        }
    };

    // "Edit" — the row is only a summary, so fetch the full invoice (line items + notes)
    // before opening the Create-Invoice dialog in edit mode.
    const handleEditInvoice = async (invoiceId: string) => {
        setEditingId(invoiceId);
        try {
            const full = await fetchInvoiceById(invoiceId);
            setEditSource(full);
            setCreateInvoiceOpen(true);
        } catch {
            toast.error(t('toasts.editLoadFailed'));
        } finally {
            setEditingId(null);
        }
    };

    // Voids a mistaken PENDING_PAYMENT invoice. Terminal — confirm before firing.
    const rejectMutation = useMutation({
        mutationFn: (invoiceId: string) => rejectInvoice(invoiceId, instituteId || '', undefined),
        onMutate: (invoiceId) => setRejectingId(invoiceId),
        onSettled: () => setRejectingId(null),
        onSuccess: () => {
            toast.success(t('toasts.invoiceRejected'));
            if (adminUserId) {
                queryClient.invalidateQueries({
                    queryKey: ['sub-org-admin-invoices', adminUserId],
                });
            }
        },
        onError: (err: any) => {
            toast.error(err?.response?.data?.message || t('toasts.rejectFailed'));
        },
    });

    const handleRejectInvoice = () => {
        if (!rejectTarget) return;
        rejectMutation.mutate(rejectTarget.id);
        setRejectTarget(null);
    };

    // The CTAs only make sense for the parent institute admin — sub-org admins can't
    // edit their own CPO ledger or fire reminders against themselves.
    // Finance capabilities for role-granted users. Admins and sub-org admins are
    // unaffected: subOrgPermission returns true for them, so the existing conditions
    // (restrictedView / isCallerSubOrgAdmin) remain the deciding factors.
    const canViewFinance = subOrgPermission('canViewFinance');
    const canEditLedger =
        !restrictedView && !isCallerSubOrgAdmin() && subOrgPermission('canManageFinance');
    // Parent-institute staff adding learners to this sub-org (sub-org admins add their own
    // from the learner portal). Same capability as adding / removing team members.
    const canAddLearners =
        !restrictedView && !isCallerSubOrgAdmin() && subOrgPermission('canManageTeam');

    // 'admin' is the initial tab, but it is a finance tab. A role without finance
    // access would otherwise land on a tab whose trigger is hidden and see an empty
    // panel, so fall back to the first tab that is actually rendered for them.
    useEffect(() => {
        if (canViewFinance) return;
        if (activeTab === 'admin' || activeTab === 'invoices') {
            setActiveTab(restrictedView ? 'team' : 'courses');
        }
    }, [canViewFinance, activeTab, restrictedView]);
    const adminUserPlanId = admin?.user_plan_id || null;
    const nextDueRemaining = admin?.next_due
        ? (admin.next_due.amount_expected ?? 0) - (admin.next_due.amount_paid ?? 0)
        : 0;
    const suggestedAmount =
        nextDueRemaining > 0 ? nextDueRemaining : admin?.outstanding_amount ?? undefined;

    if (financeLoading) {
        return (
            <div className="flex flex-col gap-5" aria-busy="true">
                <span className="sr-only">
                    {t('loadingAnalytics', { term: subOrgTerm.toLowerCase() })}
                </span>
                {!pageChrome && <StatStripSkeleton count={restrictedView ? 1 : 4} compact />}
                <Skeleton className="h-28 rounded-xl" />
                <Skeleton className="h-64 rounded-xl" />
            </div>
        );
    }

    return (
        <div className="flex flex-col gap-5">
            {/* Tile row — full view shows all 4 tiles, restricted view (sub-org admin)
                shows only the Admin payment tile since the other tabs are hidden. Page
                chrome drops the row entirely: SubOrgStatCards already prints plan,
                status, learners, seats and outstanding beside the page title. */}
            {!pageChrome && (
                <StatStrip columns={restrictedView ? 1 : 4} compact>
                    <Stat
                        label={t('tiles.adminPayment')}
                        value={
                            admin?.payment_type ||
                            configuredOption?.name ||
                            orgInvite?.payment_type ||
                            t('tiles.noPlan')
                        }
                        hint={
                            admin?.payment_type
                                ? admin.payment_type === 'CPO'
                                    ? t('tiles.outstanding', {
                                          amount: fmtMoney(admin?.outstanding_amount),
                                      })
                                    : admin?.user_plan_status || '—'
                                : configuredOption || orgInvite?.payment_type
                                  ? configuredPriceLabel
                                      ? t('tiles.priceAwaitingAdmin', {
                                            price: configuredPriceLabel,
                                        })
                                      : t('tiles.awaitingAdmin')
                                  : '—'
                        }
                    />
                    {!restrictedView && (
                        <>
                            <Stat
                                label={(() => {
                                    const seat = finance?.seat_usage;
                                    if (!seat || seat.total == null) return t('tiles.learners');
                                    return t('tiles.learnersWithSeats', {
                                        used: seat.used ?? 0,
                                        total: seat.total,
                                    });
                                })()}
                                value={String(totals?.learner_count ?? 0)}
                                hint={(() => {
                                    const seat = finance?.seat_usage;
                                    const outstanding = t('tiles.totalOutstanding', {
                                        amount: fmtMoney(totals?.total_outstanding),
                                    });
                                    if (seat && seat.remaining != null) {
                                        return `${outstanding} · ${t('tiles.seatsLeft', {
                                            count: seat.remaining,
                                        })}`;
                                    }
                                    return outstanding;
                                })()}
                            />
                            <Stat
                                label={t('tiles.invoices')}
                                value={String(invoices.length)}
                                hint={
                                    adminUserId
                                        ? t('tiles.generatedForAdmin')
                                        : t('tiles.noAdminLinked')
                                }
                            />
                            <Stat
                                label={getTerminologyPlural(
                                    ContentTerms.Course,
                                    SystemTerms.Course
                                )}
                                value={String(psList.length)}
                                hint={t('tiles.scopedInvite', { count: scopedInvites.length })}
                            />
                        </>
                    )}
                </StatStrip>
            )}

            {/* Account Summary — always visible above tabs so it's reachable from any tab.
                Ledger data is authoritative; falls back to client-side totals from invoices. */}
            {effectiveAdminSummary && (
                <SectionCard title={t('accountSummary')} flush>
                    <AccountSummaryGrid summary={effectiveAdminSummary} />
                </SectionCard>
            )}

            {/* Transaction History — append-only ledger entries, always visible below summary. */}
            {adminUserId && instituteId && (
                <SectionCard title={t('transactionHistory')} flush>
                    {ledgerEntries.length === 0 ? (
                        <EmptyState compact title={t('noTransactions')} />
                    ) : (
                        <>
                            <ul className="divide-y divide-neutral-100">
                                {ledgerEntries.map((entry) => {
                                    const meta = ledgerMeta[entry.event_type] ?? {
                                        label: codeToWords(entry.event_type),
                                        isCredit: false,
                                    };
                                    const sym =
                                        entry.currency === 'USD'
                                            ? '$'
                                            : entry.currency === 'EUR'
                                              ? '€'
                                              : '₹';
                                    const amtStr = `${sym}${Number(entry.amount || 0).toLocaleString('en-IN', { minimumFractionDigits: 2 })}`;
                                    return (
                                        <li
                                            key={entry.id}
                                            className="flex items-start justify-between gap-4 px-4 py-2.5 md:px-5"
                                        >
                                            <div className="min-w-0">
                                                <p className="text-pretty text-body text-neutral-900">
                                                    <span className="font-medium">
                                                        {meta.label}
                                                    </span>
                                                    {entry.remarks && (
                                                        <span className="text-neutral-600">
                                                            {' · '}
                                                            {entry.remarks}
                                                        </span>
                                                    )}
                                                </p>
                                                <p className="text-caption text-neutral-600">
                                                    {[
                                                        fmtDate(entry.created_at),
                                                        entry.source_type &&
                                                            codeToWords(entry.source_type),
                                                    ]
                                                        .filter(Boolean)
                                                        .join(' · ')}
                                                </p>
                                            </div>
                                            <span
                                                className={cn(
                                                    'shrink-0 text-body font-medium tabular-nums',
                                                    meta.isCredit
                                                        ? 'text-success-700'
                                                        : 'text-neutral-900'
                                                )}
                                            >
                                                {meta.isCredit ? '+' : '−'}
                                                {amtStr}
                                            </span>
                                        </li>
                                    );
                                })}
                            </ul>
                            {ledgerTotalPages > 1 && (
                                <div className="border-t border-neutral-100 px-4 py-2.5 md:px-5">
                                    <MyPagination
                                        currentPage={ledgerPage}
                                        totalPages={ledgerTotalPages}
                                        onPageChange={setLedgerPage}
                                    />
                                </div>
                            )}
                        </>
                    )}
                </SectionCard>
            )}

            {/* Horizontal tabs — each tab renders its own dataset lazily on click. */}
            <Tabs
                value={activeTab}
                onValueChange={(v) => setActiveTab(v as typeof activeTab)}
                className="w-full"
            >
                <TabsList variant="line">
                    {canViewFinance && (
                        <TabsTrigger value="admin">{t('tabs.adminPayment')}</TabsTrigger>
                    )}
                    {!restrictedView && (
                        <>
                            <TabsTrigger value="courses">
                                {t('tabs.courses')}
                                <TabCount>{psList.length}</TabCount>
                            </TabsTrigger>
                            <TabsTrigger value="learners">
                                {t('tabs.learners')}
                                <TabCount>{learners.length}</TabCount>
                            </TabsTrigger>
                            {canViewFinance && (
                                <TabsTrigger value="invoices">
                                    {t('tabs.invoices')}
                                    <TabCount>{invoices.length}</TabCount>
                                </TabsTrigger>
                            )}
                        </>
                    )}
                    <TabsTrigger value="team">{t('tabs.team')}</TabsTrigger>
                </TabsList>

                {/* Admin payment */}
                <TabsContent value="admin" className="mt-4">
                    <SectionCard
                        title={
                            subOrgName
                                ? t('adminPaymentSection.headingWithName', { name: subOrgName })
                                : t('adminPaymentSection.heading')
                        }
                        description={
                            admin?.payment_type === 'CPO'
                                ? t('adminPaymentSection.pending', {
                                      count: admin.pending_installments_count ?? 0,
                                  })
                                : undefined
                        }
                        actions={
                            <>
                                {admin?.user_id && (
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        onClick={() =>
                                            setDrawer({
                                                userId: admin.user_id!,
                                                name: admin.full_name || admin.user_id,
                                                subtitle: t('adminPaymentSection.termAdmin', {
                                                    term: getTerminology(
                                                        OtherTerms.SubOrg,
                                                        SystemTerms.SubOrg
                                                    ),
                                                }),
                                            })
                                        }
                                    >
                                        {t('adminPaymentSection.openHistory')}
                                    </MyButton>
                                )}
                                {/* Takes any amount and fills the admin's pending instalments, oldest
                                    first. The same dialog as on the Invoices tab. */}
                                {canEditLedger && adminUserPlanId && (
                                    <MyButton
                                        type="button"
                                        buttonType="primary"
                                        scale="small"
                                        onClick={() => setRecordPaymentOpen(true)}
                                    >
                                        <Plus className="size-4" />
                                        {t('adminPaymentSection.recordOfflinePayment')}
                                    </MyButton>
                                )}
                            </>
                        }
                        flush
                    >
                        {admin?.user_id ? (
                            <>
                                <div className="px-4 py-3 md:px-5">
                                    <p className="text-body font-medium text-neutral-900">
                                        {admin.full_name || admin.user_id}
                                    </p>
                                    <p className="text-caption text-neutral-600">
                                        {[
                                            admin.payment_type ||
                                                t('adminPaymentSection.unknownPlan'),
                                            admin.user_plan_status &&
                                                codeToWords(admin.user_plan_status),
                                        ]
                                            .filter(Boolean)
                                            .join(' · ')}
                                    </p>
                                    {admin.next_due && (
                                        <p className="mt-2 text-body text-neutral-700">
                                            {t('adminPaymentSection.nextDue')}{' '}
                                            <span className="font-medium text-neutral-900">
                                                {fmtMoney(admin.next_due.amount_expected)}
                                            </span>
                                            {admin.next_due.due_date && (
                                                <>
                                                    {' '}
                                                    {t('adminPaymentSection.onDate', {
                                                        date: fmtDate(admin.next_due.due_date),
                                                    })}
                                                </>
                                            )}{' '}
                                            ({codeToWords(admin.next_due.status)})
                                        </p>
                                    )}
                                </div>
                                {admin.payment_type === 'CPO' && (
                                    <StatStrip
                                        columns={3}
                                        compact
                                        className="border-t border-neutral-100"
                                    >
                                        <Stat
                                            label={t('adminPaymentSection.metricTotal')}
                                            value={fmtMoney(admin.total_amount)}
                                        />
                                        <Stat
                                            label={t('adminPaymentSection.metricPaid')}
                                            value={fmtMoney(admin.paid_amount)}
                                        />
                                        <Stat
                                            label={t('adminPaymentSection.metricOutstanding')}
                                            value={fmtMoney(admin.outstanding_amount)}
                                        />
                                    </StatStrip>
                                )}
                                {admin.installments && admin.installments.length > 0 && (
                                    <div className="border-t border-neutral-100 px-4 py-2 md:px-5">
                                        <MyButton
                                            type="button"
                                            buttonType="text"
                                            scale="small"
                                            className="-ms-2.5"
                                            aria-expanded={showLedger}
                                            onClick={() => setShowLedger((v) => !v)}
                                        >
                                            <CaretDown
                                                className={cn(
                                                    'size-3.5 transition-transform',
                                                    showLedger && 'rotate-180'
                                                )}
                                            />
                                            {showLedger
                                                ? t('adminPaymentSection.hideLedger', {
                                                      count: admin.installments.length,
                                                  })
                                                : t('adminPaymentSection.viewLedger', {
                                                      count: admin.installments.length,
                                                  })}
                                        </MyButton>
                                        {showLedger && (
                                            <ol className="max-h-72 divide-y divide-neutral-100 overflow-y-auto">
                                                {admin.installments.map((inst, idx) => (
                                                    <li
                                                        key={inst.student_fee_payment_id}
                                                        className="flex items-center justify-between gap-4 py-2 text-body"
                                                    >
                                                        <span className="text-neutral-600">
                                                            {[
                                                                `#${idx + 1}`,
                                                                inst.due_date &&
                                                                    fmtDate(inst.due_date),
                                                            ]
                                                                .filter(Boolean)
                                                                .join(' · ')}
                                                        </span>
                                                        <span className="flex items-center gap-3">
                                                            <span className="tabular-nums text-neutral-900">
                                                                {fmtMoney(inst.amount_expected)}
                                                            </span>
                                                            <StatusPill
                                                                tone={paymentTone(inst.status)}
                                                            >
                                                                {codeToWords(inst.status)}
                                                            </StatusPill>
                                                        </span>
                                                    </li>
                                                ))}
                                            </ol>
                                        )}
                                    </div>
                                )}
                            </>
                        ) : (
                            <EmptyState compact title={t('adminPaymentSection.noAdminRedeemed')} />
                        )}
                    </SectionCard>

                    {/* Direct "Add admin user" form — CPO installment editor + discount
                        card live in this section. Lets the institute admin enroll the
                        sub-org admin directly (with installment overrides) instead of
                        waiting for them to accept the invite link. Hidden from sub-org
                        admins via the restrictedView gate so they don't see an admin-
                        management form on their own /manage-suborg-teams page. */}
                    {!restrictedView && instituteId && (
                        <div className="mt-5 rounded-xl border border-neutral-200 bg-card p-4 md:px-5">
                            <AddUserToSubOrgSection
                                subOrgId={subOrgId}
                                instituteId={instituteId}
                                scopedInvites={scopedInvites}
                            />
                        </div>
                    )}
                </TabsContent>

                {/* Courses / Learners / Invoices — hidden in restricted (sub-org-admin) view. */}
                {!restrictedView && (
                    <>
                        <TabsContent value="courses" className="mt-4">
                            {psList.length === 0 ? (
                                <EmptyState compact title={t('coursesTab.noScopedInvites')} />
                            ) : (
                                <SubOrgCourseCards
                                    courses={psList}
                                    learnerCountByCourse={learnerCountByCourse}
                                />
                            )}
                        </TabsContent>

                        {/* Learners */}
                        <TabsContent value="learners" className="mt-4">
                            {instituteId && (
                                <SubOrgLearnersTable
                                    subOrgId={subOrgId}
                                    instituteId={instituteId}
                                    financeLearners={learners}
                                    courseLabelFor={courseLabelFor}
                                    formatMoney={fmtMoney}
                                    formatDate={fmtDate}
                                    onOpenLearner={(row) =>
                                        openOverlay({ ...row, sub_org_id: subOrgId })
                                    }
                                    canAddLearners={canAddLearners}
                                    onAddLearners={() => setAddLearnersOpen(true)}
                                />
                            )}
                        </TabsContent>

                        {/* Invoices */}
                        <TabsContent value="invoices" className="mt-4">
                            <div className="flex flex-col gap-4">
                                {(adminUserId || (canEditLedger && adminUserPlanId)) && (
                                    <div className="flex flex-wrap items-center justify-end gap-2">
                                        {adminUserId && (
                                            <MyButton
                                                type="button"
                                                buttonType="secondary"
                                                scale="medium"
                                                onClick={() => setCreateInvoiceOpen(true)}
                                            >
                                                <Plus className="size-4" />
                                                {t('invoicesTab.createInvoice')}
                                            </MyButton>
                                        )}
                                        {canEditLedger && adminUserPlanId && (
                                            <MyButton
                                                type="button"
                                                buttonType="primary"
                                                scale="medium"
                                                onClick={() => setRecordPaymentOpen(true)}
                                            >
                                                <Plus className="size-4" />
                                                {t('adminPaymentSection.recordOfflinePayment')}
                                            </MyButton>
                                        )}
                                    </div>
                                )}
                                {invoices.length === 0 ? (
                                    <EmptyState compact title={t('invoicesTab.noInvoices')} />
                                ) : (
                                    <ul className="divide-y divide-neutral-100 rounded-xl border border-neutral-200 bg-card">
                                        {invoices.map((inv) => {
                                            const number =
                                                inv.invoice_number || inv.invoiceNumber || inv.id;
                                            const date = inv.invoice_date || inv.invoiceDate;
                                            const amount = inv.total_amount ?? inv.totalAmount;
                                            const url = resolveInvoiceUrl(inv);
                                            const status = String(inv.status || '').toUpperCase();
                                            const source =
                                                (inv.source as string | null | undefined) || null;

                                            // ── Row classification ────────────────────────────────────
                                            // 1. SFP rows (sfp: prefix) = CPO installments from the
                                            //    user_plan installment schedule. Actions: Remind only.
                                            // 2. ADMIN_MANUAL = institute admin created via Create Invoice.
                                            //    Actions: Copy Link · Mark Paid · Remind · Reject · Duplicate.
                                            // 3. USER_PLAN = auto-generated on plan subscription/renewal.
                                            //    Actions: Copy Link only (gateway owns the payment flow;
                                            //    mark-paid would leave the subscription state out of sync).
                                            // 4. Other real rows (legacy / unknown source) = Copy Link + PDF only.
                                            const isSfpRow =
                                                typeof inv.id === 'string' &&
                                                inv.id.startsWith('sfp:');
                                            const sfpId = isSfpRow
                                                ? inv.id.slice('sfp:'.length)
                                                : null;
                                            const isAdminManual =
                                                !isSfpRow &&
                                                (source === 'ADMIN_MANUAL' || source === null);
                                            const isUserPlan = !isSfpRow && source === 'USER_PLAN';
                                            const isPending =
                                                status === 'PENDING_PAYMENT' ||
                                                status === 'GENERATED' ||
                                                status === 'SENT';

                                            const isSfpRemindable =
                                                canEditLedger &&
                                                !!sfpId &&
                                                (status === 'PENDING' ||
                                                    status === 'UNPAID' ||
                                                    status === 'OVERDUE' ||
                                                    status === 'PARTIAL' ||
                                                    status === 'PARTIAL_PAID');
                                            const isAdminInvoicePending =
                                                isAdminManual &&
                                                isPending &&
                                                typeof inv.id === 'string';
                                            const isUserPlanPending =
                                                isUserPlan &&
                                                isPending &&
                                                typeof inv.id === 'string';
                                            const paymentLink = inv.payment_link || inv.paymentLink;

                                            const sourceLabel = isSfpRow
                                                ? t('invoicesTab.sourceCpoInstallment')
                                                : source === 'ADMIN_MANUAL'
                                                  ? t('invoicesTab.sourceAdminInvoice')
                                                  : source === 'USER_PLAN'
                                                    ? t('invoicesTab.sourceSubscription')
                                                    : source === 'STUDENT_FEE_PAYMENT'
                                                      ? t('invoicesTab.sourceFeePayment')
                                                      : null;
                                            const linkToCopy =
                                                isSfpRow ||
                                                isAdminInvoicePending ||
                                                isUserPlanPending
                                                    ? paymentLink
                                                    : null;
                                            const canDuplicate =
                                                isAdminManual && typeof inv.id === 'string';
                                            const hasMenu =
                                                !!linkToCopy ||
                                                isAdminInvoicePending ||
                                                canDuplicate ||
                                                !!url;

                                            return (
                                                <li
                                                    key={inv.id}
                                                    className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3"
                                                >
                                                    <div className="min-w-0 flex-1 basis-48">
                                                        <p className="truncate text-body font-medium text-neutral-900">
                                                            {number}
                                                        </p>
                                                        <p className="text-caption text-neutral-600">
                                                            {[
                                                                date ? fmtDate(date) : null,
                                                                sourceLabel,
                                                                url ? null : t('invoicesTab.noPdf'),
                                                            ]
                                                                .filter(Boolean)
                                                                .join(' · ')}
                                                        </p>
                                                    </div>
                                                    {status && (
                                                        <StatusPill tone={paymentTone(status)}>
                                                            {codeToWords(status)}
                                                        </StatusPill>
                                                    )}
                                                    <span className="min-w-24 text-end text-body font-semibold tabular-nums text-neutral-900">
                                                        {fmtMoney(amount)}
                                                    </span>
                                                    <div className="flex items-center gap-1">
                                                        {isSfpRemindable && sfpId && (
                                                            <MyButton
                                                                type="button"
                                                                buttonType="secondary"
                                                                scale="small"
                                                                disable={remindingId === sfpId}
                                                                title={t(
                                                                    'invoicesTab.remindTitleSfp'
                                                                )}
                                                                onClick={() =>
                                                                    remindMutation.mutate(sfpId)
                                                                }
                                                            >
                                                                {remindingId === sfpId
                                                                    ? t('invoicesTab.remindSending')
                                                                    : t('invoicesTab.remind')}
                                                            </MyButton>
                                                        )}
                                                        {isAdminInvoicePending && (
                                                            <>
                                                                <MyButton
                                                                    type="button"
                                                                    buttonType="text"
                                                                    scale="small"
                                                                    disable={remindingId === inv.id}
                                                                    title={t(
                                                                        'invoicesTab.remindTitleAdmin'
                                                                    )}
                                                                    onClick={() =>
                                                                        invoiceReminderMutation.mutate(
                                                                            inv.id
                                                                        )
                                                                    }
                                                                >
                                                                    {remindingId === inv.id
                                                                        ? t(
                                                                              'invoicesTab.remindSending'
                                                                          )
                                                                        : t('invoicesTab.remind')}
                                                                </MyButton>
                                                                <MyButton
                                                                    type="button"
                                                                    buttonType="secondary"
                                                                    scale="small"
                                                                    title={t(
                                                                        'invoicesTab.markPaidTitle'
                                                                    )}
                                                                    onClick={() =>
                                                                        setMarkPaidTarget({
                                                                            id: inv.id,
                                                                            number,
                                                                        })
                                                                    }
                                                                >
                                                                    {t('invoicesTab.markPaid')}
                                                                </MyButton>
                                                            </>
                                                        )}
                                                        {url && !isAdminInvoicePending && (
                                                            <MyButton
                                                                type="button"
                                                                buttonType="secondary"
                                                                scale="small"
                                                                title={t(
                                                                    'invoicesTab.previewTitle'
                                                                )}
                                                                onClick={() =>
                                                                    setPreviewTarget(inv)
                                                                }
                                                            >
                                                                {t('invoicesTab.preview')}
                                                            </MyButton>
                                                        )}
                                                        {hasMenu && (
                                                            <DropdownMenu>
                                                                <DropdownMenuTrigger asChild>
                                                                    <MyButton
                                                                        type="button"
                                                                        buttonType="text"
                                                                        scale="small"
                                                                        layoutVariant="icon"
                                                                        aria-label={t(
                                                                            'invoicesTab.moreAria',
                                                                            { number }
                                                                        )}
                                                                    >
                                                                        <DotsThreeVertical
                                                                            size={18}
                                                                        />
                                                                    </MyButton>
                                                                </DropdownMenuTrigger>
                                                                <DropdownMenuContent
                                                                    align="end"
                                                                    className="w-52"
                                                                >
                                                                    {linkToCopy && (
                                                                        <DropdownMenuItem
                                                                            title={t(
                                                                                isUserPlanPending
                                                                                    ? 'invoicesTab.copySubscriptionLinkTitle'
                                                                                    : 'invoicesTab.copyLinkTitle'
                                                                            )}
                                                                            onSelect={() =>
                                                                                void handleCopyInvoiceLink(
                                                                                    linkToCopy
                                                                                )
                                                                            }
                                                                        >
                                                                            <Copy />
                                                                            {t(
                                                                                'invoicesTab.copyLink'
                                                                            )}
                                                                        </DropdownMenuItem>
                                                                    )}
                                                                    {url &&
                                                                        isAdminInvoicePending && (
                                                                            <DropdownMenuItem
                                                                                title={t(
                                                                                    'invoicesTab.previewTitle'
                                                                                )}
                                                                                onSelect={() =>
                                                                                    setPreviewTarget(
                                                                                        inv
                                                                                    )
                                                                                }
                                                                            >
                                                                                <Eye />
                                                                                {t(
                                                                                    'invoicesTab.preview'
                                                                                )}
                                                                            </DropdownMenuItem>
                                                                        )}
                                                                    {url && (
                                                                        <DropdownMenuItem
                                                                            onSelect={() =>
                                                                                void downloadNamedInvoicePdf(
                                                                                    inv
                                                                                )
                                                                            }
                                                                        >
                                                                            <DownloadSimple />
                                                                            {t(
                                                                                'invoicesTab.downloadTitle'
                                                                            )}
                                                                        </DropdownMenuItem>
                                                                    )}
                                                                    {isAdminInvoicePending && (
                                                                        <DropdownMenuItem
                                                                            disabled={
                                                                                editingId === inv.id
                                                                            }
                                                                            title={t(
                                                                                'invoicesTab.editTitle'
                                                                            )}
                                                                            onSelect={() =>
                                                                                void handleEditInvoice(
                                                                                    inv.id
                                                                                )
                                                                            }
                                                                        >
                                                                            <PencilSimple />
                                                                            {t('invoicesTab.edit')}
                                                                        </DropdownMenuItem>
                                                                    )}
                                                                    {canDuplicate && (
                                                                        <DropdownMenuItem
                                                                            disabled={
                                                                                duplicatingId ===
                                                                                inv.id
                                                                            }
                                                                            title={t(
                                                                                'invoicesTab.duplicateTitle'
                                                                            )}
                                                                            onSelect={() =>
                                                                                void handleDuplicateInvoice(
                                                                                    inv.id
                                                                                )
                                                                            }
                                                                        >
                                                                            <CopySimple />
                                                                            {t(
                                                                                'invoicesTab.duplicate'
                                                                            )}
                                                                        </DropdownMenuItem>
                                                                    )}
                                                                    {isAdminInvoicePending && (
                                                                        <>
                                                                            <DropdownMenuSeparator />
                                                                            <DropdownMenuItem
                                                                                disabled={
                                                                                    rejectingId ===
                                                                                    inv.id
                                                                                }
                                                                                title={t(
                                                                                    'invoicesTab.rejectTitle'
                                                                                )}
                                                                                className="text-danger-600 focus:text-danger-700"
                                                                                onSelect={() =>
                                                                                    setRejectTarget(
                                                                                        {
                                                                                            id: inv.id,
                                                                                            number,
                                                                                        }
                                                                                    )
                                                                                }
                                                                            >
                                                                                <XCircle />
                                                                                {t(
                                                                                    'invoicesTab.reject'
                                                                                )}
                                                                            </DropdownMenuItem>
                                                                        </>
                                                                    )}
                                                                </DropdownMenuContent>
                                                            </DropdownMenu>
                                                        )}
                                                    </div>
                                                </li>
                                            );
                                        })}
                                    </ul>
                                )}
                            </div>
                        </TabsContent>
                    </>
                )}

                {/* Team members — the existing list with role + status + remove */}
                <TabsContent value="team" className="mt-4">
                    <CustomTeamsList mode="subOrg" subOrgId={subOrgId} />
                </TabsContent>
            </Tabs>

            <MemberHistoryDrawer
                open={!!drawer}
                onOpenChange={(o) => !o && setDrawer(null)}
                userId={drawer?.userId || null}
                userName={drawer?.name}
                subtitle={drawer?.subtitle}
                courses={drawer?.courses}
                readOnly={isCallerSubOrgAdmin()}
            />

            {canAddLearners && instituteId && (
                <AddLearnersToSubOrgDialog
                    open={addLearnersOpen}
                    onOpenChange={setAddLearnersOpen}
                    subOrgId={subOrgId}
                    subOrgName={subOrgName}
                    instituteId={instituteId}
                    batches={psList}
                />
            )}

            {canEditLedger && adminUserPlanId && (
                <RecordSubOrgPaymentDialog
                    open={recordPaymentOpen}
                    onOpenChange={setRecordPaymentOpen}
                    userPlanId={adminUserPlanId}
                    adminUserId={adminUserId || undefined}
                    contextLabel={
                        subOrgName
                            ? t('adminCpoContextWithName', { name: subOrgName })
                            : t('adminCpoContextTerm', { term: subOrgTerm })
                    }
                    suggestedAmount={suggestedAmount}
                />
            )}

            {/* Create Invoice from the Invoices tab — pre-targeted at the sub-org admin
                user so an institute admin can raise an ad-hoc invoice without first
                opening the per-user drawer. Invalidates the same query the tab reads
                from so the new row appears immediately. */}
            {adminUserId && instituteId && (
                <CreateInvoiceDialog
                    userId={adminUserId}
                    userName={
                        admin?.full_name ||
                        subOrgName ||
                        t('adminPaymentSection.termAdmin', { term: subOrgTerm })
                    }
                    instituteId={instituteId}
                    open={createInvoiceOpen}
                    onOpenChange={(o) => {
                        setCreateInvoiceOpen(o);
                        if (!o) {
                            setDuplicateSource(null);
                            setEditSource(null);
                        }
                    }}
                    duplicateFrom={duplicateSource}
                    editInvoice={editSource}
                    onSuccess={() => {
                        queryClient.invalidateQueries({
                            queryKey: ['sub-org-admin-invoices', adminUserId],
                        });
                    }}
                />
            )}

            {/* Mark Paid on any PENDING_PAYMENT row in the Invoices tab. markPaidTarget
                carries the invoice id (for the API call) and the human invoice number
                (for the dialog title + success toast). Refresh the same query the tab
                reads from so the row flips to PAID in place. */}
            <MarkPaidDialog
                open={!!markPaidTarget}
                onOpenChange={(o) => !o && setMarkPaidTarget(null)}
                invoiceId={markPaidTarget?.id || ''}
                invoiceNumber={markPaidTarget?.number}
                onSuccess={() => {
                    if (adminUserId) {
                        queryClient.invalidateQueries({
                            queryKey: ['sub-org-admin-invoices', adminUserId],
                        });
                        queryClient.invalidateQueries({
                            queryKey: ['sub-org-admin-account-summary', adminUserId, instituteId],
                        });
                    }
                }}
            />

            {/* Inline PDF preview — view the invoice without downloading it. */}
            <InvoicePreviewDialog invoice={previewTarget} onClose={() => setPreviewTarget(null)} />

            {/* Reject confirm — a terminal, money-voiding action, so it's gated behind an
                explicit AlertDialog rather than a native window.confirm. */}
            <AlertDialog open={!!rejectTarget} onOpenChange={(o) => !o && setRejectTarget(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>
                            {t('rejectDialog.title', { number: rejectTarget?.number })}
                        </AlertDialogTitle>
                        <AlertDialogDescription>
                            {t('rejectDialog.description')}
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                        <AlertDialogCancel>{t('rejectDialog.cancel')}</AlertDialogCancel>
                        <AlertDialogAction
                            onClick={handleRejectInvoice}
                            className="bg-danger-600 text-white hover:bg-danger-700"
                        >
                            {t('rejectDialog.confirm')}
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
}

/** Green for paid, red for late; everything still open or closed is grey. */
function paymentTone(status: string | null | undefined): StatusTone {
    const code = (status ?? '').toUpperCase();
    if (code === 'PAID') return 'success';
    if (code === 'OVERDUE') return 'danger';
    return 'neutral';
}

/**
 * Builds a human label for a package session, dropping the implicit "DEFAULT"
 * placeholder level/session that carry no meaning for the admin — so a course
 * reads as "Functional Literacy" instead of "Functional Literacy · default · DEFAULT".
 * Falls back to the raw id when nothing meaningful remains.
 */
function buildPsLabel(
    packageName?: string | null,
    levelName?: string | null,
    sessionName?: string | null,
    fallback?: string
): string {
    const parts = [packageName, levelName, sessionName]
        .filter(Boolean)
        .filter((s) => String(s).trim().toLowerCase() !== 'default');
    return parts.join(' · ') || fallback || '';
}

/** What each kind of movement is called, and whether it brings the balance down. */
function buildLedgerMeta(t: TFunction): Record<string, { label: string; isCredit: boolean }> {
    return {
        DEBIT_ACCRUAL: { label: t('ledger.invoiceRaised'), isCredit: false },
        CREDIT_PAYMENT: { label: t('ledger.paymentReceived'), isCredit: true },
        CREDIT_WAIVER: { label: t('ledger.waiver'), isCredit: true },
        CREDIT_ADJUSTMENT: { label: t('ledger.adjustment'), isCredit: true },
        DEBIT_PENALTY: { label: t('ledger.penalty'), isCredit: false },
    };
}

function collectPackageSessions(invites: any[]): { id: string; label: string }[] {
    const seen = new Set<string>();
    const out: { id: string; label: string }[] = [];
    for (const inv of invites || []) {
        // Primary shape (current `/scoped-invites` response): each invite carries a
        // `package_sessions: [{ id, package_name, level_name, session_name }]` array
        // — that's the enriched payload the FE Courses card already uses.
        const enriched = (inv?.package_sessions || []) as any[];
        for (const ps of enriched) {
            if (!ps?.id || seen.has(ps.id)) continue;
            seen.add(ps.id);
            const label = buildPsLabel(ps.package_name, ps.level_name, ps.session_name, ps.id);
            out.push({ id: ps.id, label });
        }

        // Legacy shape (kept as a fallback in case any caller still returns the old
        // PSLIPO-mappings array). Skipped when the enriched array is populated.
        if (enriched.length > 0) continue;
        const legacyLinks =
            inv?.package_session_to_payment_options || inv?.packageSessionToPaymentOptions || [];
        for (const link of legacyLinks) {
            const psId = link?.package_session_id || link?.packageSessionId;
            if (!psId || seen.has(psId)) continue;
            seen.add(psId);
            const label = link?.package_session?.name || inv?.name || inv?.invite_name || psId;
            out.push({ id: psId, label });
        }
    }
    return out;
}

/** Total accrued, paid, balance and overdue from the ledger. */
function AccountSummaryGrid({ summary }: { summary: UserAccountSummaryDTO }) {
    // Same namespace as the parent panel — this is a small sub-component of it, not
    // an independently-routed piece of UI, so it doesn't need its own catalog.
    const { t } = useTranslation('manageSuborgTeamsSubOrgAnalyticsPanel');
    const sym = summary.currency === 'USD' ? '$' : summary.currency === 'EUR' ? '€' : '₹';
    const fmt = (v: number) =>
        `${sym}${Number(v || 0).toLocaleString('en-IN', { minimumFractionDigits: 0, maximumFractionDigits: 2 })}`;
    return (
        <StatStrip compact>
            <Stat label={t('accountSummaryGrid.totalAccrued')} value={fmt(summary.total_accrued)} />
            <Stat label={t('accountSummaryGrid.totalPaid')} value={fmt(summary.total_paid)} />
            <Stat label={t('accountSummaryGrid.due')} value={fmt(summary.balance)} />
            <Stat
                label={t('accountSummaryGrid.pastDue')}
                value={fmt(summary.overdue)}
                tone={summary.overdue > 0 ? 'danger' : 'neutral'}
            />
        </StatStrip>
    );
}

/** Shared with the header stat cards so both render an amount the same way. */
export function fmtMoney(v: number | null | undefined): string {
    if (v == null) return '—';
    return `₹${Number(v).toLocaleString('en-IN', { maximumFractionDigits: 2 })}`;
}

function fmtDate(d: string | null | undefined): string {
    if (!d) return '—';
    return formatDate(d) || d;
}
