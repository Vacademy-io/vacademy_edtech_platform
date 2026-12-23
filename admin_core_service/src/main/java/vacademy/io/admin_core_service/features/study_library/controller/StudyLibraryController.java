package vacademy.io.admin_core_service.features.study_library.controller;

import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AnswerKeySurface;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.WithoutAnswerKeys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsCourseContent;
import vacademy.io.admin_core_service.features.course.dto.CourseDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.ChapterDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.ModuleDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.service.StudyLibraryService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/v1/study-library")
public class StudyLibraryController {

    @Autowired
    private StudyLibraryService studyLibraryService;

    @Autowired
    private vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService teacherScopeService;

    @Autowired
    private ReadRule readRule;

    @Autowired
    private ReadTestsCourseContent readTests;

    @GetMapping("/init")
    public ResponseEntity<List<CourseDTOWithDetails>> initStudyLibrary(String instituteId,
            @RequestAttribute(name = "user", required = false) CustomUserDetails user) {
        // "Teachers see only their assigned batches": only assigned courses and batches.
        return ResponseEntity.ok(vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeCourses.narrow(
                studyLibraryService.getStudyLibraryInitDetails(instituteId),
                teacherScopeService.scopeFor(user, instituteId)));
    }

    @GetMapping("/course-init")
    public ResponseEntity<List<CourseDTOWithDetails>> initCourse(
            @RequestParam("courseId") String courseId,
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope teacherScope =
                teacherScopeService.scopeFor(user, instituteId);
        List<CourseDTOWithDetails> courses = studyLibraryService.getCourseInitDetails(courseId, instituteId, user);
        // Per-batch subjects for the course page (narrowed with the batches below for teachers).
        studyLibraryService.attachSubjectsByPackageSession(courses, user == null ? null : user.getUserId());
        if (teacherScope.restricted()) {
            if (teacherScope.allowsCourse(courseId)) {
                courses.forEach(course -> vacademy.io.admin_core_service.features.teacher_scope.service
                        .TeacherScopeCourses.narrowCourse(course, teacherScope));
            } else {
                // Not assigned: refused, unless the teacher created this course themselves.
                teacherScopeService.requireCourse(teacherScope, user, courseId,
                        studyLibraryService.findCourseCreatedByUserId(courseId));
            }
        }
        return ResponseEntity.ok(courses);
    }

    @GetMapping("/modules-with-chapters")
    public ResponseEntity<List<ModuleDTOWithDetails>> modulesWithChapters(@RequestParam("subjectId") String subjectId, @RequestParam("packageSessionId") String packageSessionId, @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("studyLibrary.modulesWithChapters", "not_staff", user,
                () -> readTests.authorsBatch(user, packageSessionId));
        return ResponseEntity.ok(studyLibraryService.getModulesDetailsWithChapters(subjectId, packageSessionId, user));
    }

    @WithoutAnswerKeys(AnswerKeySurface.AUTHORING)
    @GetMapping("/chapters-with-slides")
    public ResponseEntity<List<ChapterDTOWithDetails>>getChaptersWithSlides(@RequestParam("moduleId") String subjectId, @RequestParam("packageSessionId") String packageSessionId, @RequestAttribute("user") CustomUserDetails user) {
        readRule.require("studyLibrary.chaptersWithSlides", "not_staff", user,
                () -> readTests.authorsBatch(user, packageSessionId));
        return ResponseEntity.ok(studyLibraryService.getChaptersWithSlides(subjectId, packageSessionId, user));
    }
}