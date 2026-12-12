import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import type { ColumnDef } from '@tanstack/react-table';
import { DotsThreeVertical, Phone, WhatsappLogo } from '@phosphor-icons/react';
import { MyTable } from '@/components/design-system/table';
import { MyPagination } from '@/components/design-system/pagination';
import { MyButton } from '@/components/design-system/button';
import { StatusChip } from '@/components/design-system/status-chips';
import { Progress } from '@/components/ui/progress';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import type { FeeLearner, FeeLearnersPage } from '../-services/student-fees';
import {
    formatDay,
    money,
    paidPercent,
    reminderText,
    STATUS_CHIP,
    whatsAppNumber,
} from '../-utils/fees';

/** WhatsApp with the reminder already typed, or a call. Nothing is sent until the admin sends it. */
function ContactMenu({
    learner,
    institute,
    currency,
}: {
    learner: FeeLearner;
    institute: string;
    currency: string;
}) {
    const { t } = useTranslation('studentFees');
    const numbers = [
        { key: 'student', value: learner.mobile_number },
        { key: 'parent', value: learner.parent_mobile_number },
    ].filter((n): n is { key: string; value: string } => !!n.value?.trim());
    if (numbers.length === 0) return <span className="text-neutral-400">—</span>;
    const text = encodeURIComponent(reminderText(t, learner, institute, currency));
    return (
        <DropdownMenu>
            <DropdownMenuTrigger asChild>
                <MyButton
                    buttonType="secondary"
                    layoutVariant="icon"
                    scale="small"
                    aria-label={t('contact.open', { name: learner.full_name ?? '' })}
                >
                    <DotsThreeVertical weight="bold" />
                </MyButton>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end">
                {numbers.map((n) => (
                    <DropdownMenuItem key={`wa-${n.key}`} asChild>
                        <a
                            href={`https://wa.me/${whatsAppNumber(n.value, learner.currency || currency)}?text=${text}`}
                            target="_blank"
                            rel="noopener noreferrer"
                        >
                            <WhatsappLogo size={16} />
                            {t(`contact.whatsapp.${n.key}`)}
                        </a>
                    </DropdownMenuItem>
                ))}
                {numbers.map((n) => (
                    <DropdownMenuItem key={`tel-${n.key}`} asChild>
                        <a href={`tel:${n.value.replace(/[^\d+]/g, '')}`}>
                            <Phone size={16} />
                            {t(`contact.call.${n.key}`, { number: n.value })}
                        </a>
                    </DropdownMenuItem>
                ))}
            </DropdownMenuContent>
        </DropdownMenu>
    );
}

export function FeeLearnersTable({
    data,
    isLoading,
    error,
    currentPage,
    onPageChange,
    onOpen,
    showCentre,
    institute,
    currency,
}: {
    data: FeeLearnersPage | undefined;
    isLoading: boolean;
    error: unknown;
    currentPage: number;
    onPageChange: (page: number) => void;
    onOpen: (learner: FeeLearner) => void;
    showCentre: boolean;
    institute: string;
    currency: string;
}) {
    const { t } = useTranslation('studentFees');

    const columns = useMemo<ColumnDef<FeeLearner>[]>(() => {
        const dash = <span className="text-neutral-400">—</span>;
        return [
            {
                id: 'name',
                header: t('col.name'),
                size: 200,
                cell: ({ row: { original: l } }) => (
                    <div className="min-w-0">
                        <div className="truncate font-medium text-neutral-700">
                            {l.full_name || l.email || l.mobile_number || '—'}
                        </div>
                        <div className="truncate text-caption text-neutral-500">
                            {[l.enrollment_number, l.mobile_number || l.email]
                                .filter(Boolean)
                                .join(' · ')}
                        </div>
                    </div>
                ),
            },
            {
                id: 'batch',
                header: t('col.batch'),
                size: 190,
                cell: ({ row: { original: l } }) => {
                    const names = l.batches.map((b) => b.name).filter(Boolean);
                    const centre = l.centres.map((c) => c.name).filter(Boolean).join(', ');
                    return (
                        <div className="min-w-0">
                            <div className="truncate text-neutral-700" title={names.join('\n')}>
                                {names[0] || t('noBatch')}
                                {names.length > 1 && (
                                    <span className="text-neutral-500"> +{names.length - 1}</span>
                                )}
                            </div>
                            {showCentre && centre && (
                                <div className="truncate text-caption text-neutral-500">
                                    {centre}
                                </div>
                            )}
                        </div>
                    );
                },
            },
            {
                id: 'status',
                header: t('col.status'),
                size: 150,
                cell: ({ row: { original: l } }) => (
                    <div className="space-y-0.5">
                        <StatusChip
                            text={t(`status.${l.status}`)}
                            textSize="text-caption"
                            status={STATUS_CHIP[l.status]}
                            showIcon={false}
                        />
                        {l.payment_type && (
                            <div className="truncate text-caption text-neutral-500">
                                {l.payment_type}
                                {l.plan_count > 1 && ` +${l.plan_count - 1}`}
                            </div>
                        )}
                    </div>
                ),
            },
            {
                id: 'overdue',
                header: t('col.overdue'),
                size: 110,
                cell: ({ row: { original: l } }) =>
                    l.overdue > 0 ? (
                        <div>
                            <div className="font-semibold tabular-nums text-danger-600">
                                {money(l.overdue, l.currency, currency)}
                            </div>
                            <div className="text-caption text-danger-600">
                                {t('daysOverdue', { count: l.days_overdue })}
                            </div>
                        </div>
                    ) : (
                        dash
                    ),
            },
            {
                id: 'pending',
                header: t('col.pending'),
                size: 120,
                cell: ({ row: { original: l } }) =>
                    l.pending > 0 ? (
                        <div>
                            <div className="font-semibold tabular-nums text-neutral-700">
                                {money(l.pending, l.currency, currency)}
                            </div>
                            {l.pending_installments > 0 && (
                                <div className="text-caption text-neutral-500">
                                    {t('installmentsLeft', { count: l.pending_installments })}
                                </div>
                            )}
                        </div>
                    ) : (
                        dash
                    ),
            },
            {
                id: 'paid',
                header: t('col.paidOfTotal'),
                size: 160,
                cell: ({ row: { original: l } }) =>
                    l.total > 0 ? (
                        <div className="space-y-1">
                            <div className="tabular-nums text-neutral-700">
                                {money(l.paid, l.currency, currency)}
                                <span className="text-neutral-500">
                                    {' / '}
                                    {money(l.total, l.currency, currency)}
                                </span>
                            </div>
                            <Progress
                                value={paidPercent(l.paid, l.total)}
                                className="h-1.5 !bg-neutral-100"
                            />
                        </div>
                    ) : (
                        dash
                    ),
            },
            {
                id: 'next_due',
                header: t('col.nextDue'),
                size: 120,
                cell: ({ row: { original: l } }) =>
                    l.next_due_date ? (
                        <div>
                            {l.next_due_amount != null && (
                                <div className="tabular-nums text-neutral-700">
                                    {money(l.next_due_amount, l.currency, currency)}
                                </div>
                            )}
                            <div className="text-caption text-neutral-500">
                                {formatDay(l.next_due_date)}
                            </div>
                        </div>
                    ) : (
                        dash
                    ),
            },
            {
                id: 'last_payment',
                header: t('col.lastPayment'),
                size: 120,
                cell: ({ row: { original: l } }) =>
                    l.last_payment_date ? (
                        <span className="text-neutral-600">{formatDay(l.last_payment_date)}</span>
                    ) : (
                        dash
                    ),
            },
            {
                id: 'contact',
                header: t('col.contact'),
                size: 80,
                cell: ({ row: { original: l } }) => (
                    <ContactMenu learner={l} institute={institute} currency={currency} />
                ),
            },
        ];
    }, [t, showCentre, institute, currency]);

    const tableData = useMemo(
        () =>
            data && {
                content: data.content,
                total_pages: data.total_pages,
                page_no: data.number,
                page_size: data.size,
                total_elements: data.total_elements,
                last: data.number >= data.total_pages - 1,
            },
        [data]
    );

    if (!isLoading && !error && data?.content.length === 0) {
        return (
            <p className="rounded-lg border border-neutral-200 bg-white p-12 text-center text-body text-neutral-500">
                {t('empty')}
            </p>
        );
    }
    return (
        <div className="space-y-4">
            <MyTable<FeeLearner>
                data={tableData}
                columns={columns}
                isLoading={isLoading}
                error={error}
                currentPage={currentPage}
                fillContainer
                onCellClick={(learner, column) => {
                    if (column.id !== 'contact') onOpen(learner);
                }}
            />
            {!!data && data.total_pages > 1 && (
                <MyPagination
                    currentPage={currentPage}
                    totalPages={data.total_pages}
                    onPageChange={onPageChange}
                    totalElements={data.total_elements}
                    pageSize={data.size}
                />
            )}
        </div>
    );
}
