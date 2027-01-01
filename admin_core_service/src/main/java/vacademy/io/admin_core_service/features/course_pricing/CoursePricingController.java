package vacademy.io.admin_core_service.features.course_pricing;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/** The admin Pricing page: every course, what it costs and how people join. Read only. */
@RestController
@RequestMapping("/admin-core-service/v1/course-pricing")
@RequiredArgsConstructor
public class CoursePricingController {

    private final InstituteAccessValidator instituteAccessValidator;
    private final CoursePricingService coursePricingService;

    @GetMapping
    public List<CoursePricingRow> list(@RequestAttribute("user") CustomUserDetails user,
                                       @RequestParam String instituteId) {
        instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return coursePricingService.list(user, instituteId);
    }
}
