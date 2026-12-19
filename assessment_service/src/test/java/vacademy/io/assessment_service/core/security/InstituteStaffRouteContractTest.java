package vacademy.io.assessment_service.core.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.assessment_service.features.assessment.controller.AssessmentQuestionsController;
import vacademy.io.assessment_service.features.assessment.controller.assessment_steps.AdminAssessmentAccessController;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.AdminAssessmentFilter;
import vacademy.io.assessment_service.features.assessment.dto.create_assessment.AddQuestionsAssessmentDetailsDTO;
import vacademy.io.assessment_service.features.question_bank.controller.AddQuestionPaperController;
import vacademy.io.assessment_service.features.question_bank.dto.EditQuestionPaperDTO;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every route is marked {@link InstituteStaffRoute} or named here with the reason it is not. */
class InstituteStaffRouteContractTest {

    /** Not for institute staff: learners, public pages, API keys, service calls, health. */
    private static final List<String> OTHER_AUDIENCE = List.of(
            "/assessment-service/assessment/learner/", "/assessment-service/learner/",
            "/assessment-service/assessment/learner-assessment/", "/assessment-service/open-registrations/",
            "/assessment-service/internal/", "/assessment-service/copy-check/callback/",
            "/assessment-service/health", "/assessment-service/open/", "/assessment-service/public/");

    /** These check the caller's role and the record's institute in the method or its service. */
    private static final Set<String> CHECKED_IN_THE_CONTROLLER = Set.of(
            "AiEvaluationController", "CopyCheckRubricController", "CopyIntakeController", "ScanStationController",
            "OmrController", "AssessmentFolderController", "QuestionPaperFolderController", "QuestionLibraryController",
            "ReportProfileController", "SubmissionReviewController", "ContentLibraryController",
            // platform super admin only
            "QuestionLibrarySuperAdminController", "AssessmentNotificationController", "SchedulerTestController",
            // templates carry no institute
            "EvaluationCriteriaController");

    private static final Set<String> CHECKED_IN_THE_METHOD = Set.of(
            "AdminAssessmentGetController.revaluateAssessment",
            "AdminAssessmentGetParticipantsController.closedAssessmentParticipants",
            "AdminManualEvaluationController.submitManualMarks", "AdminManualEvaluationController.updateAttemptSet",
            "AdminManualEvaluationController.updateAttemptResponse", "AdminManualEvaluationController.getAttemptsFileStatus",
            "AdminManualEvaluationController.getAttemptData",
            "AdminOfflineDataEntryController.createOfflineAttempt", "AdminOfflineDataEntryController.createAndSubmit",
            "AdminOfflineDataEntryController.bulkImportOfflineEntries",
            "AdminParticipantsController.overrideQuestionMarks",
            // learners call it: staff of another institute get the learner view (staffViewAllowed)
            "AssessmentQuestionsController.getQuestionsOfSection",
            // the caller's own answers
            "AssessmentSurveyController.getStudentSurveyReport",
            // text by unguessable id, no institute on the record; the learner app reads it
            "RichTextGetController.getRichTextData",
            // lists only papers marked PUBLIC, for every institute
            "GetPublicQuestionPaperBankController.getQuestionPapers",
            // converts the uploaded file, reads no record
            "QuestionPaperDocxController.docToHtml");

    private static List<Method> handlers() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Method> out = new ArrayList<>();
        for (BeanDefinition bean : scanner.findCandidateComponents("vacademy.io.assessment_service")) {
            Class<?> type = Class.forName(bean.getBeanClassName(), false, InstituteStaffRouteContractTest.class.getClassLoader());
            for (Method method : type.getDeclaredMethods()) {
                if (AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)) {
                    out.add(method);
                }
            }
        }
        return out;
    }

    private static String path(Method method) {
        RequestMapping type = AnnotatedElementUtils.findMergedAnnotation(method.getDeclaringClass(), RequestMapping.class);
        RequestMapping own = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        String base = type == null || type.path().length == 0 ? "" : type.path()[0];
        String leaf = own == null || own.path().length == 0 ? "" : own.path()[0];
        return base + (leaf.startsWith("/") ? "" : "/") + leaf;
    }

    @Test
    void everyRouteIsMarkedOrAccountedFor() throws Exception {
        List<Method> handlers = handlers();
        assertTrue(handlers.size() > 200, "scan found only " + handlers.size());
        Set<String> unaccounted = new LinkedHashSet<>();
        for (Method method : handlers) {
            String type = method.getDeclaringClass().getSimpleName();
            if (method.isAnnotationPresent(InstituteStaffRoute.class) || CHECKED_IN_THE_CONTROLLER.contains(type)
                    || CHECKED_IN_THE_METHOD.contains(type + "." + method.getName())
                    || method.getDeclaringClass().getPackageName().contains(".open_evaluation.")
                    || OTHER_AUDIENCE.stream().anyMatch(path(method)::startsWith)) {
                continue;
            }
            unaccounted.add(type + "." + method.getName() + " " + path(method));
        }
        assertEquals(Set.of(), unaccounted);
    }

    /** A wrong parameter or field name would only show at run time, as check_failed. */
    @Test
    void everyExpressionReadsARequestWithNothingInIt() throws Exception {
        int marked = 0;
        for (Method method : handlers()) {
            InstituteStaffRoute route = method.getAnnotation(InstituteStaffRoute.class);
            if (route == null) {
                continue;
            }
            marked++;
            assertTrue(Modifier.isPublic(method.getModifiers()), method + " must be public to be proxied");
            Set<String> names = new LinkedHashSet<>();
            Arrays.stream(method.getParameters()).forEach(p -> names.add(p.getName()));
            Object[] empty = new Object[method.getParameterCount()];
            Object[] blank = new Object[method.getParameterCount()];
            for (int i = 0; i < blank.length; i++) {
                Class<?> type = method.getParameterTypes()[i];
                if (type.getSimpleName().matches(".*(DTO|Dto|Filter|Request|Status)")) {
                    blank[i] = new ObjectMapper().readValue("{}", type);
                } else if (type == String.class) {
                    blank[i] = "id-1,id-2";
                }
            }
            InstituteStaffRouteAspect.claimOf(route, method, null, empty);
            InstituteStaffRouteAspect.claimOf(route, method, null, blank);
            for (String[] expressions : new String[][] {route.institutes(), route.assessments(), route.sections(),
                    route.attempts(), route.registrations(), route.reattemptRequests(), route.exportJobs(),
                    route.papersRead(), route.papersChanged(), route.questionsUsed(), route.questionsChanged()}) {
                for (String expression : expressions) {
                    String name = expression.substring(1).split("[^A-Za-z0-9_]")[0];
                    assertTrue(names.contains(name), method + " has no parameter " + name);
                }
            }
        }
        assertEquals(82, marked);
    }

    @Test
    void idsAreReadOutOfRequestBodies() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AddQuestionsAssessmentDetailsDTO questions = mapper.readValue("""
                {"added_sections": [{"section_id": "tmp", "question_and_marking": [{"question_id": "q1"}, {"question_id": null}]}],
                 "updated_sections": [{"section_id": "s1", "question_and_marking": [{"question_id": "q2"}]},
                                      {"section_id": "s2", "question_and_marking": null}],
                 "deleted_sections": null}""", AddQuestionsAssessmentDetailsDTO.class);
        AssessmentInstituteGuard.Claim claim = claim(AssessmentQuestionsController.class, "saveQuestionsToAssessment",
                null, questions, "as-1", "inst-a", "EXAM");
        assertEquals(List.of("s1", "s2"), claim.sections());
        assertEquals(List.of("q1", "q2"), claim.questionsUsed());
        assertEquals(List.of("as-1"), claim.assessments());

        EditQuestionPaperDTO edit = mapper.readValue("""
                {"id": "p1", "institute_id": "inst-a", "updated_questions": [{"id": "q1"}], "deleted_questions": [{"id": "q2"}]}""",
                EditQuestionPaperDTO.class);
        claim = claim(AddQuestionPaperController.class, "editQuestionPaper", null, edit);
        assertEquals(List.of("p1"), claim.papersChanged());
        assertEquals(List.of("q1", "q2"), claim.questionsChanged());

        AdminAssessmentFilter filter = mapper.readValue("{\"institute_ids\": [\"inst-a\", \"inst-b\"]}", AdminAssessmentFilter.class);
        claim = claim(AdminAssessmentAccessController.class, "getAllAssessment", null, filter, "ADMIN", 0, 10, null);
        assertEquals(List.of("inst-a", "inst-b"), claim.institutes());
    }

    private static AssessmentInstituteGuard.Claim claim(Class<?> controller, String name, Object... args) {
        Method method = Arrays.stream(controller.getDeclaredMethods()).filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
        return InstituteStaffRouteAspect.claimOf(method.getAnnotation(InstituteStaffRoute.class), method, null, args);
    }
}
