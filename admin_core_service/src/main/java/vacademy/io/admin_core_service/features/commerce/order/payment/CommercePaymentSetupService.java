package vacademy.io.admin_core_service.features.commerce.order.payment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.commerce.order.cod.CommerceCodAvailability;
import vacademy.io.admin_core_service.features.commerce.order.enums.TenderMode;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosSettingsService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.security.CommerceRole;
import vacademy.io.admin_core_service.features.commerce.stock.service.CommerceStockSettings;
import vacademy.io.admin_core_service.features.commerce.storefront.model.StorefrontSettings;
import vacademy.io.admin_core_service.features.common.enums.StatusEnum;
import vacademy.io.admin_core_service.features.institute.entity.InstitutePaymentGatewayMapping;
import vacademy.io.admin_core_service.features.institute.repository.InstitutePaymentGatewayMappingRepository;
import vacademy.io.admin_core_service.features.institute.service.InstitutePaymentGatewayMappingService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code GET /payment-setup}: how a shop can be paid, as a status read for the Payments settings
 * card. Online payment reuses the institute's gateway mapping, whose keys the institute ADMIN
 * enters in the institute settings (Payment gateways); this service <b>never reads, keeps, logs
 * or returns a credential</b>. Of the mapping it uses only the row's status and, through
 * {@link InstitutePaymentGatewayMappingService#getPaymentGatewayOpenDetails}, the public key id,
 * of which only the last four characters and the live/test prefix leave this class.
 *
 * <p>Not read-only: it runs on the primary, so a status changed a moment ago is seen.
 */
@Slf4j
@Service
public class CommercePaymentSetupService {

    /** The gateway vendor commerce checks out through (the same value the checkout adapter reads). */
    public static final String VENDOR = "RAZORPAY";
    static final Set<CommerceRole> ORDERS_READERS = Set.of(CommerceRole.STORE_MANAGER, CommerceRole.ACCOUNTANT);
    static final Set<CommerceRole> POS_READERS = Set.of(CommerceRole.STORE_MANAGER);
    static final String LIVE_PREFIX = "rzp_live_";
    static final String TEST_PREFIX = "rzp_test_";
    /** A key id shorter than this gets no hint (its last four would be most of it). */
    private static final int MIN_KEY_LENGTH_FOR_HINT = 8;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public enum GatewayStatus { ACTIVE, INACTIVE, NOT_SET }

    public enum KeyMode { LIVE, TEST, UNKNOWN }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Online(String vendor, GatewayStatus status, String keyHint, KeyMode mode) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Cod(boolean enabled, boolean platformEnabled, BigDecimal maxOrderValue,
                      BigDecimal staffConfirmThreshold) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Pos(List<String> tendersAll, List<String> tendersOn, boolean tendersConfigured) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PaymentSetup(Online online, Cod cod, Pos pos, boolean accountsOn) {
    }

    private final CommerceAccessGuard guard;
    private final InstitutePaymentGatewayMappingRepository mappingRepository;
    private final InstitutePaymentGatewayMappingService mappingService;
    private final InstituteSettingService instituteSettingService;
    private final CommerceCodAvailability codAvailability;
    private final PosSettingsService posSettings;

    public CommercePaymentSetupService(CommerceAccessGuard guard,
                                       InstitutePaymentGatewayMappingRepository mappingRepository,
                                       InstitutePaymentGatewayMappingService mappingService,
                                       InstituteSettingService instituteSettingService,
                                       CommerceCodAvailability codAvailability, PosSettingsService posSettings) {
        this.guard = guard;
        this.mappingRepository = mappingRepository;
        this.mappingService = mappingService;
        this.instituteSettingService = instituteSettingService;
        this.codAvailability = codAvailability;
        this.posSettings = posSettings;
    }

    /** Store manager or accountant with the orders module, or store manager with the counter module. */
    @Transactional
    public PaymentSetup get(CustomUserDetails user, String instituteId) {
        guard.requireEither(user, instituteId, CommerceFeature.ORDERS, ORDERS_READERS, CommerceFeature.POS,
                POS_READERS);
        PosSettingsService.Tenders tenders = posSettings.tenders(instituteId);
        return new PaymentSetup(online(instituteId), cod(instituteId),
                new Pos(TenderModes.ALL, tenders.names(), tenders.configured()),
                guard.featureOn(instituteId, CommerceFeature.ACCOUNTS));
    }

    /** The gateway row's status and the public key hint; nothing else of the row is looked at. */
    Online online(String instituteId) {
        List<InstitutePaymentGatewayMapping> rows = mappingRepository.findAllByInstituteIdAndStatusIn(instituteId,
                List.of(StatusEnum.ACTIVE.name(), StatusEnum.INACTIVE.name()));
        boolean active = false;
        boolean inactive = false;
        for (InstitutePaymentGatewayMapping row : rows == null ? List.<InstitutePaymentGatewayMapping>of() : rows) {
            if (row == null || row.getVendor() == null || !VENDOR.equalsIgnoreCase(row.getVendor().trim())) {
                continue;
            }
            if (StatusEnum.ACTIVE.name().equals(row.getStatus())) {
                active = true;
            } else {
                inactive = true;
            }
        }
        if (!active) {
            return new Online(VENDOR, inactive ? GatewayStatus.INACTIVE : GatewayStatus.NOT_SET, null, KeyMode.UNKNOWN);
        }
        String keyId = publicKeyId(instituteId);
        return new Online(VENDOR, GatewayStatus.ACTIVE, keyHint(keyId), mode(keyId));
    }

    /** The public key id of the active mapping, or null; a failure is logged by its type only. */
    private String publicKeyId(String instituteId) {
        try {
            Map<String, Object> open = mappingService.getPaymentGatewayOpenDetails(instituteId, VENDOR);
            Object keyId = open == null ? null : open.get("keyId");
            return keyId instanceof String s && !s.isBlank() ? s.trim() : null;
        } catch (RuntimeException e) {
            log.warn("Could not read the public key id of the payment gateway of institute {} ({})", instituteId,
                    e.getClass().getSimpleName());
            return null;
        }
    }

    /** "…" + the last four characters of the public key id; null when there is none or it is too short. */
    static String keyHint(String keyId) {
        if (keyId == null || keyId.length() < MIN_KEY_LENGTH_FOR_HINT) {
            return null;
        }
        return "…" + keyId.substring(keyId.length() - 4);
    }

    /** LIVE or TEST from the key id's prefix; UNKNOWN otherwise. */
    static KeyMode mode(String keyId) {
        if (keyId == null) {
            return KeyMode.UNKNOWN;
        }
        if (keyId.startsWith(LIVE_PREFIX)) {
            return KeyMode.LIVE;
        }
        if (keyId.startsWith(TEST_PREFIX)) {
            return KeyMode.TEST;
        }
        return KeyMode.UNKNOWN;
    }

    /** The shop's COD summary; the stored values or their defaults, COD off when unreadable. */
    private Cod cod(String instituteId) {
        StorefrontSettings settings;
        try {
            Object data = instituteSettingService.getSettingByInstituteIdAndKey(instituteId,
                    CommerceStockSettings.SETTING_KEY);
            JsonNode root = data == null ? null : MAPPER.valueToTree(data);
            settings = root == null || !root.isObject() ? StorefrontSettings.defaults()
                    : StorefrontSettings.parse(root);
        } catch (RuntimeException e) {
            log.warn("Could not read the COD settings of institute {}; defaults shown: {}", instituteId,
                    e.getMessage());
            settings = StorefrontSettings.defaults();
        }
        StorefrontSettings.Cod cod = settings.cod();
        return new Cod(cod != null && cod.enabled(), codAvailability.placementEnabled(),
                cod == null ? StorefrontSettings.DEFAULT_COD_MAX_ORDER_VALUE : cod.maxOrderValue(),
                cod == null ? StorefrontSettings.DEFAULT_COD_STAFF_CONFIRM_THRESHOLD : cod.staffConfirmThreshold());
    }

    /** The counter modes in the order of {@link TenderMode}. */
    static final class TenderModes {
        static final List<String> ALL = Arrays.stream(TenderMode.values())
                .filter(TenderMode.STAFF_RECEIVED::contains).map(Enum::name).toList();

        private TenderModes() {
        }
    }
}
