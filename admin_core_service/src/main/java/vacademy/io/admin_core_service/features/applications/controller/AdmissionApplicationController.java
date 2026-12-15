package vacademy.io.admin_core_service.features.applications.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.applications.dto.*;
import vacademy.io.admin_core_service.features.applications.entity.AdmissionApplication;
import vacademy.io.admin_core_service.features.applications.link.ApplyLinkUrlDTO;
import vacademy.io.admin_core_service.features.applications.link.ApplyPageService;
import vacademy.io.admin_core_service.features.applications.service.ApplicationAccess;
import vacademy.io.admin_core_service.features.applications.service.ApplicationReader;
import vacademy.io.admin_core_service.features.applications.service.ApplicationService;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.repository.IntakeProgrammeRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingRoleAccessResolutionService;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.List;
import java.util.Map;

/** Applications to an intake. See {@link ApplicationAccess} for who may do what. */
@RestController
@RequestMapping("/admin-core-service/v1/admission-applications")
@RequiredArgsConstructor
public class AdmissionApplicationController {

    private final ApplicationService service;
    private final ApplicationReader reader;
    private final ApplicationAccess access;
    private final IntakeProgrammeRepository programmes;
    private final InstituteAccessValidator institutes;
    private final OnboardingRoleAccessResolutionService roles;
    private final ApplyPageService applyPages;

    @GetMapping("/intakes")
    public ResponseEntity<List<ApplicationIntakeDTO>> intakes(@RequestAttribute("user") CustomUserDetails user,
                                                              @RequestParam("instituteId") String instituteId) {
        institutes.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(reader.intakes(instituteId, flowId -> access.flow(user, instituteId, flowId), access.centreIds(user)));
    }

    @GetMapping
    public ResponseEntity<Page<ApplicationDTO>> list(@RequestAttribute("user") CustomUserDetails user,
                                                     @RequestParam("intakeId") String intakeId,
                                                     @RequestParam(value = "programmeId", required = false) String programmeId,
                                                     @RequestParam(value = "state", required = false) String state,
                                                     @RequestParam(value = "search", required = false) String search,
                                                     @RequestParam(value = "pageNo", defaultValue = "0") int pageNo,
                                                     @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        Intake intake = access.requireIntake(user, intakeId, false);
        return ResponseEntity.ok(reader.page(intake.getInstituteId(), intakeId, programmeId, state, search, pageNo, pageSize));
    }

    @GetMapping("/states")
    public ResponseEntity<Map<String, Long>> states(@RequestAttribute("user") CustomUserDetails user,
                                                    @RequestParam("intakeId") String intakeId,
                                                    @RequestParam(value = "programmeId", required = false) String programmeId) {
        Intake intake = access.requireIntake(user, intakeId, false);
        return ResponseEntity.ok(reader.states(intake.getInstituteId(), intakeId, programmeId));
    }

    @GetMapping("/merit")
    public ResponseEntity<Page<MeritRowDTO>> merit(@RequestAttribute("user") CustomUserDetails user,
                                                   @RequestParam("programmeId") String programmeId,
                                                   @RequestParam(value = "readyOnly", defaultValue = "true") boolean readyOnly,
                                                   @RequestParam(value = "pageNo", defaultValue = "0") int pageNo,
                                                   @RequestParam(value = "pageSize", defaultValue = "50") int pageSize) {
        access.requireIntake(user, intakeOf(programmeId), false);
        return ResponseEntity.ok(reader.merit(programmeId, readyOnly, pageNo, pageSize));
    }

    @GetMapping("/people/{userId}")
    public ResponseEntity<List<ApplicationDTO>> ofPerson(@RequestAttribute("user") CustomUserDetails user,
                                                         @PathVariable("userId") String userId,
                                                         @RequestParam("instituteId") String instituteId) {
        institutes.requireInstituteStaffOrSuperAdmin(user, instituteId);
        // A profile opens for many roles; somebody with no part in onboarding simply sees no applications.
        return ResponseEntity.ok(roles.hasAnyGrantInInstitute(user, instituteId) ? reader.ofPerson(instituteId, userId) : List.of());
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> start(@RequestAttribute("user") CustomUserDetails user,
                                                     @RequestBody StartApplicationRequest request) {
        Intake intake = access.requireIntake(user, required(request.intakeId(), "Choose an intake"), false);
        AdmissionApplication started = service.start(intake, request.userId(), request.programmeIds(), user.getUserId());
        return ResponseEntity.ok(Map.of("id", started.getId(), "number", started.getNumber(),
                "onboarding_instance_id", started.getOnboardingInstanceId()));
    }

    /** The links somebody who enquired can apply with, one per intake that is open now. */
    @PostMapping("/people/{userId}/links")
    public ResponseEntity<List<ApplyLinkUrlDTO>> links(@RequestAttribute("user") CustomUserDetails user,
                                                       @PathVariable("userId") String userId,
                                                       @RequestParam("instituteId") String instituteId) {
        institutes.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return ResponseEntity.ok(applyPages.urls(instituteId, userId, intake -> access.maySee(user, intake)));
    }

    @PutMapping("/{applicationId}/choices")
    public ResponseEntity<Void> changeChoices(@RequestAttribute("user") CustomUserDetails user,
                                              @PathVariable("applicationId") String applicationId,
                                              @RequestBody ChangeChoicesRequest request) {
        AdmissionApplication application = access.requireApplication(user, applicationId, false);
        service.changeChoices(access.requireIntake(user, application.getIntakeId(), false), application, request.programmeIds());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/decide")
    public ResponseEntity<ChangedDTO> decide(@RequestAttribute("user") CustomUserDetails user, @RequestBody DecideRequest request) {
        Intake intake = access.requireIntake(user, intakeOf(request.programmeId()), true);
        return ResponseEntity.ok(service.decide(intake, request, user.getUserId()));
    }

    @PostMapping("/close")
    public ResponseEntity<ChangedDTO> close(@RequestAttribute("user") CustomUserDetails user,
                                            @RequestBody CloseApplicationsRequest request) {
        ApplicationService.requireSome(request.applicationIds());
        required(request.reason(), "Say why these applications are being closed");
        List<AdmissionApplication> chosen = request.applicationIds().stream().distinct()
                .map(id -> access.requireApplication(user, id, true)).toList();
        int closed = 0;
        for (AdmissionApplication application : chosen) {
            if (service.close(application, request.reason(), user.getUserId())) closed++;
        }
        return ResponseEntity.ok(new ChangedDTO(closed, chosen.size() - closed));
    }

    private String intakeOf(String programmeId) {
        return programmes.findById(required(programmeId, "Choose a course"))
                .orElseThrow(() -> new ResourceNotFoundException("Course not found in any intake")).getIntakeId();
    }

    private static String required(String value, String message) {
        if (value == null || value.isBlank()) throw new InvalidRequestException(message);
        return value;
    }
}
