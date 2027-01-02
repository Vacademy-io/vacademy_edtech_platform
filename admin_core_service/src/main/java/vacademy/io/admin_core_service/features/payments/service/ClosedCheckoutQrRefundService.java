package vacademy.io.admin_core_service.features.payments.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.entity.InstitutePaymentGatewayMapping;
import vacademy.io.admin_core_service.features.institute.repository.InstitutePaymentGatewayMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository.PendingRazorpayLogRow;
import vacademy.io.common.payment.enums.PaymentGateway;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A learner who pays by UPI on the QR of a Razorpay checkout that has already closed (dismissed,
 * or timed out while the UPI app was open) is refunded by Razorpay itself, within a minute, with
 * the reason "The checkout order associated to the QR is closed". That payment carries no order
 * and no notes, so the normal webhook path cannot tell whose it is: the admin sees a "Payment
 * pending" order while the learner holds a "Paid" UPI screen.
 *
 * <p>For such a refund event this finds the institute (whose webhook secret signed the event),
 * then the learner's pending Razorpay order (same mobile number or email, same amount, opened
 * shortly before the payment), and writes the payment and its refund onto that order's payment
 * logs under {@link #DATA_KEY} of {@code payment_specific_data}, for the admin to see. It never
 * changes a status, an amount or an enrolment.
 */
@Slf4j
@Service
public class ClosedCheckoutQrRefundService {

    /** Key in {@code payment_log.payment_specific_data}: a list, one entry per Razorpay payment id. */
    public static final String DATA_KEY = "closed_checkout_qr_payments";

    private static final String QR_CLOSED_REASON = "qr is closed";
    /** How long before the QR payment the learner's checkout may have been opened. */
    private static final Duration ORDER_LOOKBACK = Duration.ofHours(6);
    /** Clock skew between Razorpay's payment time and our log's creation time. */
    private static final Duration ORDER_LOOKAHEAD = Duration.ofMinutes(5);
    /** A value no student row holds, so an IN list is never empty (no NUL: Postgres text refuses it). */
    static final String NO_VALUE = "~no-match~";
    private static final List<String> REFUND_STATUS_ORDER = List.of("created", "pending", "processed");
    private static final ObjectMapper STATIC_JSON = new ObjectMapper();

    public enum Outcome {
        /** Not a closed-checkout QR refund: the caller goes on as before. */
        NOT_APPLICABLE,
        /** No institute's webhook secret signed the event. */
        NO_INSTITUTE,
        /** The institute is known but no pending order of the payer matched. */
        NO_ORDER,
        /** Written onto the matched order's payment logs. */
        RECORDED
    }

    public record Result(Outcome outcome, String paymentLogId) {
        static Result of(Outcome outcome) {
            return new Result(outcome, null);
        }
    }

    private final InstitutePaymentGatewayMappingRepository gatewayMappingRepository;
    private final PaymentLogRepository paymentLogRepository;
    private final ObjectMapper objectMapper;

    public ClosedCheckoutQrRefundService(InstitutePaymentGatewayMappingRepository gatewayMappingRepository,
                                         PaymentLogRepository paymentLogRepository,
                                         ObjectMapper objectMapper) {
        this.gatewayMappingRepository = gatewayMappingRepository;
        this.paymentLogRepository = paymentLogRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * @param signature the X-Razorpay-Signature of a live delivery; null for a super-admin
     *                  reprocess of a stored webhook (its signature is not stored), in which case
     *                  every institute with Razorpay is a candidate and only the learner match decides
     */
    @Transactional
    public Result handle(String payload, String signature) {
        JsonNode root;
        try {
            root = objectMapper.readTree(payload);
        } catch (Exception e) {
            return Result.of(Outcome.NOT_APPLICABLE);
        }
        if (!isClosedCheckoutQrRefund(root)) {
            return Result.of(Outcome.NOT_APPLICABLE);
        }
        JsonNode payment = root.path("payload").path("payment").path("entity");
        JsonNode refund = root.path("payload").path("refund").path("entity");

        Set<String> institutes = candidateInstitutes(payload, signature);
        if (institutes.isEmpty()) {
            return Result.of(Outcome.NO_INSTITUTE);
        }

        Optional<PendingRazorpayLogRow> match = findOrder(payment, institutes);
        if (match.isEmpty()) {
            log.info("Closed-checkout QR refund {} for payment {}: no pending order matched",
                    text(refund, "id"), text(payment, "id"));
            return Result.of(Outcome.NO_ORDER);
        }

        PendingRazorpayLogRow row = match.get();
        List<String> ids = StringUtils.hasText(row.getPaymentGroupId())
                ? paymentLogRepository.findIdsByPaymentGroupId(row.getPaymentGroupId())
                : List.of(row.getId());
        if (ids.isEmpty()) {
            ids = List.of(row.getId());
        }
        // refund.created and refund.processed land within milliseconds of each other.
        paymentLogRepository.lockIdsInOrder(ids);
        Map<String, Object> entry = entryOf(payment, refund);
        for (PaymentLog paymentLog : paymentLogRepository.findAllById(ids)) {
            String merged = withEntry(paymentLog.getPaymentSpecificData(), entry);
            if (merged != null) {
                paymentLog.setPaymentSpecificData(merged);
                paymentLogRepository.save(paymentLog);
            }
        }
        log.info("Closed-checkout QR payment {} (refund {}) recorded on payment log {}",
                text(payment, "id"), text(refund, "id"), row.getId());
        return new Result(Outcome.RECORDED, row.getId());
    }

    /**
     * True when the stored payment_specific_data records a closed-checkout QR payment whose refund
     * the gateway has confirmed (refund_status "processed"). Never throws; false on anything else.
     */
    public static boolean hasProcessedRefund(String paymentSpecificData) {
        if (paymentSpecificData == null || !paymentSpecificData.contains(DATA_KEY)) {
            return false;
        }
        try {
            JsonNode list = STATIC_JSON.readTree(paymentSpecificData).path(DATA_KEY);
            if (!list.isArray()) {
                return false;
            }
            for (JsonNode entry : list) {
                if ("processed".equalsIgnoreCase(entry.path("refund_status").asText(""))) {
                    return true;
                }
            }
        } catch (Exception e) {
            return false;
        }
        return false;
    }

    /** A refund Razorpay made itself because the checkout behind the QR had closed. */
    static boolean isClosedCheckoutQrRefund(JsonNode root) {
        String event = root.path("event").asText("");
        if (!event.startsWith("refund.")) {
            return false;
        }
        JsonNode payment = root.path("payload").path("payment").path("entity");
        if (payment.isMissingNode() || StringUtils.hasText(text(payment, "order_id"))) {
            return false;
        }
        String reason = root.path("payload").path("refund").path("entity").path("notes")
                .path("refund_reason").asText("");
        return reason.toLowerCase(Locale.ROOT).contains(QR_CLOSED_REASON);
    }

    private Set<String> candidateInstitutes(String payload, String signature) {
        List<InstitutePaymentGatewayMapping> mappings = gatewayMappingRepository
                .findAllByVendorAndStatusIn(PaymentGateway.RAZORPAY.name(), List.of("ACTIVE"));
        Set<String> institutes = new LinkedHashSet<>();
        for (InstitutePaymentGatewayMapping mapping : mappings) {
            if (signature == null) {
                institutes.add(mapping.getInstituteId());
                continue;
            }
            String secret = webhookSecretOf(mapping.getPaymentGatewaySpecificData());
            if (secret != null && signatureMatches(payload, signature, secret)) {
                institutes.add(mapping.getInstituteId());
            }
        }
        return institutes;
    }

    private String webhookSecretOf(String gatewayJson) {
        if (!StringUtils.hasText(gatewayJson)) {
            return null;
        }
        try {
            String secret = objectMapper.readTree(gatewayJson).path("webhookSecret").asText(null);
            return StringUtils.hasText(secret) ? secret : null;
        } catch (Exception e) {
            return null;
        }
    }

    static boolean signatureMatches(String payload, String signature, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    signature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    /** The newest pending order of the payer, in one of the institutes, for the paid amount. */
    private Optional<PendingRazorpayLogRow> findOrder(JsonNode payment, Set<String> institutes) {
        Set<String> phones = phonesOf(payment);
        Set<String> emails = emailsOf(payment);
        if (phones.isEmpty() && emails.isEmpty()) {
            return Optional.empty();
        }
        long amountMinor = payment.path("amount").asLong(-1);
        long paidAtEpoch = payment.path("created_at").asLong(0);
        if (amountMinor < 0 || paidAtEpoch <= 0) {
            return Optional.empty();
        }
        LocalDateTime paidAt = LocalDateTime.ofInstant(Instant.ofEpochSecond(paidAtEpoch), ZoneOffset.UTC);
        List<PendingRazorpayLogRow> rows = paymentLogRepository.findPendingRazorpayLogsOfStudents(
                phones.isEmpty() ? Set.of(NO_VALUE) : phones,
                emails.isEmpty() ? Set.of(NO_VALUE) : emails,
                paidAt.minus(ORDER_LOOKBACK), paidAt.plus(ORDER_LOOKAHEAD));
        for (PendingRazorpayLogRow row : rows) {
            if (row.getPaymentAmount() == null
                    || Math.round(row.getPaymentAmount() * 100) != amountMinor) {
                continue;
            }
            if (institutes.contains(instituteOf(row.getPaymentSpecificData()))) {
                return Optional.of(row);
            }
        }
        return Optional.empty();
    }

    /**
     * The payer's mobile number as student rows store it (with and without the 91 prefix), from
     * the payment's contact and from a UPI id like {@code 9876543210@bank}.
     */
    static Set<String> phonesOf(JsonNode payment) {
        Set<String> phones = new LinkedHashSet<>();
        List<String> sources = new ArrayList<>();
        sources.add(text(payment, "contact"));
        String vpa = text(payment, "vpa");
        if (vpa == null) {
            vpa = text(payment.path("upi"), "vpa");
        }
        if (vpa != null && vpa.contains("@")) {
            sources.add(vpa.substring(0, vpa.indexOf('@')));
        }
        for (String source : sources) {
            if (source == null) {
                continue;
            }
            String digits = source.replaceAll("\\D", "");
            String local = null;
            if (digits.length() == 10) {
                local = digits;
            } else if (digits.length() == 12 && digits.startsWith("91")) {
                local = digits.substring(2);
            }
            // A UPI id that is not just a number (name@bank, 9876543210-2@bank) says nothing.
            if (local != null && source.replaceAll("[\\s+\\-]", "").equals(digits)) {
                phones.add(local);
                phones.add("91" + local);
                phones.add("+91" + local);
            }
        }
        return phones;
    }

    static Set<String> emailsOf(JsonNode payment) {
        Set<String> emails = new LinkedHashSet<>();
        String email = text(payment, "email");
        if (email != null && email.contains("@") && !email.endsWith("@razorpay.com")) {
            emails.add(email.trim());
            emails.add(email.trim().toLowerCase(Locale.ROOT));
        }
        return emails;
    }

    private String instituteOf(String paymentSpecificData) {
        if (!StringUtils.hasText(paymentSpecificData)) {
            return null;
        }
        try {
            JsonNode request = objectMapper.readTree(paymentSpecificData).path("originalRequest");
            String id = text(request, "institute_id");
            return id != null ? id : text(request, "instituteId");
        } catch (Exception e) {
            return null;
        }
    }

    static Map<String, Object> entryOf(JsonNode payment, JsonNode refund) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("payment_id", text(payment, "id"));
        entry.put("amount", payment.path("amount").asLong(0) / 100.0);
        entry.put("currency", text(payment, "currency"));
        entry.put("method", text(payment, "method"));
        String vpa = text(payment, "vpa");
        entry.put("vpa", vpa != null ? vpa : text(payment.path("upi"), "vpa"));
        entry.put("utr", text(payment.path("acquirer_data"), "rrn"));
        entry.put("paid_at", epochToIso(payment.path("created_at").asLong(0)));
        entry.put("refund_id", text(refund, "id"));
        entry.put("refund_amount", refund.path("amount").asLong(0) / 100.0);
        entry.put("refund_status", text(refund, "status"));
        entry.put("refund_reason", text(refund.path("notes"), "refund_reason"));
        entry.put("refunded_at", epochToIso(refund.path("created_at").asLong(0)));
        return entry;
    }

    /**
     * The stored JSON with the entry put in (replacing one for the same payment, but never moving
     * its refund back from processed to created). Null when the stored value is not a JSON object.
     */
    String withEntry(String stored, Map<String, Object> entry) {
        Map<String, Object> data;
        try {
            data = StringUtils.hasText(stored)
                    ? objectMapper.readValue(stored, new TypeReference<LinkedHashMap<String, Object>>() {})
                    : new LinkedHashMap<>();
        } catch (Exception e) {
            return null;
        }
        List<Map<String, Object>> entries = new ArrayList<>();
        Object existing = data.get(DATA_KEY);
        if (existing instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) map;
                    entries.add(typed);
                }
            }
        }
        boolean replaced = false;
        for (int i = 0; i < entries.size(); i++) {
            Map<String, Object> old = entries.get(i);
            if (String.valueOf(old.get("payment_id")).equals(String.valueOf(entry.get("payment_id")))) {
                Map<String, Object> next = new LinkedHashMap<>(entry);
                if (rank(old.get("refund_status")) > rank(entry.get("refund_status"))) {
                    next.put("refund_status", old.get("refund_status"));
                }
                entries.set(i, next);
                replaced = true;
            }
        }
        if (!replaced) {
            entries.add(entry);
        }
        data.put(DATA_KEY, entries);
        try {
            return objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            return null;
        }
    }

    private static int rank(Object refundStatus) {
        return refundStatus == null ? -1 : REFUND_STATUS_ORDER.indexOf(String.valueOf(refundStatus));
    }

    private static String epochToIso(long epochSeconds) {
        return epochSeconds > 0 ? Instant.ofEpochSecond(epochSeconds).toString() : null;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        String s = value.asText();
        return StringUtils.hasText(s) ? s : null;
    }
}
