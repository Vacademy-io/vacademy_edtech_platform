package vacademy.io.admin_core_service.features.student_fees.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Access;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Filter;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Group;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.LearnerPage;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Summary;
import vacademy.io.admin_core_service.features.student_fees.service.StudentFeesAccess;
import vacademy.io.admin_core_service.features.student_fees.service.StudentFeesService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

/**
 * The Student Fees page. Read only. Every route passes {@link StudentFeesAccess}, which decides
 * both whether the caller may read fees here and which centres the answer covers.
 */
@RestController
@RequestMapping("/admin-core-service/v1/student-fees")
@RequiredArgsConstructor
public class StudentFeesController {

    private final StudentFeesAccess access;
    private final StudentFeesService service;

    /** Never 403 for staff: the page uses it to say the role has no access. */
    @GetMapping("/access")
    public Access access(@RequestAttribute("user") CustomUserDetails user,
            @RequestParam("instituteId") String instituteId) {
        StudentFeesAccess.Scope scope = access.scopeOf(user, instituteId);
        return new Access(scope.allowed(), scope.centres() != null,
                scope.allowed() ? service.centres(instituteId, scope.centres()) : List.of());
    }

    @PostMapping("/summary")
    public Summary summary(@RequestAttribute("user") CustomUserDetails user, @RequestBody Filter filter) {
        return service.summary(scoped(user, filter));
    }

    @PostMapping("/learners")
    public LearnerPage learners(@RequestAttribute("user") CustomUserDetails user, @RequestBody Filter filter,
            @RequestParam(defaultValue = "0") int pageNo, @RequestParam(defaultValue = "20") int pageSize) {
        return service.learners(scoped(user, filter), pageNo, pageSize);
    }

    /** {@code by}: BATCH or CENTRE. */
    @PostMapping("/groups")
    public List<Group> groups(@RequestAttribute("user") CustomUserDetails user, @RequestBody Filter filter,
            @RequestParam(defaultValue = "BATCH") String by) {
        return service.groups(scoped(user, filter), "CENTRE".equalsIgnoreCase(by));
    }

    private Filter scoped(CustomUserDetails user, Filter filter) {
        if (filter == null || !StringUtils.hasText(filter.instituteId())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "institute_id is required");
        }
        return filter.within(access.requireCentres(user, filter.instituteId(), filter.subOrgIds()));
    }
}
