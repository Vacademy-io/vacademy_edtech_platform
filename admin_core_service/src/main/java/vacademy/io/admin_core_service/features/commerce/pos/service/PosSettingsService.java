package vacademy.io.admin_core_service.features.commerce.pos.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.order.enums.TenderMode;
import vacademy.io.admin_core_service.features.commerce.pos.dto.PosDtos;
import vacademy.io.admin_core_service.features.commerce.stock.service.CommerceStockSettings;
import vacademy.io.admin_core_service.features.commerce.storefront.service.SettingsVersion;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceInputRules;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The counter's limits in {@code COMMERCE_SETTING.limits}: {@code cashierDiscountPercent},
 * {@code cashRefundLimit}, {@code cashVarianceLimit}. Read here only (the stock settings read
 * their own two keys of {@code limits}, which every write here leaves as stored).
 *
 * <p>Unset or unreadable values are safe: the discount a cashier may give is 5 % of the bill, a
 * cash refund and a non-zero close difference by a cashier need a manager's PIN (limit 0).
 * A write is read-modify-write under the institute row lock, as the other commerce setting
 * writers do: only these three keys change.
 *
 * <p>The counter's payment modes in {@code COMMERCE_SETTING.pos.tenders}: the modes of
 * {@link TenderMode#STAFF_RECEIVED} that are on, CASH always among them (refunds and the float
 * run on cash). Missing or unreadable = all five on (the behaviour before the setting existed).
 * The sale, the paper-bill entry and a tender change refuse a mode that is off
 * ({@code TENDER_NOT_ENABLED}, 422); a quote, a refund, a return and a staff order are not
 * limited. A save takes effect for the next bill; bills already made are not touched.
 */
@Slf4j
@Service
public class PosSettingsService {

    public static final BigDecimal DEFAULT_DISCOUNT_PERCENT = new BigDecimal("5.00");
    static final String KEY = CommerceStockSettings.SETTING_KEY;
    static final String LIMITS = "limits";
    static final String DISCOUNT = "cashierDiscountPercent";
    static final String REFUND = "cashRefundLimit";
    static final String VARIANCE = "cashVarianceLimit";
    static final String POS = "pos";
    static final String TENDERS = "tenders";
    /** The refusal of a payment mode the shop switched off. */
    public static final String TENDER_NOT_ENABLED = "TENDER_NOT_ENABLED";
    /** The stored sections the version covers. */
    static final List<String> VERSIONED = List.of(LIMITS, POS);
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999.99");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InstituteSettingService instituteSettingService;
    private final InstituteRepository instituteRepository;
    private final InstituteSettingWriter settingWriter;
    private final CommerceAuditService auditService;
    private final PosAccess access;

    @PersistenceContext
    private EntityManager entityManager;

    public PosSettingsService(InstituteSettingService instituteSettingService, InstituteRepository instituteRepository,
                              InstituteSettingWriter settingWriter, CommerceAuditService auditService,
                              PosAccess access) {
        this.instituteSettingService = instituteSettingService;
        this.instituteRepository = instituteRepository;
        this.settingWriter = settingWriter;
        this.auditService = auditService;
        this.access = access;
    }

    /** The limits in force. */
    public record Limits(BigDecimal cashierDiscountPercent, BigDecimal cashRefundLimit, BigDecimal cashVarianceLimit,
                         boolean configured) {

    }

    /** The counter payment modes that are on; {@code configured} = a readable list is stored. */
    public record Tenders(Set<TenderMode> on, boolean configured) {

        /** The modes in the order of {@link TenderMode}. */
        public List<String> names() {
            List<String> names = new ArrayList<>();
            for (TenderMode mode : TenderMode.values()) {
                if (on.contains(mode)) {
                    names.add(mode.name());
                }
            }
            return names;
        }
    }

    /** {@code GET /pos/settings}: anyone at a till. */
    public PosDtos.SettingsView get(CustomUserDetails user, String instituteId) {
        access.require(user, instituteId, PosAccess.TILL);
        JsonNode root = storedData(instituteId);
        Limits limits = root == null ? safeLimits() : parse(root.path(LIMITS));
        Tenders tenders = root == null ? allTenders() : parseTenders(root.path(POS), instituteId);
        return view(limits, tenders, root == null ? null : SettingsVersion.of(root, VERSIONED));
    }

    /**
     * {@code PUT /pos/settings}: an institute ADMIN only. The limits (all three together) and the
     * tenders are each optional; a part left out keeps its stored value. A save that changes
     * nothing writes no setting and no audit row.
     */
    @Transactional
    public PosDtos.SettingsView update(CustomUserDetails user, String instituteId, PosDtos.SettingsRequest request) {
        access.require(user, instituteId, PosAccess.ADMIN_ONLY);
        if (request == null) {
            throw new InvalidRequestException("VALIDATION: the request has no body");
        }
        boolean limitsSent = request.cashierDiscountPercent() != null || request.cashRefundLimit() != null
                || request.cashVarianceLimit() != null;
        boolean tendersSent = request.tenders() != null;
        if (!limitsSent && !tendersSent) {
            throw new InvalidRequestException("VALIDATION: send the three limits, tenders, or both");
        }
        BigDecimal percent = limitsSent ? percent(request.cashierDiscountPercent()) : null;
        BigDecimal refund = limitsSent ? amount(request.cashRefundLimit(), "cash_refund_limit") : null;
        BigDecimal variance = limitsSent ? amount(request.cashVarianceLimit(), "cash_variance_limit") : null;
        Set<TenderMode> tenders = tendersSent ? tenders(request.tenders()) : null;

        Institute institute = instituteRepository.findByIdForUpdate(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        if (entityManager != null) {
            entityManager.refresh(institute);
        }
        ObjectNode entry = currentEntry(institute.getSetting());
        JsonNode existingData = entry.get("data");
        ObjectNode data = existingData instanceof ObjectNode o ? o : entry.putObject("data");
        String version = SettingsVersion.of(data, VERSIONED);
        if (request.version() != null) {
            SettingsVersion.check(MAPPER.createObjectNode().put(SettingsVersion.FIELD, request.version()), version);
        }

        JsonNode existingLimits = data.get(LIMITS);
        Limits beforeLimits = parse(existingLimits);
        Tenders beforeTenders = parseTenders(data.get(POS), instituteId);
        JsonNode storedLimits = existingLimits == null ? null : existingLimits.deepCopy();
        JsonNode storedPos = data.get(POS) == null ? null : data.get(POS).deepCopy();

        if (limitsSent) {
            ObjectNode limits = existingLimits instanceof ObjectNode o ? o : data.putObject(LIMITS);
            limits.put(DISCOUNT, percent);
            limits.put(REFUND, refund);
            limits.put(VARIANCE, variance);
        }
        if (tendersSent) {
            JsonNode existingPos = data.get(POS);
            ObjectNode pos = existingPos instanceof ObjectNode o ? o : data.putObject(POS);
            pos.set(TENDERS, MAPPER.valueToTree(new Tenders(tenders, true).names()));
        }
        boolean limitsChanged = limitsSent && !Objects.equals(storedLimits, data.get(LIMITS));
        boolean tendersChanged = tendersSent && !Objects.equals(storedPos, data.get(POS));
        Limits afterLimits = parse(data.get(LIMITS));
        Tenders afterTenders = parseTenders(data.get(POS));
        if (!limitsChanged && !tendersChanged) {
            return view(beforeLimits, beforeTenders, version);
        }
        settingWriter.putSettingKey(institute, KEY, entry, InstituteSettingWriter.Actor.tenant(user.getUserId()));

        if (limitsChanged) {
            auditService.record(instituteId, user.getUserId(), null, "POS_LIMITS_CHANGED", "INSTITUTE", instituteId,
                    CommerceInputRules.json(auditView(beforeLimits)), CommerceInputRules.json(auditView(afterLimits)),
                    null);
        }
        if (tendersChanged) {
            auditService.record(instituteId, user.getUserId(), null, "POS_TENDERS_CHANGED", "INSTITUTE", instituteId,
                    CommerceInputRules.json(tenderAudit(beforeTenders)),
                    CommerceInputRules.json(tenderAudit(afterTenders)), null);
        }
        // Hashed as a later read sees the stored JSON (500.00 is read back as 500.0), so this version is the next read's.
        return view(afterLimits, afterTenders, SettingsVersion.of(normalized(data), VERSIONED));
    }

    /** The JSON as it reads back from storage: written and parsed again. */
    private static JsonNode normalized(JsonNode node) {
        try {
            return MAPPER.readTree(MAPPER.writeValueAsString(node));
        } catch (Exception e) {
            throw new VacademyException("Counter settings could not be serialised");
        }
    }

    /** The counter payment modes that are on for an institute; all five where nothing (readable) is stored. */
    public Tenders tenders(String instituteId) {
        JsonNode root = storedData(instituteId);
        return root == null ? allTenders() : parseTenders(root.path(POS), instituteId);
    }

    /**
     * Refuses a counter payment in a mode the shop switched off.
     *
     * @throws VacademyException 422 {@code TENDER_NOT_ENABLED: <mode> ...}
     */
    public void requireTendersEnabled(String instituteId, Collection<TenderMode> modes) {
        if (modes == null || modes.isEmpty()) {
            return;
        }
        Set<TenderMode> on = tenders(instituteId).on();
        for (TenderMode mode : modes) {
            if (mode != null && !on.contains(mode)) {
                throw new VacademyException(HttpStatus.UNPROCESSABLE_ENTITY, TENDER_NOT_ENABLED + ": " + mode.name()
                        + " is switched off for this shop's counters; take the payment another way");
            }
        }
    }

    /** The limits in force for an institute; the safe defaults where nothing (readable) is stored. */
    public Limits limits(String instituteId) {
        JsonNode root = storedData(instituteId);
        return root == null ? safeLimits() : parse(root.path(LIMITS));
    }

    /** The stored COMMERCE_SETTING data (an empty object when none), or null when it cannot be read. */
    private JsonNode storedData(String instituteId) {
        try {
            Object data = instituteSettingService.getSettingByInstituteIdAndKey(instituteId, KEY);
            JsonNode root = data == null ? MAPPER.createObjectNode() : MAPPER.valueToTree(data);
            return root == null || !root.isObject() ? MAPPER.createObjectNode() : root;
        } catch (RuntimeException e) {
            log.warn("Could not read the counter settings of institute {}; the safe defaults apply: {}", instituteId,
                    e.getMessage());
            return null;
        }
    }

    private static Limits safeLimits() {
        return new Limits(DEFAULT_DISCOUNT_PERCENT, ZERO, ZERO, false);
    }

    private static Tenders allTenders() {
        return new Tenders(Collections.unmodifiableSet(EnumSet.copyOf(TenderMode.STAFF_RECEIVED)), false);
    }

    /**
     * The stored {@code pos} object's tender list. Missing, not a list, empty, or holding anything
     * but a counter mode = all five on (fail-safe: today's behaviour). CASH is added when a stored
     * list lacks it.
     */
    static Tenders parseTenders(JsonNode pos) {
        return parseTenders(pos, null);
    }

    /** As {@link #parseTenders(JsonNode)}; a stored list that is present but broken is logged (WARN). */
    static Tenders parseTenders(JsonNode pos, String instituteId) {
        JsonNode list = pos == null || !pos.isObject() ? null : pos.get(TENDERS);
        if (list == null || list.isNull()) {
            return allTenders();
        }
        if (!list.isArray() || list.isEmpty()) {
            return discarded(instituteId, "not a list of modes");
        }
        EnumSet<TenderMode> on = EnumSet.noneOf(TenderMode.class);
        for (JsonNode item : list) {
            TenderMode mode = item != null && item.isTextual() ? TenderMode.of(item.asText()) : null;
            if (mode == null || !TenderMode.STAFF_RECEIVED.contains(mode)) {
                return discarded(instituteId, "an entry is not a counter payment mode");
            }
            on.add(mode);
        }
        on.add(TenderMode.CASH);
        return new Tenders(Collections.unmodifiableSet(on), true);
    }

    /** Every mode on (fail-safe, today's behaviour), with a WARN so a broken stored list is seen. */
    private static Tenders discarded(String instituteId, String why) {
        log.warn("The stored counter payment modes of institute {} are discarded ({}); every mode is on",
                instituteId, why);
        return allTenders();
    }

    /** A sent tender list: counter modes only, CASH among them; duplicates merged. */
    static Set<TenderMode> tenders(List<String> sent) {
        EnumSet<TenderMode> on = EnumSet.noneOf(TenderMode.class);
        for (String value : sent) {
            TenderMode mode = TenderMode.of(value);
            if (mode == null || !TenderMode.STAFF_RECEIVED.contains(mode)) {
                throw new InvalidRequestException("VALIDATION: tenders holds CASH, UPI, CARD, BANK_TRANSFER or "
                        + "CHEQUE");
            }
            on.add(mode);
        }
        if (!on.contains(TenderMode.CASH)) {
            throw new InvalidRequestException("VALIDATION: CASH stays on at the counter (refunds and the cash "
                    + "float use it)");
        }
        return on;
    }

    private static PosDtos.SettingsView view(Limits limits, Tenders tenders, String version) {
        return new PosDtos.SettingsView(limits.cashierDiscountPercent(), limits.cashRefundLimit(),
                limits.cashVarianceLimit(), limits.configured(), tenders.names(), tenders.configured(), version);
    }

    private static Map<String, Object> tenderAudit(Tenders tenders) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("tenders", tenders.names());
        view.put("configured", tenders.configured());
        return view;
    }

    /** The three keys of a stored {@code limits} object; a missing or unreadable key takes its default. */
    static Limits parse(JsonNode limits) {
        BigDecimal percent = read(limits, DISCOUNT);
        BigDecimal refund = read(limits, REFUND);
        BigDecimal variance = read(limits, VARIANCE);
        boolean configured = percent != null || refund != null || variance != null;
        if (percent == null || percent.signum() < 0 || percent.compareTo(HUNDRED) > 0) {
            percent = DEFAULT_DISCOUNT_PERCENT;
        }
        if (refund == null || refund.signum() < 0) {
            refund = ZERO;
        }
        if (variance == null || variance.signum() < 0) {
            variance = ZERO;
        }
        return new Limits(percent.setScale(2, RoundingMode.HALF_UP), refund.setScale(2, RoundingMode.HALF_UP),
                variance.setScale(2, RoundingMode.HALF_UP), configured);
    }

    private static BigDecimal read(JsonNode limits, String key) {
        JsonNode node = limits == null ? null : limits.get(key);
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            if (node.isNumber()) {
                return node.decimalValue();
            }
            if (node.isTextual() && !node.asText().isBlank()) {
                return new BigDecimal(node.asText().trim());
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return null;
    }

    private static BigDecimal percent(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.compareTo(HUNDRED) > 0
                || value.stripTrailingZeros().scale() > 2) {
            throw new InvalidRequestException("VALIDATION: cashier_discount_percent is 0 to 100 with at most two "
                    + "decimals");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal amount(BigDecimal value, String field) {
        if (value == null || value.signum() < 0 || value.compareTo(MAX_AMOUNT) > 0
                || value.stripTrailingZeros().scale() > 2) {
            throw new InvalidRequestException("VALIDATION: " + field + " is an amount from 0 to 9999999.99");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static Map<String, Object> auditView(Limits limits) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("cashier_discount_percent", limits.cashierDiscountPercent().toPlainString());
        view.put("cash_refund_limit", limits.cashRefundLimit().toPlainString());
        view.put("cash_variance_limit", limits.cashVarianceLimit().toPlainString());
        return view;
    }

    /** A copy of the stored {key, name, data} entry of {@code COMMERCE_SETTING}, or a new one. */
    static ObjectNode currentEntry(String settingJson) {
        JsonNode existing = null;
        if (settingJson != null && !settingJson.isBlank()) {
            try {
                JsonNode root = MAPPER.readTree(settingJson);
                existing = root == null || root.get("setting") == null ? null : root.get("setting").get(KEY);
            } catch (Exception e) {
                throw new VacademyException("Institute settings are not valid JSON; refusing to overwrite them.");
            }
        }
        if (existing instanceof ObjectNode o) {
            return o.deepCopy();
        }
        ObjectNode entry = MAPPER.createObjectNode();
        entry.put("key", KEY);
        entry.put("name", "Commerce Settings");
        entry.putObject("data");
        return entry;
    }
}
