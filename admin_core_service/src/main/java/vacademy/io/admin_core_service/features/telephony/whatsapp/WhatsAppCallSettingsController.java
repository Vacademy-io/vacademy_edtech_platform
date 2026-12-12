package vacademy.io.admin_core_service.features.telephony.whatsapp;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;

/** Settings → AI calling → WhatsApp calls. Institute admins only. */
@RestController
@RequestMapping("/admin-core-service/v1/telephony/whatsapp-calls")
@RequiredArgsConstructor
public class WhatsAppCallSettingsController {

    private final WhatsAppCallService service;
    private final InstituteAccessValidator validator;

    @GetMapping
    public Map<String, Object> readiness(@RequestParam String instituteId,
                                         @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return service.readiness(instituteId);
    }

    /** Switches calling on or off for the number at Meta: its WhatsApp profile shows the call button. */
    @PutMapping("/calling")
    public Map<String, Object> calling(@RequestParam String instituteId, @RequestParam boolean on,
                                       @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return service.setCalling(instituteId, on);
    }
}
