package vacademy.io.admin_core_service.features.invoice.service;

import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceDTO;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The per-learner list of {@link InvoiceService#learnerInvoices} together with the records each
 * of its rows is made of. A row stands either for one invoice, or for one or more installments
 * and, when the newest payment of an installment has a receipt, for that receipt as well: the
 * row then carries the receipt's id, number and PDF link, and the list leaves the receipt's own
 * row out. {@link #rows()} is the list; {@link #openTo} is the same list made of only the
 * records a caller may open.
 */
public final class LearnerInvoiceList {

    /** Builds rows again from records the list already holds. Nothing is read for them. */
    interface Rows {

        /**
         * Installment rows for these installments: under their receipts, or as installments that
         * have no receipt. A row for only some installments of a receipt adds up those
         * installments and never takes the receipt's own total.
         */
        List<InvoiceDTO> ofInstallments(List<StudentFeePayment> installments, boolean underTheirReceipts);

        /**
         * A receipt some installment row carries, as a row of its own; null when there is none
         * with this id, or when it is not of the institute the list is for.
         */
        InvoiceDTO ofReceipt(String invoiceId);
    }

    /**
     * What {@link #openTo} answers.
     *
     * @param rows    the list for the caller
     * @param changed how many rows of the list as shown are left out or come back in another
     *                form (without their receipt, or for fewer installments)
     */
    public record Open(List<InvoiceDTO> rows, int changed) {
    }

    /** An installment row: the installments it adds up and the receipt it carries. */
    private static final class InstallmentRow {
        private final InvoiceDTO row;
        private final List<StudentFeePayment> installments = new ArrayList<>();
        /** The row carries something of a receipt. */
        private final boolean underReceipt;
        /** That receipt's id; null when the row carries none, or one that cannot be asked about. */
        private final String receiptId;

        private InstallmentRow(InvoiceDTO row, String[] receipt) {
            this.row = row;
            this.underReceipt = receipt != null;
            this.receiptId = receipt != null && StringUtils.hasText(receipt[0]) ? receipt[0] : null;
        }
    }

    /** Every invoice of the learner as a row, in the order read; also those an installment row stands for. */
    private final List<InvoiceDTO> invoiceRows;
    /** Every installment row, in the order built. */
    private final List<InstallmentRow> installmentRows = new ArrayList<>();
    private final Map<InvoiceDTO, InstallmentRow> installmentRowOf = new IdentityHashMap<>();
    private List<InvoiceDTO> rows = List.of();
    private Comparator<InvoiceDTO> order = (a, b) -> 0;
    private Rows again;

    LearnerInvoiceList(List<InvoiceDTO> invoiceRows) {
        this.invoiceRows = List.copyOf(invoiceRows);
    }

    /** The installment went into this row, which carries this receipt (null: none). */
    void rowAddsUp(InvoiceDTO row, StudentFeePayment installment, String[] receipt) {
        InstallmentRow made = installmentRowOf.get(row);
        if (made == null) {
            made = new InstallmentRow(row, receipt);
            installmentRowOf.put(row, made);
            installmentRows.add(made);
        }
        made.installments.add(installment);
    }

    void builtBy(Rows again) {
        this.again = again;
    }

    /** The list is these rows, in this order. */
    LearnerInvoiceList answeredAs(List<InvoiceDTO> rows, Comparator<InvoiceDTO> order) {
        this.rows = rows;
        this.order = order;
        return this;
    }

    /** The list: what {@link InvoiceService#getInvoicesByUserId(String, String)} answers. */
    public List<InvoiceDTO> rows() {
        return rows;
    }

    /**
     * The list for a caller who may open only some of the records behind it. Each record is
     * judged on its own, as the routes that open one invoice or one installment judge it:
     * <ul>
     * <li>the row of an invoice stays when the invoice is open to the caller;</li>
     * <li>an installment row adds up the installments that are open to the caller, and is left
     * out when none is;</li>
     * <li>it carries its receipt's id, number and PDF link only when that receipt is open to the
     * caller; otherwise each installment comes back as an installment with no receipt does.
     * Receipts of earlier payments of the installment, which the list does not show to anyone,
     * are not shown here either;</li>
     * <li>a receipt that is open to the caller while none of the installments under it is, is
     * listed as an invoice of its own, unless it is filed under another institute than the list
     * is for.</li>
     * </ul>
     * So every invoice and every installment the list shows that is open to the caller is in the
     * answer, and nothing of a record that is not. When all of them are open the answer is
     * {@code shown} itself. No row of {@code shown} is modified.
     *
     * @param shown            the rows of {@link #rows()} that are being answered
     * @param invoicesOpen     of these invoice ids, the ones open to the caller; asked at most once
     * @param installmentsOpen of these installment ids, the ones open to the caller; asked at most once
     */
    public Open openTo(List<InvoiceDTO> shown,
            Function<Collection<String>, Set<String>> invoicesOpen,
            Function<Collection<String>, Set<String>> installmentsOpen) {
        Set<InvoiceDTO> isShown = Collections.newSetFromMap(new IdentityHashMap<>());
        isShown.addAll(shown);
        List<InstallmentRow> installmentRowsShown = installmentRows.stream()
                .filter(made -> isShown.contains(made.row)).toList();
        List<InvoiceDTO> invoiceRowsShown = invoiceRows.stream().filter(isShown::contains).toList();

        Set<String> invoiceIds = new LinkedHashSet<>();
        Set<String> installmentIds = new LinkedHashSet<>();
        for (InvoiceDTO row : invoiceRowsShown) {
            if (StringUtils.hasText(row.getId())) {
                invoiceIds.add(row.getId());
            }
        }
        for (InstallmentRow made : installmentRowsShown) {
            if (made.receiptId != null) {
                invoiceIds.add(made.receiptId);
            }
            for (StudentFeePayment installment : made.installments) {
                if (StringUtils.hasText(installment.getId())) {
                    installmentIds.add(installment.getId());
                }
            }
        }
        Set<String> openInvoices = invoiceIds.isEmpty() ? Set.of() : invoicesOpen.apply(invoiceIds);
        Set<String> openInstallments = installmentIds.isEmpty() ? Set.of() : installmentsOpen.apply(installmentIds);

        // A row that stands for nothing this list knows of cannot be judged: it is left out.
        int changed = shown.size() - invoiceRowsShown.size() - installmentRowsShown.size();
        List<InvoiceDTO> installmentRowsOpen = new ArrayList<>();
        Set<String> receiptsCarried = new LinkedHashSet<>();
        Set<String> receiptsLeftWithoutRow = new LinkedHashSet<>();
        for (InstallmentRow made : installmentRowsShown) {
            boolean receiptOpen = made.receiptId != null && openInvoices.contains(made.receiptId);
            List<StudentFeePayment> open = made.installments.stream()
                    .filter(installment -> installment.getId() != null && openInstallments.contains(installment.getId()))
                    .toList();
            if (open.size() == made.installments.size() && (receiptOpen || !made.underReceipt)) {
                installmentRowsOpen.add(made.row);
            } else {
                changed++;
                if (!open.isEmpty()) {
                    installmentRowsOpen.addAll(again.ofInstallments(open, receiptOpen));
                }
            }
            if (receiptOpen) {
                (open.isEmpty() ? receiptsLeftWithoutRow : receiptsCarried).add(made.receiptId);
            }
        }
        receiptsLeftWithoutRow.removeAll(receiptsCarried);

        List<InvoiceDTO> open = new ArrayList<>();
        for (InvoiceDTO row : invoiceRows) {
            boolean invoiceOpen = StringUtils.hasText(row.getId()) && openInvoices.contains(row.getId());
            if (isShown.contains(row)) {
                if (invoiceOpen) {
                    open.add(row);
                    receiptsLeftWithoutRow.remove(row.getId());
                } else {
                    changed++;
                }
            } else if (invoiceOpen && receiptsLeftWithoutRow.remove(row.getId())) {
                // In the list an installment row stands for this invoice; for this caller none does.
                open.add(row);
            }
        }
        if (changed == 0) {
            return new Open(shown, 0);
        }
        // A receipt that is not one of the learner's invoices here has no row built yet.
        for (String receiptId : receiptsLeftWithoutRow) {
            InvoiceDTO row = again.ofReceipt(receiptId);
            if (row != null) {
                open.add(row);
            }
        }
        open.addAll(installmentRowsOpen);
        open.sort(order);
        return new Open(open, changed);
    }
}
