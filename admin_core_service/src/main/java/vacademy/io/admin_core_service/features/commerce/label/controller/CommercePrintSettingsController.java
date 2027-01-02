package vacademy.io.admin_core_service.features.commerce.label.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.commerce.label.service.CommercePrintSettingsService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessDeniedException;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.security.CommerceRole;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;
import java.util.Set;

/**
 * The shop's label and counter-bill settings:
 * <pre>
 * GET /admin-core-service/commerce/v1/print-settings?instituteId=
 * PUT /admin-core-service/commerce/v1/print-settings?instituteId=
 *     { "version": "0f1e2d3c4b5a6978",
 *       "labels":  { "default_template": "STICKER_50X25", "default_language": "both",
 *                    "show_qr": true, "show_sku": true, "show_variant": true, "show_price": true },
 *       "receipt": { "width_mm": 80, "footer": { "hi": "...", "en": "Thank you" }, "show_logo": false } }
 * </pre>
 * Read: everyone who prints (store manager, warehouse staff, cashier, accountant) with the stock
 * or the counter module. Write: a store manager who acts for every location (or an institute
 * ADMIN), with either module. The GET also answers {@code configured} and {@code version}; a PUT
 * with a stale {@code version} is refused with 409 {@code SETTINGS_CHANGED}. A key left out of the
 * PUT keeps its value.
 */
@RestController
@RequestMapping("/admin-core-service/commerce/v1/print-settings")
public class CommercePrintSettingsController {

    static final Set<CommerceRole> READ = Set.of(CommerceRole.STORE_MANAGER, CommerceRole.WAREHOUSE_STAFF,
            CommerceRole.POS_CASHIER, CommerceRole.ACCOUNTANT);
    static final Set<CommerceRole> WRITE = Set.of(CommerceRole.STORE_MANAGER);

    private final CommerceAccessGuard accessGuard;
    private final CommercePrintSettingsService settingsService;

    public CommercePrintSettingsController(CommerceAccessGuard accessGuard,
                                           CommercePrintSettingsService settingsService) {
        this.accessGuard = accessGuard;
        this.settingsService = settingsService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> get(@RequestParam("instituteId") String instituteId,
                                                   @RequestAttribute("user") CustomUserDetails user) {
        accessGuard.requireEither(user, instituteId, CommerceFeature.INVENTORY, READ, CommerceFeature.POS, READ);
        return ResponseEntity.ok(settingsService.get(instituteId));
    }

    @PutMapping
    public ResponseEntity<Map<String, Object>> update(@RequestBody(required = false) JsonNode body,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        accessGuard.requireEither(user, instituteId, CommerceFeature.INVENTORY, WRITE, CommerceFeature.POS, WRITE);
        if (!accessGuard.isInstituteWide(user, instituteId)) {
            throw new CommerceAccessDeniedException(CommerceAccessDeniedException.INSTITUTE_WIDE_REQUIRED,
                    "this needs a manager who acts for every location");
        }
        return ResponseEntity.ok(settingsService.update(instituteId, user.getUserId(), body));
    }
}
