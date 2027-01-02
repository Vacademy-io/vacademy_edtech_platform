package vacademy.io.admin_core_service.features.applications.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.applications.messages.MessageDtos;
import vacademy.io.admin_core_service.features.applications.messages.MessageLog;
import vacademy.io.admin_core_service.features.applications.messages.MessageSettingsService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingFlowService;
import vacademy.io.common.auth.model.CustomUserDetails;

/** The messages a process sends to families. Admins set them up; any staff can see and pause them for one family. */
@RestController
@RequestMapping("/admin-core-service/v1/admission-messages/{flowId}")
@RequiredArgsConstructor
public class AdmissionMessageController {

    private final MessageSettingsService settings;
    private final MessageLog deliveries;
    private final OnboardingFlowService flows;
    private final InstituteAccessValidator institutes;

    @GetMapping
    public ResponseEntity<MessageDtos.Settings> read(@RequestAttribute("user") CustomUserDetails user, @PathVariable("flowId") String flowId) {
        return ResponseEntity.ok(settings.read(forAdmin(user, flowId)));
    }

    @PutMapping
    public ResponseEntity<MessageDtos.Settings> save(@RequestAttribute("user") CustomUserDetails user, @PathVariable("flowId") String flowId,
                                                     @RequestBody MessageDtos.Save request) {
        return ResponseEntity.ok(settings.save(forAdmin(user, flowId), request, user.getUserId()));
    }

    @PostMapping("/{messageId}/test")
    public ResponseEntity<MessageDtos.TestResult> test(@RequestAttribute("user") CustomUserDetails user, @PathVariable("flowId") String flowId,
                                                       @PathVariable("messageId") String messageId, @RequestParam("channel") String channel) {
        return ResponseEntity.ok(settings.test(forAdmin(user, flowId), messageId, channel, user.getUserId()));
    }

    @GetMapping("/people/{userId}")
    public ResponseEntity<MessageDtos.Person> person(@RequestAttribute("user") CustomUserDetails user, @PathVariable("flowId") String flowId,
                                                     @PathVariable("userId") String userId) {
        forStaff(user, flowId);
        return ResponseEntity.ok(new MessageDtos.Person(deliveries.isPaused(flowId, userId), deliveries.ofPerson(flowId, userId)));
    }

    @PutMapping("/people/{userId}/paused")
    public ResponseEntity<Void> pause(@RequestAttribute("user") CustomUserDetails user, @PathVariable("flowId") String flowId,
                                      @PathVariable("userId") String userId, @RequestParam("value") boolean paused) {
        forStaff(user, flowId);
        deliveries.pause(flowId, userId, paused, user.getUserId());
        return ResponseEntity.noContent().build();
    }

    private OnboardingFlow forAdmin(CustomUserDetails user, String flowId) {
        OnboardingFlow flow = flows.getFlow(flowId);
        institutes.requireInstituteAdminOrSuperAdmin(user, flow.getInstituteId());
        return flow;
    }

    private void forStaff(CustomUserDetails user, String flowId) {
        institutes.requireInstituteStaffOrSuperAdmin(user, flows.getFlow(flowId).getInstituteId());
    }
}
