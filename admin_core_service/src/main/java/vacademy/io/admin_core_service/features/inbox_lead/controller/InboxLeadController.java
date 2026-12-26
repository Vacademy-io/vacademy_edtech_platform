package vacademy.io.admin_core_service.features.inbox_lead.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadByPhonesRequest;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadDTO;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadFilterDTO;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadPhonesDTO;
import vacademy.io.admin_core_service.features.inbox_lead.service.InboxLeadService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * The CRM side of the WhatsApp Inbox: who is behind each chat, and which chats belong to a group of
 * leads. Staff of the institute only, with the same lead visibility as the leads list.
 */
@RestController
@RequestMapping("/admin-core-service/v1/inbox-leads")
@RequiredArgsConstructor
public class InboxLeadController {

    private final InstituteAccessValidator instituteAccessValidator;
    private final InboxLeadService service;

    /** One answer per number asked, in the same order. At most 100 numbers. */
    @PostMapping("/by-phones")
    public ResponseEntity<List<InboxLeadDTO>> byPhones(@RequestBody InboxLeadByPhonesRequest request,
                                                       @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, request.instituteId());
        return ResponseEntity.ok(service.byPhones(request, user));
    }

    /**
     * The numbers of the leads a filter matches. notification_service calls it with the signed-in
     * person's own token while it builds the filtered chat list.
     */
    @PostMapping("/phones")
    public ResponseEntity<InboxLeadPhonesDTO> phones(@RequestBody InboxLeadFilterDTO filter,
                                                     @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, filter.instituteId());
        return ResponseEntity.ok(service.phones(filter, user));
    }
}
