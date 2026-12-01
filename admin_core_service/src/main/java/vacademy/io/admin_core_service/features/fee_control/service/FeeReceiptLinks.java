package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The fee receipts issued for a payment by the instalment routes. Those receipts are filed
 * against the bills they cover, not against the payment, so taking the payment back has to
 * find them: by the payment id a receipt carries in its data ({@link #PAYMENT_KEY}), and, for
 * a receipt issued before that id was stored, by the learner, the bills, the amount and the
 * minutes around the payment, accepted only when exactly one receipt fits.
 */
@Slf4j
@Component
public class FeeReceiptLinks {

    /** The key in a receipt's {@code invoice_data_json} naming the payment it was issued for. */
    public static final String PAYMENT_KEY = "payment_log_id";

    private static final String RECEIPT_SOURCE = "STUDENT_FEE_PAYMENT";
    private static final String ISSUED = "GENERATED";
    private static final String MARKED = "REJECTED";

    private final InvoiceRepository invoiceRepository;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    public FeeReceiptLinks(InvoiceRepository invoiceRepository, ObjectMapper objectMapper) {
        this.invoiceRepository = invoiceRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Marks the receipts issued for {@code payment} as no longer standing.
     *
     * @param billIds        the bills the payment was allocated to
     * @param allocatedTotal what it had allocated across them
     * @return how many receipts were marked
     */
    public int markReceiptsOf(PaymentLog payment, Collection<String> billIds, BigDecimal allocatedTotal,
            String reason, String by) {
        if (payment == null || !StringUtils.hasText(payment.getId()) || !StringUtils.hasText(payment.getUserId())) {
            return 0;
        }
        Set<String> ids = new LinkedHashSet<>(linked(payment));
        if (ids.isEmpty()) {
            ids.addAll(issuedAlongside(payment, billIds, allocatedTotal));
        }
        int marked = 0;
        for (Invoice receipt : invoiceRepository.findAllById(ids)) {
            if (!ISSUED.equalsIgnoreCase(receipt.getStatus())) {
                continue;
            }
            receipt.setStatus(MARKED);
            receipt.setInvoiceDataJson(withAudit(receipt.getInvoiceDataJson(), payment.getId(), reason, by));
            invoiceRepository.save(receipt);
            marked++;
        }
        return marked;
    }

    /**
     * The payment a fee receipt of this institute was issued for, or null: the payment id the
     * receipt carries; for a receipt issued before that id was stored, the learner's one
     * payment written in the minutes before it that put the receipt's amount on its bills.
     * Null for anything that is not such a receipt, and when more than one payment fits.
     */
    @SuppressWarnings("unchecked")
    public String paymentIdOfReceipt(String instituteId, String receiptId) {
        if (!StringUtils.hasText(instituteId) || !StringUtils.hasText(receiptId)) {
            return null;
        }
        Invoice receipt = invoiceRepository.findById(receiptId).orElse(null);
        if (receipt == null || !RECEIPT_SOURCE.equals(receipt.getSource())
                || !instituteId.equals(receipt.getInstituteId()) || !StringUtils.hasText(receipt.getUserId())) {
            return null;
        }
        if (StringUtils.hasText(receipt.getInvoiceDataJson())) {
            try {
                Object named = objectMapper.readValue(receipt.getInvoiceDataJson(), Map.class).get(PAYMENT_KEY);
                if (named != null && StringUtils.hasText(named.toString())) {
                    return named.toString();
                }
            } catch (Exception e) {
                // Read as a receipt with no payment id stored.
            }
        }
        if (receipt.getTotalAmount() == null || receipt.getCreatedAt() == null) {
            return null;
        }
        List<Object> billIds = entityManager.createNativeQuery(
                        "SELECT li.source_id FROM invoice_line_item li WHERE li.invoice_id = :id AND li.source_id IS NOT NULL")
                .setParameter("id", receiptId)
                .getResultList();
        if (billIds.isEmpty()) {
            return null;
        }
        // The mirror of issuedAlongside: the receipt is written up to ten minutes after its payment.
        List<Object> rows = entityManager.createNativeQuery("""
                        SELECT pl.id
                          FROM payment_log pl
                         WHERE pl.user_id = :userId
                           AND pl.created_at >= :fromTime
                           AND pl.created_at <= :toTime
                           AND (SELECT COALESCE(SUM(l.amount_allocated), 0)
                                  FROM student_fee_allocation_ledger l
                                 WHERE l.payment_log_id = pl.id
                                   AND l.amount_allocated > 0
                                   AND l.student_fee_payment_id IN (:billIds)) = :amount
                        """)
                .setParameter("userId", receipt.getUserId())
                .setParameter("fromTime", receipt.getCreatedAt().minusMinutes(10))
                .setParameter("toTime", receipt.getCreatedAt().plusMinutes(1))
                .setParameter("billIds", strings(billIds))
                .setParameter("amount", receipt.getTotalAmount())
                .getResultList();
        List<String> found = strings(rows);
        return found.size() == 1 ? found.get(0) : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> linked(PaymentLog payment) {
        List<Object> rows = entityManager.createNativeQuery("""
                        SELECT i.id
                          FROM invoice i
                         WHERE i.user_id = :userId
                           AND i.source = :source
                           AND i.status = :issued
                           AND i.invoice_data_json LIKE :needle
                        """)
                .setParameter("userId", payment.getUserId())
                .setParameter("source", RECEIPT_SOURCE)
                .setParameter("issued", ISSUED)
                .setParameter("needle", "%\"" + PAYMENT_KEY + "\":\"" + payment.getId() + "\"%")
                .getResultList();
        return strings(rows);
    }

    @SuppressWarnings("unchecked")
    private List<String> issuedAlongside(PaymentLog payment, Collection<String> billIds, BigDecimal allocatedTotal) {
        if (billIds == null || billIds.isEmpty() || allocatedTotal == null || allocatedTotal.signum() <= 0
                || payment.getCreatedAt() == null) {
            return List.of();
        }
        List<Object> rows = entityManager.createNativeQuery("""
                        SELECT i.id
                          FROM invoice i
                         WHERE i.user_id = :userId
                           AND i.source = :source
                           AND i.status = :issued
                           AND (i.invoice_data_json IS NULL OR i.invoice_data_json NOT LIKE :anyLink)
                           AND i.source_id IN (:billIds)
                           AND i.total_amount = :amount
                           AND i.created_at >= :fromTime
                           AND i.created_at <= :toTime
                        """)
                .setParameter("userId", payment.getUserId())
                .setParameter("source", RECEIPT_SOURCE)
                .setParameter("issued", ISSUED)
                .setParameter("anyLink", "%\"" + PAYMENT_KEY + "\"%")
                .setParameter("billIds", billIds)
                .setParameter("amount", allocatedTotal)
                .setParameter("fromTime", payment.getCreatedAt().minusMinutes(1))
                .setParameter("toTime", payment.getCreatedAt().plusMinutes(10))
                .getResultList();
        List<String> found = strings(rows);
        if (found.size() != 1) {
            if (found.size() > 1) {
                log.info("fee_receipt_links.ambiguous paymentLog={} candidates={}", payment.getId(), found.size());
            }
            return List.of();
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    private String withAudit(String existingJson, String paymentLogId, String reason, String by) {
        try {
            Map<String, Object> data = StringUtils.hasText(existingJson)
                    ? new HashMap<>(objectMapper.readValue(existingJson, Map.class)) : new HashMap<>();
            data.put("voidedPaymentLogId", paymentLogId);
            data.put("voidedBy", StringUtils.hasText(by) ? by : "system");
            data.put("voidedAt", LocalDateTime.now().toString());
            if (StringUtils.hasText(reason)) {
                data.put("voidReason", reason.trim());
            }
            return objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            return existingJson;
        }
    }

    private static List<String> strings(List<Object> rows) {
        List<String> out = new ArrayList<>();
        for (Object row : rows) {
            if (row != null) {
                out.add(row.toString());
            }
        }
        return out;
    }
}
