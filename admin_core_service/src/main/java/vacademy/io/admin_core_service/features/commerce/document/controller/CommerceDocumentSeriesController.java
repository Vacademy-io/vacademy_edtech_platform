package vacademy.io.admin_core_service.features.commerce.document.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.commerce.document.dto.DocumentSeriesDTO;
import vacademy.io.admin_core_service.features.commerce.document.service.CommerceDocumentSeriesService;
import vacademy.io.admin_core_service.features.commerce.document.service.CommerceSeriesReadinessService;
import vacademy.io.admin_core_service.features.commerce.document.service.SeriesReadiness;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessDeniedException;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessGuard;
import vacademy.io.admin_core_service.features.commerce.security.CommerceFeature;
import vacademy.io.admin_core_service.features.commerce.security.CommerceRole;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Set;

/**
 * Document series and bill books ({@code /document-series}). The store manager writes; the
 * accountant reads. A shop with the billing counter only (no orders module) works through the
 * counter feature.
 *
 * <p>Writes (create, close, reopen): a store manager under the orders or the counter feature;
 * a series of one location needs the manager at that location, a series for every location
 * needs a manager who acts for every location (an institute ADMIN passes both).
 */
@RestController
@RequestMapping("/admin-core-service/commerce/v1/document-series")
@RequiredArgsConstructor
public class CommerceDocumentSeriesController {

    private static final Set<CommerceRole> WRITE = Set.of(CommerceRole.STORE_MANAGER);
    private static final Set<CommerceRole> READ = Set.of(CommerceRole.STORE_MANAGER, CommerceRole.ACCOUNTANT);
    /** A shop with the billing counter only (no orders module): its managers read the bill books. */
    private static final Set<CommerceRole> POS_READ = Set.of(CommerceRole.STORE_MANAGER);

    private final CommerceDocumentSeriesService seriesService;
    private final CommerceSeriesReadinessService readinessService;
    private final CommerceAccessGuard commerceAccessGuard;

    @GetMapping
    public ResponseEntity<Page<DocumentSeriesDTO>> list(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size,
            @RequestAttribute("user") CustomUserDetails user) {
        commerceAccessGuard.requireEither(user, instituteId, CommerceFeature.ORDERS, READ, CommerceFeature.POS,
                POS_READ);
        return ResponseEntity.ok(seriesService.list(instituteId, page, size));
    }

    /**
     * What is missing before the shop can bill: per kind of sale, the series that would number
     * it, or MISSING. {@code financialYear} defaults to the current one.
     */
    @GetMapping("/readiness")
    public ResponseEntity<SeriesReadiness.Result> readiness(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "financialYear", required = false) String financialYear,
            @RequestAttribute("user") CustomUserDetails user) {
        commerceAccessGuard.requireEither(user, instituteId, CommerceFeature.ORDERS, READ, CommerceFeature.POS,
                POS_READ);
        return ResponseEntity.ok(readinessService.readiness(instituteId, financialYear));
    }

    @GetMapping("/{seriesId}")
    public ResponseEntity<DocumentSeriesDTO> get(
            @PathVariable("seriesId") String seriesId,
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        commerceAccessGuard.requireEither(user, instituteId, CommerceFeature.ORDERS, READ, CommerceFeature.POS,
                POS_READ);
        return ResponseEntity.ok(seriesService.get(instituteId, seriesId));
    }

    @PostMapping
    public ResponseEntity<DocumentSeriesDTO> create(
            @RequestBody DocumentSeriesDTO request,
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        CommerceFeature feature = requireManager(user, instituteId);
        requirePlace(user, instituteId, feature, request == null ? null : request.getLocationId());
        return ResponseEntity.ok(seriesService.createFromSetup(instituteId, user.getUserId(), request));
    }

    /** Close or reopen a series: {@code status=ACTIVE|CLOSED}. */
    @PostMapping("/{seriesId}/status")
    public ResponseEntity<DocumentSeriesDTO> setStatus(
            @PathVariable("seriesId") String seriesId,
            @RequestParam("status") String status,
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        CommerceFeature feature = requireManager(user, instituteId);
        requirePlace(user, instituteId, feature, seriesService.locationOf(instituteId, seriesId));
        return ResponseEntity.ok(seriesService.setStatus(instituteId, user.getUserId(), seriesId, status));
    }

    /**
     * A store manager (or ADMIN) under the orders feature, else under the counter feature.
     * Returns the feature that passed; when neither does, the refusal of the orders check.
     */
    private CommerceFeature requireManager(CustomUserDetails user, String instituteId) {
        try {
            commerceAccessGuard.require(user, instituteId, CommerceFeature.ORDERS, WRITE);
            return CommerceFeature.ORDERS;
        } catch (CommerceAccessDeniedException first) {
            try {
                commerceAccessGuard.require(user, instituteId, CommerceFeature.POS, WRITE);
                return CommerceFeature.POS;
            } catch (CommerceAccessDeniedException second) {
                throw first;
            }
        }
    }

    /** A location's series: the manager at that location. No location: institute-wide staff. */
    private void requirePlace(CustomUserDetails user, String instituteId, CommerceFeature feature,
                              String locationId) {
        if (locationId != null && !locationId.isBlank()) {
            commerceAccessGuard.require(user, instituteId, feature, WRITE, locationId.trim());
        } else if (!commerceAccessGuard.isInstituteWide(user, instituteId)) {
            throw new CommerceAccessDeniedException(CommerceAccessDeniedException.INSTITUTE_WIDE_REQUIRED,
                    "a series for every location needs a manager who acts for every location");
        }
    }
}
