package vacademy.io.admin_core_service.features.platform_billing.coupon;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Coupons for what the platform sells to institutes (platform_coupon, V793): looked up and priced
 * at checkout ({@link #price}), recorded against the payment it was used on ({@link #recordPending}),
 * and counted once that payment is paid ({@link #markRedeemed}). Super admins manage them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformCouponService {

    static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{2,39}$");
    static final Pattern PLAN_KEY = Pattern.compile("^[a-z0-9-]{1,30}$");

    private final JdbcTemplate jdbc;

    private static final String COLUMNS = "id, code, description, product_key, discount_type, discount_value, "
            + "applies_plans, applies_pages, applies_setup, plan_keys, min_order_inr, max_redemptions, "
            + "once_per_account, starts_at, ends_at, active";

    private static final RowMapper<PlatformCoupon> ROW = (rs, n) -> new PlatformCoupon(
            rs.getString("id"), rs.getString("code"), rs.getString("description"), rs.getString("product_key"),
            rs.getString("discount_type"), rs.getBigDecimal("discount_value"), rs.getBoolean("applies_plans"),
            rs.getBoolean("applies_pages"), rs.getBoolean("applies_setup"), splitKeys(rs.getString("plan_keys")),
            rs.getBigDecimal("min_order_inr"), (Integer) rs.getObject("max_redemptions"),
            rs.getBoolean("once_per_account"), rs.getTimestamp("starts_at").toInstant(),
            rs.getTimestamp("ends_at").toInstant(), rs.getBoolean("active"));

    // ── checkout ─────────────────────────────────────────────────────────

    public Optional<PlatformCoupon> find(String code) {
        String c = OrderPricing.normalize(code);
        if (c.isEmpty()) return Optional.empty();
        return jdbc.query("SELECT " + COLUMNS + " FROM platform_coupon WHERE upper(code) = ?", ROW, c)
                .stream().findFirst();
    }

    /** The lines priced with the code (blank = no code). Never throws for a bad code: the result says why. */
    public OrderPricing.Result price(String instituteId, String productKey, String planKey,
            List<OrderPricing.Line> lines, String code) {
        String c = OrderPricing.normalize(code);
        if (c.isEmpty()) {
            return OrderPricing.price(lines, null, false, productKey, planKey, 0, false, Instant.now());
        }
        PlatformCoupon coupon = find(c).orElse(null);
        long redeemed = coupon == null ? 0 : redeemedCount(coupon.id());
        boolean byThis = coupon != null && redeemedBy(coupon.id(), instituteId);
        return OrderPricing.price(lines, coupon, true, productKey, planKey, redeemed, byThis, Instant.now());
    }

    public long redeemedCount(String couponId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM platform_coupon_redemption WHERE coupon_id = ? "
                + "AND status = 'REDEEMED'", Long.class, couponId);
        return n == null ? 0 : n;
    }

    public boolean redeemedBy(String couponId, String instituteId) {
        Boolean b = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM platform_coupon_redemption WHERE coupon_id = ? "
                + "AND institute_id = ? AND status = 'REDEEMED')", Boolean.class, couponId, instituteId);
        return Boolean.TRUE.equals(b);
    }

    /**
     * The coupon is on this payment. For a plan, one row per charge: a new link for the same charge
     * moves the row to the new payment; any older pending use on another charge is voided.
     */
    public void recordPending(OrderPricing.Result priced, String instituteId, String platformPaymentId,
            String chargeId) {
        if (priced == null || priced.coupon() == null || priced.discountMinor() <= 0) return;
        try {
            if (chargeId != null) {
                int moved = jdbc.update("UPDATE platform_coupon_redemption SET platform_payment_id = ?, coupon_id = ?, "
                                + "discount_minor = ?, setup_discount_minor = ? WHERE charge_id = ? AND status = 'PENDING'",
                        platformPaymentId, priced.coupon().id(), priced.discountMinor(),
                        priced.discountOn(OrderPricing.Kind.SETUP), chargeId);
                if (moved > 0) return;
            }
            jdbc.update("INSERT INTO platform_coupon_redemption (id, coupon_id, institute_id, platform_payment_id, "
                            + "charge_id, discount_minor, setup_discount_minor) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    UUID.randomUUID().toString(), priced.coupon().id(), instituteId, platformPaymentId, chargeId,
                    priced.discountMinor(), priced.discountOn(OrderPricing.Kind.SETUP));
        } catch (Exception e) {
            // The payment link exists already; a missing usage row only means it is not counted.
            log.warn("[coupon] use of {} on {} not recorded: {}", priced.coupon().code(), platformPaymentId,
                    e.getMessage());
        }
    }

    /** The coupon pending on a plan charge, for a second link to the same charge. */
    public Optional<Pending> pendingForCharge(String chargeId) {
        if (chargeId == null) return Optional.empty();
        return jdbc.query("SELECT r.coupon_id, c.code, r.discount_minor, r.setup_discount_minor "
                        + "FROM platform_coupon_redemption r JOIN platform_coupon c ON c.id = r.coupon_id "
                        + "WHERE r.charge_id = ? AND r.status = 'PENDING' ORDER BY r.created_at DESC LIMIT 1",
                (rs, n) -> new Pending(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)), chargeId)
                .stream().findFirst();
    }

    public record Pending(String couponId, String code, long discountMinor, long setupDiscountMinor) {
    }

    /** A new link for the same plan charge: its pending coupon use moves to the new payment. */
    public void movePending(String chargeId, String platformPaymentId) {
        if (chargeId == null || platformPaymentId == null) return;
        try {
            jdbc.update("UPDATE platform_coupon_redemption SET platform_payment_id = ? WHERE charge_id = ? "
                    + "AND status = 'PENDING'", platformPaymentId, chargeId);
        } catch (Exception e) {
            log.warn("[coupon] pending use on charge {} not moved: {}", chargeId, e.getMessage());
        }
    }

    /** The payment was paid: its coupon use now counts. Idempotent; never throws. */
    public void markRedeemed(String platformPaymentId, String chargeId) {
        if (platformPaymentId == null) return;
        try {
            // Two statements, not "? IS NOT NULL": Postgres cannot type a null parameter there and the
            // whole update failed (every page purchase has no charge).
            if (chargeId == null) {
                jdbc.update("UPDATE platform_coupon_redemption SET status = 'REDEEMED', redeemed_at = now() "
                        + "WHERE status = 'PENDING' AND platform_payment_id = ?", platformPaymentId);
            } else {
                jdbc.update("UPDATE platform_coupon_redemption SET status = 'REDEEMED', redeemed_at = now(), "
                                + "platform_payment_id = ? WHERE status = 'PENDING' "
                                + "AND (platform_payment_id = ? OR charge_id = ?)",
                        platformPaymentId, platformPaymentId, chargeId);
            }
        } catch (Exception e) {
            log.warn("[coupon] redemption of payment {} not recorded: {}", platformPaymentId, e.getMessage());
        }
    }

    // ── super admin ──────────────────────────────────────────────────────

    public List<Map<String, Object>> list() {
        return jdbc.query("SELECT " + COLUMNS + ", created_by, created_at, updated_at, "
                + "(SELECT COUNT(*) FROM platform_coupon_redemption r WHERE r.coupon_id = c.id AND r.status = 'REDEEMED') "
                + "AS redeemed, (SELECT COALESCE(SUM(r.discount_minor), 0) FROM platform_coupon_redemption r "
                + "WHERE r.coupon_id = c.id AND r.status = 'REDEEMED') AS discount_given_minor "
                + "FROM platform_coupon c ORDER BY created_at DESC", (rs, n) -> {
                    PlatformCoupon c = ROW.mapRow(rs, n);
                    Map<String, Object> m = toMap(c);
                    m.put("redeemed", rs.getLong("redeemed"));
                    m.put("discount_given_inr", BigDecimal.valueOf(rs.getLong("discount_given_minor")).movePointLeft(2));
                    m.put("created_by", rs.getString("created_by"));
                    m.put("created_at", rs.getTimestamp("created_at").toInstant().toString());
                    m.put("updated_at", rs.getTimestamp("updated_at").toInstant().toString());
                    return m;
                });
    }

    public Map<String, Object> create(CouponInput in, String actor) {
        PlatformCoupon c = validate(in, null);
        if (find(c.code()).isPresent()) {
            throw new VacademyException(HttpStatus.CONFLICT, "A coupon with the code " + c.code() + " already exists");
        }
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO platform_coupon (" + COLUMNS + ", created_by, updated_by) VALUES "
                        + "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, c.code(), c.description(), c.productKey(), c.discountType(), c.discountValue(), c.appliesPlans(),
                c.appliesPages(), c.appliesSetup(), joinKeys(c.planKeys()), c.minOrderInr(), c.maxRedemptions(),
                c.oncePerAccount(), Timestamp.from(c.startsAt()), Timestamp.from(c.endsAt()), c.active(), actor, actor);
        log.info("[coupon] {} created {}", actor, c.code());
        return get(id);
    }

    public Map<String, Object> update(String id, CouponInput in, String actor) {
        PlatformCoupon current = byId(id);
        PlatformCoupon c = validate(in, current);
        if (!c.code().equalsIgnoreCase(current.code()) && find(c.code()).isPresent()) {
            throw new VacademyException(HttpStatus.CONFLICT, "A coupon with the code " + c.code() + " already exists");
        }
        jdbc.update("UPDATE platform_coupon SET code = ?, description = ?, product_key = ?, discount_type = ?, "
                        + "discount_value = ?, applies_plans = ?, applies_pages = ?, applies_setup = ?, plan_keys = ?, "
                        + "min_order_inr = ?, max_redemptions = ?, once_per_account = ?, starts_at = ?, ends_at = ?, "
                        + "active = ?, updated_by = ?, updated_at = now() WHERE id = ?",
                c.code(), c.description(), c.productKey(), c.discountType(), c.discountValue(), c.appliesPlans(),
                c.appliesPages(), c.appliesSetup(), joinKeys(c.planKeys()), c.minOrderInr(), c.maxRedemptions(),
                c.oncePerAccount(), Timestamp.from(c.startsAt()), Timestamp.from(c.endsAt()), c.active(), actor, id);
        log.info("[coupon] {} updated {}", actor, c.code());
        return get(id);
    }

    public Map<String, Object> get(String id) {
        return list().stream().filter(m -> id.equals(m.get("id"))).findFirst()
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "No such coupon"));
    }

    PlatformCoupon byId(String id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM platform_coupon WHERE id = ?", ROW, id).stream().findFirst()
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "No such coupon"));
    }

    /** What the dashboard sends; a field left out keeps the current value on an update. */
    public record CouponInput(String code, String description, String productKey, String discountType,
            BigDecimal discountValue, Boolean appliesPlans, Boolean appliesPages, Boolean appliesSetup,
            List<String> planKeys, BigDecimal minOrderInr, Integer maxRedemptions, Boolean oncePerAccount,
            Instant startsAt, Instant endsAt, Boolean active) {
    }

    static PlatformCoupon validate(CouponInput in, PlatformCoupon cur) {
        if (in == null) throw bad("Send the coupon");
        String code = in.code() != null ? OrderPricing.normalize(in.code()) : cur == null ? "" : cur.code();
        require(CODE.matcher(code).matches(), "Code: 3 to 40 letters, numbers, - or _");
        String type = in.discountType() != null ? in.discountType().trim().toUpperCase(Locale.ROOT)
                : cur == null ? null : cur.discountType();
        require(PlatformCoupon.PERCENT.equals(type) || PlatformCoupon.FLAT.equals(type), "Type must be PERCENT or FLAT");
        BigDecimal value = in.discountValue() != null ? in.discountValue() : cur == null ? null : cur.discountValue();
        require(value != null && value.signum() > 0, "Discount must be more than 0");
        require(!PlatformCoupon.PERCENT.equals(type) || value.compareTo(BigDecimal.valueOf(100)) <= 0,
                "A percent discount is at most 100");
        require(value.compareTo(BigDecimal.valueOf(100_000_000)) <= 0, "Discount is too large");
        boolean plans = pick(in.appliesPlans(), cur == null ? null : cur.appliesPlans(), true);
        boolean pages = pick(in.appliesPages(), cur == null ? null : cur.appliesPages(), false);
        boolean setup = pick(in.appliesSetup(), cur == null ? null : cur.appliesSetup(), false);
        require(plans || pages || setup, "Choose what the coupon applies to: plans, pages or the setup charge");
        List<String> keys = in.planKeys() != null ? cleanKeys(in.planKeys()) : cur == null ? null : cur.planKeys();
        BigDecimal min = in.minOrderInr() != null ? in.minOrderInr() : cur == null ? null : cur.minOrderInr();
        require(min == null || min.signum() >= 0, "Minimum order cannot be negative");
        Integer max = in.maxRedemptions() != null ? in.maxRedemptions() : cur == null ? null : cur.maxRedemptions();
        if (max != null && max == 0) max = null; // 0 = remove the cap (null means "keep" on an update)
        require(max == null || max >= 1, "Total uses must be at least 1, or empty for no cap");
        Instant starts = in.startsAt() != null ? in.startsAt() : cur == null ? null : cur.startsAt();
        Instant ends = in.endsAt() != null ? in.endsAt() : cur == null ? null : cur.endsAt();
        require(starts != null && ends != null, "Set the start and end time");
        require(ends.isAfter(starts), "The end time must be after the start time");
        String product = in.productKey() != null ? emptyToNull(in.productKey()) : cur == null ? null : cur.productKey();
        String description = in.description() != null ? emptyToNull(in.description())
                : cur == null ? null : cur.description();
        require(description == null || description.length() <= 255, "Description: at most 255 characters");
        return new PlatformCoupon(cur == null ? null : cur.id(), code, description,
                product == null ? null : product.toLowerCase(Locale.ROOT), type, value, plans, pages, setup,
                keys == null || keys.isEmpty() ? null : keys, min == null || min.signum() == 0 ? null : min,
                max, pick(in.oncePerAccount(), cur == null ? null : cur.oncePerAccount(), true), starts, ends,
                pick(in.active(), cur == null ? null : cur.active(), true));
    }

    static Map<String, Object> toMap(PlatformCoupon c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("code", c.code());
        m.put("description", c.description());
        m.put("product_key", c.productKey());
        m.put("discount_type", c.discountType());
        m.put("discount_value", c.discountValue());
        m.put("applies_plans", c.appliesPlans());
        m.put("applies_pages", c.appliesPages());
        m.put("applies_setup", c.appliesSetup());
        m.put("plan_keys", c.planKeys());
        m.put("min_order_inr", c.minOrderInr());
        m.put("max_redemptions", c.maxRedemptions());
        m.put("once_per_account", c.oncePerAccount());
        m.put("starts_at", c.startsAt().toString());
        m.put("ends_at", c.endsAt().toString());
        m.put("active", c.active());
        return m;
    }

    static List<String> splitKeys(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        return Arrays.stream(raw.split(",")).map(String::trim).filter(StringUtils::hasText).toList();
    }

    static String joinKeys(List<String> keys) {
        return keys == null || keys.isEmpty() ? null : String.join(",", keys);
    }

    static List<String> cleanKeys(List<String> keys) {
        List<String> out = new ArrayList<>();
        for (String k : keys) {
            if (!StringUtils.hasText(k)) continue;
            String key = k.trim().toLowerCase(Locale.ROOT);
            require(PLAN_KEY.matcher(key).matches(), "Plan ids are small letters, numbers or -, like growth");
            if (!out.contains(key)) out.add(key);
        }
        return out;
    }

    private static boolean pick(Boolean given, Boolean current, boolean dflt) {
        return given != null ? given : current != null ? current : dflt;
    }

    private static String emptyToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw bad(message);
    }

    private static VacademyException bad(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }
}
