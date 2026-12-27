package vacademy.io.admin_core_service.features.packages.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.packages.dto.LearnerPackageFilterDTO;
import vacademy.io.admin_core_service.features.packages.dto.PackageDetailDTO;
import vacademy.io.admin_core_service.features.packages.dto.PackageFilterDetailsDTO;
import vacademy.io.admin_core_service.features.packages.service.OpenPackageService;
import vacademy.io.admin_core_service.features.packages.service.PackageInitService;
import vacademy.io.admin_core_service.features.packages.service.PackageService;
import vacademy.io.common.auth.config.PageConstants;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/packages/v1")
public class PackageController {

    @Autowired
    private PackageService packageService;

    @Autowired
    private PackageInitService packageInitService;

    @Autowired
    private vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService teacherScopeService;

    @Autowired
    private vacademy.io.admin_core_service.core.security.InstituteStaffCheck staffCheck;

    /** Someone who surely is not staff gets each instructor as the learner's pages print one. */
    @Autowired
    private vacademy.io.admin_core_service.features.learner_study_library.util.LearnerPeopleAnswer learnerPeople;

    @PostMapping("/search")
    public ResponseEntity<Page<PackageDetailDTO>> getLearnerPackages(
            @RequestBody LearnerPackageFilterDTO filterDTO,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_NUMBER) int page,
        @RequestParam(defaultValue = PageConstants.DEFAULT_PAGE_SIZE) int size,
            @RequestAttribute(name = "user", required = false) vacademy.io.common.auth.model.CustomUserDetails user
    ) {
        // "Teachers see only their assigned batches": only courses with an assigned batch, and
        // only those batches. Setting off, or not a teacher: unchanged.
        vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope teacherScope =
                teacherScopeService.scopeFor(user, instituteId);
        if (teacherScope.restricted()) {
            filterDTO.setPackageSessionIds(teacherScope.narrowBatchFilter(filterDTO.getPackageSessionIds()));
        }
        Page<PackageDetailDTO> result = packageService.getcourseCatalogDetail(filterDTO,instituteId, page, size);
        if (result != null && learnerPeople.minimal() && !staffCheck.mayWorkIn(user, instituteId)) {
            result.forEach(course -> course.setInstructors(learnerPeople.instructors(course.getInstructors())));
        }
        return ResponseEntity.ok(result);
    }

    @GetMapping("/package-detail")
    public ResponseEntity<PackageDetailDTO> getPackageDetailById(@RequestParam("packageId") String packageId,
            @RequestAttribute(name = "user", required = false) vacademy.io.common.auth.model.CustomUserDetails user) {
        // A teacher limited by TEACHER_SCOPE_SETTING opens only courses with an assigned batch
        // (or that they created). The institute is the clientId-header one their roles are for.
        vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope teacherScope =
                teacherScopeService.scopeForClientInstitute(user);
        if (teacherScope.restricted()) {
            teacherScopeService.requireCourse(teacherScope, user, packageId,
                    packageService.findCreatedByUserId(packageId));
        }
        PackageDetailDTO result = packageService.getPackageDetailById(packageId);
        if (result != null && learnerPeople.minimal() && !staffCheck.mayWorkIn(user, null)) {
            result.setInstructors(learnerPeople.instructors(result.getInstructors()));
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/filter")
    public ResponseEntity<PackageFilterDetailsDTO>packageFilter(@RequestBody List<String>packageSessionIds) {
        PackageFilterDetailsDTO result = packageInitService.getPackageFilterDetails(packageSessionIds);
        return ResponseEntity.ok(result);
    }

    @Autowired
    private vacademy.io.admin_core_service.features.packages.service.PackageAutocompleteService packageAutocompleteService;

    /**
     * Autocomplete search endpoint for instant package suggestions
     * Optimized for 20,000+ packages with < 100ms response time
     * 
     * @param query       Search query (minimum 1 character)
     * @param instituteId The ID of the institute to filter packages by
     * @param sessionId   Optional session filter
     * @param levelId     Optional level filter
     * @return Top 10 package suggestions with relevance scoring
     */
    @GetMapping("/autocomplete")
    public ResponseEntity<vacademy.io.admin_core_service.features.packages.dto.AutocompleteResponseDTO> autocomplete(
            @RequestParam("q") String query,
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "session_id", required = false) String sessionId,
            @RequestParam(value = "level_id", required = false) String levelId) {
        return ResponseEntity.ok(
                packageAutocompleteService.autocomplete(query, instituteId, sessionId, levelId));
    }

}
