package vacademy.io.admin_core_service.features.intake.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.intake.dto.IntakeChoicesDTO;
import vacademy.io.admin_core_service.features.intake.service.IntakeService;

/** Open to everyone: the course names a lead form offers. */
@RestController
@RequestMapping("/admin-core-service/open/v1/intakes")
@RequiredArgsConstructor
public class PublicIntakeController {

    private final IntakeService intakeService;

    @GetMapping("/choices/{instituteId}/{audienceId}")
    public ResponseEntity<IntakeChoicesDTO> choices(@PathVariable String instituteId, @PathVariable String audienceId) {
        return ResponseEntity.ok(intakeService.choices(instituteId, audienceId));
    }
}
