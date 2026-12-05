package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;

import java.math.BigDecimal;

/**
 * The fee control settings of an institute ({@code FEE_CONTROL_SETTING}), read in one place.
 * Every key is optional and every default is the behaviour an institute had before the key
 * existed.
 *
 * <ul>
 *   <li>{@code dayClose} (boolean, default false): a centre's or the institute's day of
 *       hand-recorded collection can be closed; a closed day takes no further payment, void or
 *       delete until it is reopened.</li>
 *   <li>{@code maxBackdateDays} (whole number 0 or more, default none): how many days before
 *       today a recorded payment may be dated.</li>
 *   <li>{@code allowFutureDatedPayments} (boolean, default true): whether a recorded payment
 *       may be dated after today.</li>
 *   <li>{@code discountApproval} (boolean, default false): a discount above the free limit
 *       goes through a concession request that an approver decides; the person who raised a
 *       request cannot decide it.</li>
 *   <li>{@code discountAutoApprovePercent} (0 to 100, default 0): the share of a plan's fee
 *       that may be taken off directly, without a request, while approval is on.</li>
 *   <li>{@code refunds} (boolean, default false): refunds of recorded payments and returned
 *       payments can be recorded.</li>
 *   <li>{@code reverseLedgerOnRetract} (boolean, default false): retracting an approved
 *       concession takes its credit back out of the learner's account ledger.</li>
 *   <li>{@code fullVoidUnwind} (boolean, default false): voiding a payment also marks the
 *       receipt issued for it by the instalment routes, clears what it left unallocated and
 *       reverses a ledger credit only where one was booked. Refunds and returned payments
 *       always work this way.</li>
 * </ul>
 * The period lock is a record of its own ({@code fee_period_lock}), not a setting.
 */
@Slf4j
@Component
public class FeeControlSettings {

    public static final String KEY = "FEE_CONTROL_SETTING";

    static final String DAY_CLOSE = "dayClose";
    static final String MAX_BACKDATE_DAYS = "maxBackdateDays";
    static final String ALLOW_FUTURE = "allowFutureDatedPayments";
    static final String DISCOUNT_APPROVAL = "discountApproval";
    static final String DISCOUNT_AUTO_APPROVE_PERCENT = "discountAutoApprovePercent";
    static final String REFUNDS = "refunds";
    static final String REVERSE_LEDGER_ON_RETRACT = "reverseLedgerOnRetract";
    static final String FULL_VOID_UNWIND = "fullVoidUnwind";

    /** What applies when nothing is configured or the setting cannot be read. */
    public static final Values DEFAULTS = new Values(false, null, true, false, BigDecimal.ZERO, false,
            false, false);

    public record Values(boolean dayClose, Integer maxBackdateDays, boolean allowFutureDatedPayments,
                         boolean discountApproval, BigDecimal discountAutoApprovePercent, boolean refunds,
                         boolean reverseLedgerOnRetract, boolean fullVoidUnwind) {

        public Values(boolean dayClose, Integer maxBackdateDays, boolean allowFutureDatedPayments,
                boolean discountApproval, BigDecimal discountAutoApprovePercent, boolean refunds) {
            this(dayClose, maxBackdateDays, allowFutureDatedPayments, discountApproval, discountAutoApprovePercent,
                    refunds, false, false);
        }

        /** True when a recorded payment's date is limited in either direction. */
        public boolean limitsPaymentDates() {
            return maxBackdateDays != null || !allowFutureDatedPayments;
        }
    }

    private final ObjectProvider<InstituteSettingService> instituteSettingService;
    private final ObjectMapper objectMapper;

    public FeeControlSettings(ObjectProvider<InstituteSettingService> instituteSettingService,
            ObjectMapper objectMapper) {
        this.instituteSettingService = instituteSettingService;
        this.objectMapper = objectMapper;
    }

    public Values of(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return DEFAULTS;
        }
        try {
            Object raw = instituteSettingService.getObject().getSettingByInstituteIdAndKey(instituteId,
                    SettingKeyEnums.FEE_CONTROL_SETTING.name());
            return raw == null ? DEFAULTS : parse(objectMapper.valueToTree(raw));
        } catch (Exception e) {
            log.warn("fee_control.settings_read_failed instituteId={}: {}", instituteId, e.getMessage());
            return DEFAULTS;
        }
    }

    /** The values in a setting's {@code data} object; anything missing or malformed is its default. */
    static Values parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            return DEFAULTS;
        }
        Integer maxBackdateDays = null;
        JsonNode rawDays = node.path(MAX_BACKDATE_DAYS);
        if (rawDays.isNumber() || rawDays.isTextual()) {
            try {
                int days = new BigDecimal(rawDays.asText().trim()).intValueExact();
                maxBackdateDays = days < 0 ? null : days;
            } catch (NumberFormatException | ArithmeticException e) {
                maxBackdateDays = null;
            }
        }
        BigDecimal autoApprove = BigDecimal.ZERO;
        JsonNode rawPercent = node.path(DISCOUNT_AUTO_APPROVE_PERCENT);
        if (rawPercent.isNumber() || rawPercent.isTextual()) {
            try {
                autoApprove = new BigDecimal(rawPercent.asText().trim());
            } catch (NumberFormatException e) {
                autoApprove = BigDecimal.ZERO;
            }
        }
        if (autoApprove.signum() < 0) {
            autoApprove = BigDecimal.ZERO;
        } else if (autoApprove.compareTo(BigDecimal.valueOf(100)) > 0) {
            autoApprove = BigDecimal.valueOf(100);
        }
        return new Values(
                node.path(DAY_CLOSE).asBoolean(false),
                maxBackdateDays,
                node.path(ALLOW_FUTURE).asBoolean(true),
                node.path(DISCOUNT_APPROVAL).asBoolean(false),
                autoApprove,
                node.path(REFUNDS).asBoolean(false),
                node.path(REVERSE_LEDGER_ON_RETRACT).asBoolean(false),
                node.path(FULL_VOID_UNWIND).asBoolean(false));
    }
}
