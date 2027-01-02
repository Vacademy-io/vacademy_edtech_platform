package vacademy.io.admin_core_service.features.domain_routing.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.features.domain_routing.dto.DomainRoutingUpsertRequest;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;
import vacademy.io.admin_core_service.features.domain_routing.service.DomainRoutingAdminService;
import vacademy.io.admin_core_service.features.domain_routing.service.PortalAddressRule;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Optional;

/**
 * The routing rows themselves. A row is read by staff of the institute it belongs to and changed by its admins;
 * a new address has to be free ({@link PortalAddressRule}).
 */
@RestController
@RequestMapping("/admin-core-service/admin/domain-routing/v1")
@RequiredArgsConstructor
public class DomainRoutingAdminController {

    private final DomainRoutingAdminService service;
    private final InstituteDomainRoutingRepository repository;
    private final InstituteStaffCheck staff;
    private final PortalAddressRule addresses;

    @PostMapping
    public ResponseEntity<InstituteDomainRouting> create(@RequestBody DomainRoutingUpsertRequest request,
                                                         @RequestAttribute("user") CustomUserDetails user) {
        requireAdmin(user, request.getInstituteId());
        addresses.requireFree(user, null, request.getInstituteId(), request.getDomain(), request.getSubdomain());
        return ResponseEntity.ok(service.create(request));
    }

    @GetMapping("/{id}")
    public ResponseEntity<InstituteDomainRouting> get(@PathVariable String id, @RequestAttribute("user") CustomUserDetails user) {
        Optional<InstituteDomainRouting> entity = service.get(id);
        entity.ifPresent(row -> staff.requireWorksIn(user, trimmed(row.getInstituteId())));
        return entity.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, @RequestAttribute("user") CustomUserDetails user) {
        service.get(id).ifPresent(row -> requireAdmin(user, row.getInstituteId()));
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}")
    public ResponseEntity<InstituteDomainRouting> update(@PathVariable String id, @RequestBody DomainRoutingUpsertRequest request,
                                                         @RequestAttribute("user") CustomUserDetails user) {
        service.get(id).ifPresent(row -> {
            requireAdmin(user, row.getInstituteId());
            requireAdmin(user, request.getInstituteId());
            if (!PortalAddressRule.keepsAddress(row, request.getInstituteId(), request.getDomain(), request.getSubdomain())) {
                addresses.requireFree(user, id, request.getInstituteId(), request.getDomain(), request.getSubdomain());
            }
        });
        return service.update(id, request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/by-institute/{instituteId}")
    public ResponseEntity<Iterable<InstituteDomainRouting>> listByInstitute(@PathVariable String instituteId) {
        return ResponseEntity.ok(repository.findByInstituteId(instituteId));
    }

    private void requireAdmin(CustomUserDetails user, String instituteId) {
        if (!staff.isAdminIn(user, trimmed(instituteId))) {
            throw new ForbiddenException("Only an admin of this institute can do this");
        }
    }

    private static String trimmed(String instituteId) {
        return instituteId == null ? null : instituteId.trim();
    }
}
