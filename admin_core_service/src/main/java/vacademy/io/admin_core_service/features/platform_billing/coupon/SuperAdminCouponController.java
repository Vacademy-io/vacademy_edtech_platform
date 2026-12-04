package vacademy.io.admin_core_service.features.platform_billing.coupon;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.List;
import java.util.Map;

/**
 * Super admins manage the platform's coupons (what institutes pay for plans, product pages and the
 * setup charge). The health dashboard's Coupons screen calls these.
 *
 * <pre>
 *   GET  /admin-core-service/super-admin/v1/coupons            every coupon, with uses and discount given
 *   POST /admin-core-service/super-admin/v1/coupons            create
 *   PUT  /admin-core-service/super-admin/v1/coupons/{id}       change (fields left out are kept; active=false stops it)
 * </pre>
 */
@RestController
@RequestMapping("/admin-core-service/super-admin/v1/coupons")
@RequiredArgsConstructor
public class SuperAdminCouponController {

    private final PlatformCouponService coupons;

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@RequestAttribute("user") CustomUserDetails user) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(coupons.list());
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestAttribute("user") CustomUserDetails user,
            @RequestBody CouponBody body) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(coupons.create(body.toInput(), user.getUserId()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Map<String, Object>> update(@RequestAttribute("user") CustomUserDetails user,
            @PathVariable String id, @RequestBody CouponBody body) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(coupons.update(id, body.toInput(), user.getUserId()));
    }
}
