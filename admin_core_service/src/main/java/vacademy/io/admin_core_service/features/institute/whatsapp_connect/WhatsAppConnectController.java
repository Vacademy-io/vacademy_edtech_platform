package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.CompleteRequest;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Health;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.PinRequest;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Result;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Status;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * "Connect WhatsApp" in Settings: Meta's sign-up window instead of keys typed in by hand. Admins of the
 * institute only (or a platform super-admin). Every change is recorded with the institute's settings.
 */
@RestController
@RequestMapping("/admin-core-service/institute/whatsapp-connect/v1")
@RequiredArgsConstructor
public class WhatsAppConnectController {

    private final WhatsAppConnectService service;
    private final InstituteAccessValidator access;

    @GetMapping("/status")
    public ResponseEntity<Status> status(@RequestAttribute("user") CustomUserDetails user,
                                         @RequestParam("instituteId") String instituteId) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.status(instituteId));
    }

    @GetMapping("/health")
    public ResponseEntity<Health> health(@RequestAttribute("user") CustomUserDetails user,
                                         @RequestParam("instituteId") String instituteId) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.health(instituteId));
    }

    @PostMapping("/complete")
    public ResponseEntity<Result> complete(@RequestAttribute("user") CustomUserDetails user,
                                           @RequestParam("instituteId") String instituteId,
                                           @RequestBody CompleteRequest request) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.complete(instituteId, user.getUserId(), request));
    }

    @PostMapping("/complete-with-pin")
    public ResponseEntity<Result> completeWithPin(@RequestAttribute("user") CustomUserDetails user,
                                                  @RequestParam("instituteId") String instituteId,
                                                  @RequestBody PinRequest request) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(service.completeWithPin(instituteId, user.getUserId(), request));
    }

    @PostMapping("/disconnect")
    public ResponseEntity<Void> disconnect(@RequestAttribute("user") CustomUserDetails user,
                                           @RequestParam("instituteId") String instituteId) {
        access.requireInstituteAdminOrSuperAdmin(user, instituteId);
        service.disconnect(instituteId);
        return ResponseEntity.noContent().build();
    }
}
