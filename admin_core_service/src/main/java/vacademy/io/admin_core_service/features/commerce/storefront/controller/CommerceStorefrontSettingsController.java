package vacademy.io.admin_core_service.features.commerce.storefront.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.security.CommerceRole;
import vacademy.io.admin_core_service.features.commerce.storefront.service.CommerceStorefrontSettingsWriter;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;
import java.util.Set;

/**
 * The shop's storefront settings:
 * <pre>
 * GET /admin-core-service/commerce/v1/storefront-settings?instituteId=
 *     → { "site": { "id", "tag", "base_locale": "hi", "locales": ["hi", "en"],
 *                   "editor_path": "/manage-pages/editor/shop" } | null,
 *         "media_tags": ["REAL", "RENDER"], "media_tags_configured": true,
 *         "default_media_tags": ["HERO", "SWATCH", "SIZE_CHART"], "lead_tag": "REAL",
 *         "content_blocks": [ { "code": "care", "title": { "hi": "...", "en": "Care" } } ],
 *         "version": "0f1e2d3c4b5a6978" }
 * PUT /admin-core-service/commerce/v1/storefront-settings?instituteId=
 *     { "version": "...", "media_tags": [...], "lead_tag": "REAL" | null, "content_blocks": [...] }
 * </pre>
 * The store's languages belong to the site (Manage Pages) and are only shown here. Read: the
 * store manager (an institute ADMIN always passes) with the catalogue module. Write: a store
 * manager who acts for every location, or the institute ADMIN. A key left out of the PUT keeps
 * its value; a stale {@code version} is refused with 409 {@code SETTINGS_CHANGED}; taking a tag
 * off the list while photos carry it is refused with 409 {@code TAG_IN_USE}.
 */
@RestController
@RequestMapping("/admin-core-service/commerce/v1/storefront-settings")
public class CommerceStorefrontSettingsController {

    static final Set<CommerceRole> ROLES = Set.of(CommerceRole.STORE_MANAGER);

    private final CommerceAccessGuard accessGuard;
    private final CommerceStorefrontSettingsWriter settingsWriter;

    public CommerceStorefrontSettingsController(CommerceAccessGuard accessGuard,
                                                CommerceStorefrontSettingsWriter settingsWriter) {
        this.accessGuard = accessGuard;
        this.settingsWriter = settingsWriter;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> get(@RequestParam("instituteId") String instituteId,
                                                   @RequestAttribute("user") CustomUserDetails user) {
        accessGuard.require(user, instituteId, CommerceFeature.CATALOGUE, ROLES);
        return ResponseEntity.ok(settingsWriter.get(instituteId));
    }

    @PutMapping
    public ResponseEntity<Map<String, Object>> update(@RequestBody(required = false) JsonNode body,
                                                      @RequestParam("instituteId") String instituteId,
                                                      @RequestAttribute("user") CustomUserDetails user) {
        accessGuard.requireInstituteWide(user, instituteId, CommerceFeature.CATALOGUE, ROLES);
        return ResponseEntity.ok(settingsWriter.update(instituteId, user.getUserId(), body));
    }
}
