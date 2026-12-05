package vacademy.io.admin_core_service.features.commerce.storefront.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.commerce.order.checkout.BuyerIdentity;
import vacademy.io.admin_core_service.features.commerce.stock.service.CommerceStockSettings;
import vacademy.io.admin_core_service.features.commerce.storefront.model.StorefrontSettings;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import org.springframework.beans.factory.annotation.Autowired;
import vacademy.io.admin_core_service.features.commerce.audit.CommerceAuditService;
import vacademy.io.admin_core_service.features.commerce.order.cod.CommerceCodAvailability;
import vacademy.io.admin_core_service.features.commerce.returns.policy.CommerceReturnPolicy;
import vacademy.io.admin_core_service.features.commerce.returns.policy.CommerceReturnSettings;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The checkout keys of {@code COMMERCE_SETTING} for staff: buyer identity, the hourly OTP cap,
 * the cash-on-delivery limits (with the blocked pincodes and the staff-confirmation window) and
 * the order-desk keys ({@code orders.refundShippingOnRto}) and the return policy ({@code returns}). The generic institute-settings
 * route writes {@code COMMERCE_SETTING} for super admins only, so these keys have their writer
 * here.
 *
 * <p>A write is read-modify-write under a row lock on the institute, on the stored JSON: only
 * the keys named here change, every other key of the setting (hold time, base language,
 * limits, bot check, ...) and every other setting of the institute stays as
 * stored. A value staff typed that is not allowed is refused (400), never replaced by a
 * default.
 *
 * <p>The settings screens also get the delivery promise ({@code dispatchPromise}) and the
 * checkout hold ({@code holdMinutes}), whether the deployment allows COD at all
 * ({@code cod.platform_enabled}, read only) and a {@code version} ({@link SettingsVersion} of the
 * keys this writer owns). A PUT that sends a version that no longer matches is refused with 409
 * {@code SETTINGS_CHANGED} and writes nothing. Every save that changes something writes one
 * {@code commerce_audit} row per changed section with its value before and after; a save that
 * changes nothing writes nothing.
 */
@Service
public class CommerceCheckoutSettingsService {

    /** The highest COD order value the platform allows until its owner raises it. */
    public static final BigDecimal COD_MAX_CEILING = new BigDecimal("5000.00");
    /** The most pincodes one shop may block for cash on delivery. */
    public static final int MAX_BLOCKED_PINCODES = 500;
    private static final java.util.regex.Pattern PINCODE = java.util.regex.Pattern.compile("^[1-9][0-9]{5}$");
    static final String KEY = CommerceStockSettings.SETTING_KEY;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The longest delivery promise per language. */
    public static final int MAX_DISPATCH_PROMISE_LENGTH = 120;
    /** The checkout hold staff may set, in minutes (the reader accepts 1..1440 for older values). */
    /** The top-level keys a PUT may carry. */
    static final Set<String> BODY_KEYS = Set.of("buyer_identity", "otp_institute_hourly_cap", "cod", "orders",
            "returns", "dispatch_promise", "hold_minutes", SettingsVersion.FIELD);
    public static final int MIN_HOLD_MINUTES = 5;
    public static final int MAX_HOLD_MINUTES = 60;
    /** The most the stock reader accepts; a stored value above it reads as the default. */
    private static final int MAX_READ_HOLD_MINUTES = 24 * 60;

    static final String STORED_DISPATCH_PROMISE = "dispatchPromise";
    static final String STORED_HOLD_MINUTES = "holdMinutes";

    /** Audit kinds, one per section of the setting this writer owns. */
    public static final String AUDIT_COD = "COD_SETTINGS_CHANGED";
    public static final String AUDIT_RETURNS = "RETURN_POLICY_CHANGED";
    public static final String AUDIT_ORDER_DESK = "ORDER_DESK_SETTINGS_CHANGED";
    public static final String AUDIT_CHECKOUT = "CHECKOUT_SETTINGS_CHANGED";
    static final String AUDIT_REFERENCE_TYPE = "COMMERCE_SETTING";

    /** Stored keys per audit kind, in the order the rows are written. */
    static final Map<String, List<String>> AUDIT_SECTIONS;

    static {
        Map<String, List<String>> sections = new LinkedHashMap<>();
        sections.put(AUDIT_CHECKOUT, List.of("buyerIdentity", "otp", STORED_HOLD_MINUTES, STORED_DISPATCH_PROMISE));
        sections.put(AUDIT_COD, List.of("cod"));
        sections.put(AUDIT_ORDER_DESK, List.of("orders"));
        sections.put(AUDIT_RETURNS, List.of(CommerceReturnSettings.KEY));
        AUDIT_SECTIONS = java.util.Collections.unmodifiableMap(sections);
    }

    /** The stored keys the {@code version} covers: every key this writer owns. */
    static final List<String> VERSION_KEYS = AUDIT_SECTIONS.values().stream().flatMap(List::stream).toList();

    private final InstituteRepository instituteRepository;
    private final InstituteSettingWriter settingWriter;
    private final CommerceStorefrontSettings storefrontSettings;

    @PersistenceContext
    private EntityManager entityManager;

    public CommerceCheckoutSettingsService(InstituteRepository instituteRepository,
                                           InstituteSettingWriter settingWriter,
                                           CommerceStorefrontSettings storefrontSettings) {
        this.instituteRepository = instituteRepository;
        this.settingWriter = settingWriter;
        this.storefrontSettings = storefrontSettings;
    }

    /** The return policy reader (WP-32); absent in tests built by hand, then the defaults are shown. */
    private CommerceReturnSettings returnSettings;

    @Autowired(required = false)
    public void setReturnSettings(CommerceReturnSettings returnSettings) {
        this.returnSettings = returnSettings;
    }

    /** The audit writer; always present in the application, absent only in tests built by hand. */
    private CommerceAuditService auditService;

    @Autowired(required = false)
    public void setAuditService(CommerceAuditService auditService) {
        this.auditService = auditService;
    }

    /** The deployment COD switch; absent in tests built by hand, then the switch reads as off. */
    private CommerceCodAvailability codAvailability = CommerceCodAvailability.off();

    @Autowired(required = false)
    public void setCodAvailability(CommerceCodAvailability codAvailability) {
        this.codAvailability = codAvailability == null ? CommerceCodAvailability.off() : codAvailability;
    }

    /** The values in force (defaults where the setting has none), with the {@code version} to send back. */
    public Map<String, Object> get(String instituteId) {
        StorefrontSettings settings = storefrontSettings.read(instituteId);
        Map<String, Object> answer = view(settings);
        answer.put("returns", CommerceReturnPolicy.view(returnSettings == null ? CommerceReturnPolicy.defaults()
                : returnSettings.read(instituteId)));
        addScreenKeys(answer, storedData(instituteId), settings);
        return answer;
    }

    /** The stored {@code data} of the setting, or an empty object (no institute, no setting, unreadable). */
    private JsonNode storedData(String instituteId) {
        try {
            String settingJson = instituteRepository.findById(instituteId).map(Institute::getSetting).orElse(null);
            JsonNode data = currentEntry(settingJson).get("data");
            return data == null ? MAPPER.createObjectNode() : data;
        } catch (RuntimeException e) {
            return MAPPER.createObjectNode();
        }
    }

    /** Adds the keys the settings screens read beside {@link #view}: version, COD switch, promise, hold. */
    private void addScreenKeys(Map<String, Object> answer, JsonNode data, StorefrontSettings settings) {
        Object cod = answer.get("cod");
        if (cod instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> codView = (Map<String, Object>) map;
            codView.put("platform_enabled", codAvailability.placementEnabled());
        }
        Map<String, Object> promise = new LinkedHashMap<>();
        Map<String, String> stored = settings == null || settings.dispatchPromise() == null ? Map.of()
                : settings.dispatchPromise();
        promise.put("hi", stored.get("hi"));
        promise.put("en", stored.get("en"));
        answer.put("dispatch_promise", promise);
        answer.put("hold_minutes", holdMinutes(data));
        answer.put(SettingsVersion.FIELD, SettingsVersion.of(data, VERSION_KEYS));
    }

    /** {@code holdMinutes} as the stock code reads it: 1..1440, else 15. */
    static int holdMinutes(JsonNode data) {
        JsonNode node = data == null ? null : data.get(STORED_HOLD_MINUTES);
        if (node != null && node.isNumber()) {
            int minutes = node.intValue();
            if (minutes >= 1 && minutes <= MAX_READ_HOLD_MINUTES) {
                return minutes;
            }
        }
        return CommerceStockSettings.DEFAULT_HOLD_MINUTES;
    }

    /**
     * Writes the keys present in {@code body}; a key left out keeps its stored value.
     *
     * @throws InvalidRequestException for an unknown mode or a number out of range
     */
    @Transactional
    public Map<String, Object> update(String instituteId, String userId, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidRequestException("invalid_request: the body is a JSON object");
        }
        // A misspelt key would otherwise be a silent no-op (as the storefront and print writers, refuse it).
        for (Iterator<String> names = body.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!BODY_KEYS.contains(name)) {
                throw new InvalidRequestException("invalid_request: unknown field " + name);
            }
        }
        Institute institute = instituteRepository.findByIdForUpdate(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        if (entityManager != null) {
            // A copy loaded earlier in this request is not refreshed by the locking query.
            entityManager.refresh(institute);
        }
        ObjectNode entry = currentEntry(institute.getSetting());
        JsonNode existingData = entry.get("data");
        ObjectNode data = existingData instanceof ObjectNode o ? o : entry.putObject("data");
        StorefrontSettings current = StorefrontSettings.parse(data);
        JsonNode before = normalized(data);
        SettingsVersion.check(body, SettingsVersion.of(before, VERSION_KEYS));

        if (body.has("buyer_identity")) {
            BuyerIdentity mode = BuyerIdentity.strict(body.path("buyer_identity").isTextual()
                    ? body.path("buyer_identity").asText() : null);
            if (mode == null) {
                throw new InvalidRequestException("invalid_request: buyer_identity is PHONE_OTP, EMAIL or EITHER");
            }
            data.put("buyerIdentity", mode.name());
        }
        if (body.has("otp_institute_hourly_cap")) {
            int cap = wholeNumber(body.path("otp_institute_hourly_cap"), "otp_institute_hourly_cap",
                    StorefrontSettings.MIN_OTP_INSTITUTE_HOURLY_CAP, StorefrontSettings.MAX_OTP_INSTITUTE_HOURLY_CAP);
            JsonNode otp = data.get("otp");
            ObjectNode otpNode = otp instanceof ObjectNode o ? o : data.putObject("otp");
            otpNode.put("instituteHourlyCap", cap);
        }
        JsonNode cod = body.get("cod");
        if (cod != null && !cod.isNull()) {
            if (!cod.isObject()) {
                throw new InvalidRequestException("invalid_request: cod is a JSON object");
            }
            JsonNode stored = data.get("cod");
            ObjectNode codNode = stored instanceof ObjectNode o ? o : data.putObject("cod");
            boolean enabled = current.cod().enabled();
            if (cod.has("enabled")) {
                if (!cod.path("enabled").isBoolean()) {
                    throw new InvalidRequestException("invalid_request: cod.enabled is true or false");
                }
                enabled = cod.path("enabled").asBoolean();
            }
            BigDecimal max = cod.has("max_order_value") ? money(cod.path("max_order_value"), "cod.max_order_value")
                    : current.cod().maxOrderValue();
            BigDecimal confirm = cod.has("staff_confirm_threshold")
                    ? money(cod.path("staff_confirm_threshold"), "cod.staff_confirm_threshold")
                    : current.cod().staffConfirmThreshold();
            if (max.compareTo(COD_MAX_CEILING) > 0) {
                throw new InvalidRequestException("invalid_request: cod.max_order_value is at most "
                        + COD_MAX_CEILING.toPlainString());
            }
            if (confirm.compareTo(max) > 0) {
                throw new InvalidRequestException(
                        "invalid_request: cod.staff_confirm_threshold is at most cod.max_order_value");
            }
            codNode.put("enabled", enabled);
            codNode.put("maxOrderValue", max);
            codNode.put("staffConfirmThreshold", confirm);
            if (cod.has("max_open_orders_per_phone")) {
                codNode.put("maxOpenOrdersPerPhone", wholeNumber(cod.path("max_open_orders_per_phone"),
                        "cod.max_open_orders_per_phone", 1, StorefrontSettings.MAX_COD_MAX_OPEN_ORDERS_PER_PHONE));
            }
            if (cod.has("max_refusals")) {
                codNode.put("maxRefusals", wholeNumber(cod.path("max_refusals"), "cod.max_refusals", 0,
                        StorefrontSettings.MAX_COD_MAX_REFUSALS));
            }
            if (cod.has("confirm_within_hours")) {
                codNode.put("confirmWithinHours", wholeNumber(cod.path("confirm_within_hours"),
                        "cod.confirm_within_hours", StorefrontSettings.MIN_COD_CONFIRM_WITHIN_HOURS,
                        StorefrontSettings.MAX_COD_CONFIRM_WITHIN_HOURS));
            }
            if (cod.has("blocked_pincodes")) {
                // The list sent replaces the stored one.
                codNode.set("blockedPincodes", pincodes(cod.path("blocked_pincodes")));
            }
        }
        JsonNode orders = body.get("orders");
        if (orders != null && !orders.isNull()) {
            if (!orders.isObject()) {
                throw new InvalidRequestException("invalid_request: orders is a JSON object");
            }
            if (orders.has("refund_shipping_on_rto")) {
                if (!orders.path("refund_shipping_on_rto").isBoolean()) {
                    throw new InvalidRequestException("invalid_request: orders.refund_shipping_on_rto is true or false");
                }
                JsonNode stored = data.get("orders");
                ObjectNode ordersNode = stored instanceof ObjectNode o ? o : data.putObject("orders");
                ordersNode.put("refundShippingOnRto", orders.path("refund_shipping_on_rto").asBoolean());
            }
        }
        JsonNode returns = body.get("returns");
        CommerceReturnPolicy.Settings returnPolicy = CommerceReturnPolicy.parse(data.get(CommerceReturnSettings.KEY));
        if (returns != null && !returns.isNull()) {
            returnPolicy = CommerceReturnPolicy.fromBody(returns, returnPolicy);
            data.set(CommerceReturnSettings.KEY, CommerceReturnPolicy.toStored(returnPolicy));
        }
        if (body.has("dispatch_promise")) {
            JsonNode promise = dispatchPromise(body.get("dispatch_promise"));
            if (promise == null) {
                data.remove(STORED_DISPATCH_PROMISE);
            } else {
                data.set(STORED_DISPATCH_PROMISE, promise);
            }
        }
        if (body.has("hold_minutes")) {
            data.put(STORED_HOLD_MINUTES, wholeNumber(body.path("hold_minutes"), "hold_minutes",
                    MIN_HOLD_MINUTES, MAX_HOLD_MINUTES));
        }
        JsonNode after = normalized(data);
        if (!after.equals(before)) {
            settingWriter.putSettingKey(institute, KEY, entry, InstituteSettingWriter.Actor.tenant(userId));
            audit(instituteId, userId, before, after);
        }
        StorefrontSettings written = StorefrontSettings.parse(after);
        Map<String, Object> answer = view(written);
        answer.put("returns", CommerceReturnPolicy.view(returnPolicy));
        addScreenKeys(answer, after, written);
        return answer;
    }

    /** One audit row per section whose stored value changed, with the section before and after. */
    private void audit(String instituteId, String userId, JsonNode before, JsonNode after) {
        if (auditService == null) {
            return;
        }
        for (Map.Entry<String, List<String>> section : AUDIT_SECTIONS.entrySet()) {
            ObjectNode was = section(before, section.getValue());
            ObjectNode now = section(after, section.getValue());
            if (!was.equals(now)) {
                auditService.record(instituteId, userId, null, section.getKey(), AUDIT_REFERENCE_TYPE, KEY,
                        was.toString(), now.toString(), null);
            }
        }
    }

    /** The named keys of {@code data} (a key not stored is left out). */
    private static ObjectNode section(JsonNode data, List<String> keys) {
        ObjectNode out = MAPPER.createObjectNode();
        for (String key : keys) {
            JsonNode value = data == null ? null : data.get(key);
            if (value != null && !value.isNull()) {
                out.set(key, value.deepCopy());
            }
        }
        return out;
    }

    /**
     * The value as it reads back once stored: serialised and parsed again, so a 4000.00 just
     * written equals the 4000.0 read later (versions and "nothing changed" compare like for like).
     */
    private static JsonNode normalized(JsonNode node) {
        try {
            return MAPPER.readTree(MAPPER.writeValueAsString(node));
        } catch (Exception e) {
            throw new VacademyException("Commerce settings could not be serialised");
        }
    }

    /**
     * {@code dispatch_promise}: null clears it; else an object with the keys {@code hi} and
     * {@code en} (each text of at most {@value #MAX_DISPATCH_PROMISE_LENGTH} characters after
     * trimming, or null). Blank values are left out; nothing left reads as cleared (null).
     */
    static ObjectNode dispatchPromise(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw new InvalidRequestException("invalid_request: dispatch_promise is a JSON object with hi and en");
        }
        ObjectNode out = MAPPER.createObjectNode();
        java.util.Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (!"hi".equals(field.getKey()) && !"en".equals(field.getKey())) {
                throw new InvalidRequestException("invalid_request: dispatch_promise has the keys hi and en");
            }
            JsonNode value = field.getValue();
            if (value == null || value.isNull()) {
                continue;
            }
            if (!value.isTextual()) {
                throw new InvalidRequestException("invalid_request: dispatch_promise values are text");
            }
            String text = value.asText().trim();
            if (text.length() > MAX_DISPATCH_PROMISE_LENGTH) {
                throw new InvalidRequestException("invalid_request: dispatch_promise." + field.getKey()
                        + " is at most " + MAX_DISPATCH_PROMISE_LENGTH + " characters");
            }
            if (!text.isEmpty()) {
                out.put(field.getKey(), text);
            }
        }
        // Stored in a fixed order: hi, then en.
        ObjectNode ordered = MAPPER.createObjectNode();
        if (out.has("hi")) {
            ordered.set("hi", out.get("hi"));
        }
        if (out.has("en")) {
            ordered.set("en", out.get("en"));
        }
        return ordered.isEmpty() ? null : ordered;
    }

    /** The key of the buyer-message values in {@code COMMERCE_SETTING}. */
    static final String NOTIFICATIONS = "notifications";

    /**
     * Writes {@code COMMERCE_SETTING.notifications} (the shop-wide values of the buyer messages)
     * the way {@link #update} writes its keys: read-modify-write under the institute row lock, every
     * other key of the setting kept as stored. The caller has checked the values.
     *
     * @param patch the stored names: {@code linkBaseUrl} (text or null), {@code linkDays} (whole
     *              number or null), {@code shopName} ({@code {"hi": text|null, "en": text|null}});
     *              a key left out keeps its value, null removes it (its default applies)
     * @return the {@code notifications} object as written
     */
    @Transactional
    public JsonNode updateNotifications(String instituteId, String userId, JsonNode patch) {
        if (patch == null || !patch.isObject()) {
            throw new InvalidRequestException("invalid_request: the body is a JSON object");
        }
        Institute institute = instituteRepository.findByIdForUpdate(instituteId)
                .orElseThrow(() -> new VacademyException("Institute not found"));
        if (entityManager != null) {
            entityManager.refresh(institute);
        }
        ObjectNode entry = currentEntry(institute.getSetting());
        JsonNode existingData = entry.get("data");
        ObjectNode data = existingData instanceof ObjectNode o ? o : entry.putObject("data");
        JsonNode stored = data.get(NOTIFICATIONS);
        ObjectNode notifications = stored instanceof ObjectNode o ? o : data.putObject(NOTIFICATIONS);
        java.util.Iterator<Map.Entry<String, JsonNode>> fields = patch.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode value = field.getValue();
            switch (field.getKey()) {
                case "linkBaseUrl" -> {
                    if (value == null || value.isNull()) {
                        notifications.remove("linkBaseUrl");
                    } else if (value.isTextual()) {
                        notifications.put("linkBaseUrl", value.asText());
                    } else {
                        throw new InvalidRequestException("invalid_request: link_base_url is text");
                    }
                }
                case "linkDays" -> {
                    if (value == null || value.isNull()) {
                        notifications.remove("linkDays");
                    } else if (value.isIntegralNumber()) {
                        notifications.put("linkDays", value.asInt());
                    } else {
                        throw new InvalidRequestException("invalid_request: link_days is a whole number");
                    }
                }
                case "shopName" -> {
                    if (value == null || !value.isObject()) {
                        throw new InvalidRequestException("invalid_request: shop_name is a JSON object");
                    }
                    JsonNode names = notifications.get("shopName");
                    ObjectNode namesNode = names instanceof ObjectNode o ? o : notifications.putObject("shopName");
                    java.util.Iterator<Map.Entry<String, JsonNode>> locales = value.fields();
                    while (locales.hasNext()) {
                        Map.Entry<String, JsonNode> locale = locales.next();
                        if (!"hi".equals(locale.getKey()) && !"en".equals(locale.getKey())) {
                            throw new InvalidRequestException("invalid_request: shop_name has the keys hi and en");
                        }
                        JsonNode name = locale.getValue();
                        if (name == null || name.isNull()) {
                            namesNode.putNull(locale.getKey());
                        } else if (name.isTextual()) {
                            namesNode.put(locale.getKey(), name.asText());
                        } else {
                            throw new InvalidRequestException("invalid_request: shop_name values are text");
                        }
                    }
                }
                default -> throw new InvalidRequestException("invalid_request: unknown notifications key");
            }
        }
        settingWriter.putSettingKey(institute, KEY, entry, InstituteSettingWriter.Actor.tenant(userId));
        return notifications.deepCopy();
    }

    static Map<String, Object> view(StorefrontSettings settings) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("buyer_identity", (settings.buyerIdentity() == null ? BuyerIdentity.DEFAULT
                : settings.buyerIdentity()).name());
        answer.put("otp_institute_hourly_cap", settings.otpInstituteHourlyCap());
        Map<String, Object> cod = new LinkedHashMap<>();
        cod.put("enabled", settings.cod().enabled());
        cod.put("max_order_value", settings.cod().maxOrderValue());
        cod.put("staff_confirm_threshold", settings.cod().staffConfirmThreshold());
        cod.put("max_open_orders_per_phone", settings.cod().maxOpenOrdersPerPhone());
        cod.put("max_refusals", settings.cod().maxRefusals());
        cod.put("confirm_within_hours", settings.cod().confirmWithinHours());
        cod.put("blocked_pincodes", settings.cod().blockedPincodes().stream().sorted().toList());
        answer.put("cod", cod);
        Map<String, Object> orders = new LinkedHashMap<>();
        orders.put("refund_shipping_on_rto", settings.refundShippingOnRto());
        answer.put("orders", orders);
        return answer;
    }

    /** A copy of the stored {key, name, data} entry, or a new one. */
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

    /** A list of distinct six-digit pincodes (at most {@link #MAX_BLOCKED_PINCODES}), sorted. */
    static com.fasterxml.jackson.databind.node.ArrayNode pincodes(JsonNode node) {
        if (node == null || !node.isArray() || node.size() > MAX_BLOCKED_PINCODES) {
            throw new InvalidRequestException("invalid_request: cod.blocked_pincodes is a list of at most "
                    + MAX_BLOCKED_PINCODES + " six-digit pincodes");
        }
        java.util.TreeSet<String> pins = new java.util.TreeSet<>();
        for (JsonNode pin : node) {
            String value = pin == null || !pin.isTextual() ? null : pin.asText().trim();
            if (value == null || !PINCODE.matcher(value).matches()) {
                throw new InvalidRequestException("invalid_request: cod.blocked_pincodes holds six-digit pincodes "
                        + "as text, not starting with 0");
            }
            pins.add(value);
        }
        com.fasterxml.jackson.databind.node.ArrayNode out = MAPPER.createArrayNode();
        pins.forEach(out::add);
        return out;
    }

    private static int wholeNumber(JsonNode node, String field, int min, int max) {
        if (node == null || !node.isIntegralNumber() || node.asLong() < min || node.asLong() > max) {
            throw new InvalidRequestException("invalid_request: " + field + " is a whole number from " + min
                    + " to " + max);
        }
        return node.asInt();
    }

    private static BigDecimal money(JsonNode node, String field) {
        if (node == null || !node.isNumber() || node.decimalValue().signum() <= 0
                || node.decimalValue().stripTrailingZeros().scale() > 2) {
            throw new InvalidRequestException("invalid_request: " + field + " is an amount above zero");
        }
        return node.decimalValue().setScale(2, RoundingMode.UNNECESSARY);
    }
}
