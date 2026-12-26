package vacademy.io.admin_core_service.features.student_analysis.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.PersonReadRoutes;
import vacademy.io.admin_core_service.core.security.PersonReadRoutes.Answer;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.student_analysis.entity.StudentAnalysisProcess;
import vacademy.io.admin_core_service.features.student_analysis.repository.StudentAnalysisProcessRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.CHECKING;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.MODES;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.allowlist;
import static vacademy.io.admin_core_service.core.security.PersonReadRoutes.refusal;

/**
 * The list of a person's completed analysis reports, for each value of security.reads.mode: who
 * lists the reports of someone else, which of them, what the request asks of the institute check
 * and which line is written. Spring wires the controller and the rule as in the service around the
 * real institute check; the stored reports come from the test.
 */
class StudentReportListReadsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RULE = "studentAnalysis.reportsOfUser";
    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String LEARNER_ID = "learner-1";
    private static final String ROUTE = "/admin-core-service/v1/student-analysis/reports/user/" + LEARNER_ID;

    private static final SignedInCaller LEARNER = SignedInCaller.of(LEARNER_ID).with(HERE, "STUDENT").selecting(HERE);

    /** Staff of the institute the request is made in, under a role name the route lists. */
    private static final List<SignedInCaller> STAFF = List.of(
            SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE),
            SignedInCaller.of("staff-2").with(HERE, "TEACHER").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "EVALUATOR").selecting(HERE),
            SignedInCaller.of("staff-4").with(HERE, "COURSE_CREATOR").selecting(HERE),
            SignedInCaller.of("staff-5").with(HERE, "STUDENT", "ADMIN").selecting(HERE));
    /** Enrolled as a learner too; EVALUATOR is a role only an admin gives. */
    private static final SignedInCaller EVALUATOR_WHO_IS_ENROLLED =
            SignedInCaller.of("staff-6").with(HERE, "STUDENT", "EVALUATOR").selecting(HERE);

    /** A learner of the institute whose account also carries TEACHER: a listed role name, and not staff. */
    private static final SignedInCaller LEARNER_WITH_TEACHER =
            SignedInCaller.of("learner-3").with(HERE, "STUDENT", "TEACHER").selecting(HERE);

    /** Not the learner, and under no role name the route lists. */
    private static final List<SignedInCaller> NOT_LISTED = List.of(
            SignedInCaller.of("learner-2").with(HERE, "STUDENT").selecting(HERE),
            SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE),
            SignedInCaller.of("staff-7").with(HERE, "COUNSELLOR").selecting(HERE),
            SignedInCaller.of("staff-8").with(HERE, "MENTOR").selecting(HERE),
            SignedInCaller.of("staff-9").with(HERE, "BRANCH HEAD").selecting(HERE),
            SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(null));

    /** The institute check of the service, counting what a request asks of it. */
    private static final class CountingValidator extends ValidatorWithRoleLookup {
        private int staffTests;
        private int roleLookups;
        private int settingLookups;

        void reset() {
            staffTests = 0;
            roleLookups = 0;
            settingLookups = 0;
        }

        /** Staff tests, role lookups at auth_service, reads of the institute's settings. */
        List<Integer> asked() {
            return List.of(staffTests, roleLookups, settingLookups);
        }

        @Override
        public boolean isStaffOfInstitute(CustomUserDetails user, String instituteId) {
            staffTests++;
            return super.isStaffOfInstitute(user, instituteId);
        }

        @Override
        protected Optional<Set<String>> activeRoleNamesAt(String instituteId, String userId) {
            roleLookups++;
            return super.activeRoleNamesAt(instituteId, userId);
        }

        @Override
        protected boolean learnersMayCreateCourses(String instituteId) {
            settingLookups++;
            return super.learnersMayCreateCourses(instituteId);
        }
    }

    private static final List<Integer> NOTHING = List.of(0, 0, 0);

    private final CountingValidator validator = new CountingValidator();
    private final Collaborators collaborators = Collaborators.of(StudentAnalysisController.class);
    private final StudentAnalysisProcessRepository reports = collaborators.get(StudentAnalysisProcessRepository.class);
    private final PersonReadRoutes routes = new PersonReadRoutes(validator, collaborators, StudentAnalysisController.class);

    @BeforeEach
    void setUp() {
        when(reports.findByUserIdAndStatusOrderByCreatedAtDesc(eq(LEARNER_ID), eq("COMPLETED"), any()))
                .thenAnswer(call -> page(stored(), call.getArgument(2)));
        when(reports.findByUserIdAndInstituteIdAndStatusOrderByCreatedAtDesc(eq(LEARNER_ID), any(), eq("COMPLETED"), any()))
                .thenAnswer(call -> page(stored().stream()
                        .filter(report -> report.getInstituteId().equals(call.getArgument(1))).toList(), call.getArgument(3)));
    }

    @AfterEach
    void tearDown() {
        routes.close();
    }

    /** The learner's completed reports: one made by each of two institutes. */
    private static List<StudentAnalysisProcess> stored() {
        List<StudentAnalysisProcess> stored = new ArrayList<>();
        for (String[] row : new String[][]{{"report-1", HERE}, {"report-2", ELSEWHERE}}) {
            StudentAnalysisProcess report = new StudentAnalysisProcess(LEARNER_ID, row[1],
                    LocalDate.of(2025, 1, 1), LocalDate.of(2025, 3, 31));
            report.setId(row[0]);
            report.setName("Term report " + row[0]);
            report.setStatus("COMPLETED");
            report.setReportVersion("v2");
            report.setCreatedAt(new Timestamp(1_700_000_000_000L));
            report.setUpdatedAt(new Timestamp(1_700_000_000_000L));
            stored.add(report);
        }
        return stored;
    }

    private static PageImpl<StudentAnalysisProcess> page(List<StudentAnalysisProcess> content, Pageable pageable) {
        return new PageImpl<>(content, pageable, content.size());
    }

    private Answer send(String mode, SignedInCaller caller) throws Exception {
        validator.knows(caller);
        validator.reset();
        return routes.send(mode, caller, StudentAnalysisController.class, get(ROUTE));
    }

    /** The ids of the reports an answer lists. */
    private static List<String> ids(Answer answer) throws Exception {
        assertEquals(200, answer.status(), answer.body());
        List<String> ids = new ArrayList<>();
        for (JsonNode report : JSON.readTree(answer.body()).get("reports")) {
            ids.add(report.get("process_id").asText());
        }
        return ids;
    }

    /** 403 with nothing in it, and no report was read. */
    private void assertRefused(Answer answer, String what) {
        assertEquals(403, answer.status(), what);
        assertEquals("", answer.body(), what);
        verifyNoInteractions(reports);
    }

    // ── the learner ────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a learner lists their own reports of every institute in every mode; the rule is not asked")
    void theLearnersOwnReports() throws Exception {
        for (String mode : MODES) {
            assertEquals(List.of("report-1", "report-2"), ids(send(mode, LEARNER)), mode);
            assertEquals(NOTHING, validator.asked(), mode);
            assertEquals(List.of(), routes.lines(), mode);
        }
    }

    // ── staff ──────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the institute in use list the reports that institute made, in every mode and without a line; the staff test costs no lookup")
    void staffOfTheInstituteInUse() throws Exception {
        for (SignedInCaller caller : STAFF) {
            assertEquals(List.of("report-1"), ids(send("off", caller)), caller.toString());
            assertEquals(NOTHING, validator.asked(), "off " + caller);
            for (String mode : CHECKING) {
                String what = mode + " " + caller;
                assertEquals(List.of("report-1"), ids(send(mode, caller)), what);
                verify(reports).findByUserIdAndInstituteIdAndStatusOrderByCreatedAtDesc(eq(LEARNER_ID), eq(HERE), any(), any());
                assertEquals(List.of(1, 0, 0), validator.asked(), what);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }

    @Test
    @DisplayName("staff who are enrolled as learners too are staff by a role an admin gave them: one role lookup")
    void staffWhoAreAlsoEnrolled() throws Exception {
        for (String mode : CHECKING) {
            assertEquals(List.of("report-1"), ids(send(mode, EVALUATOR_WHO_IS_ENROLLED)), mode);
            assertEquals(List.of(1, 1, 0), validator.asked(), mode);
            assertEquals(List.of(), routes.lines(), mode);
        }
    }

    @Test
    @DisplayName("staff of another institute list only what their own institute made, in every mode")
    void staffOfAnotherInstitute() throws Exception {
        SignedInCaller caller = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        for (String mode : MODES) {
            assertEquals(List.of("report-2"), ids(send(mode, caller)), mode);
            assertEquals(List.of(), routes.lines(), mode);
        }
    }

    @Test
    @DisplayName("a platform super admin under a listed role name lists every report in every mode; without one the answer is 403 in every mode")
    void aPlatformSuperAdmin() throws Exception {
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            SignedInCaller listed = SignedInCaller.of("platform-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
            SignedInCaller notListed = SignedInCaller.of("platform-1").selecting(HERE);
            for (String mode : MODES) {
                assertEquals(List.of("report-1", "report-2"), ids(send(mode, listed)), mode);
                assertEquals(NOTHING, validator.asked(), mode);
                assertEquals(List.of(), routes.lines(), mode);

                assertRefused(send(mode, notListed), mode);
                assertEquals(List.of(), routes.lines(), mode);
            }
        }
    }

    // ── a listed role name without being staff ─────────────────────────────────────────────

    @Test
    @DisplayName("off: a learner who also carries TEACHER lists another learner's reports, and nothing is asked of the institute check")
    void offAnswersByRoleName() throws Exception {
        assertEquals(List.of("report-1"), ids(send("off", LEARNER_WITH_TEACHER)));
        assertEquals(NOTHING, validator.asked());
        assertEquals(List.of(), routes.lines());
    }

    @Test
    @DisplayName("log: the same answer as with the switch off, and one line")
    void logAnswersAsOffAndWritesTheLine() throws Exception {
        Answer whenOff = send("off", LEARNER_WITH_TEACHER);
        assertEquals(whenOff, send("log", LEARNER_WITH_TEACHER));
        assertEquals(List.of(refusal(RULE, "not_staff", LEARNER_WITH_TEACHER, "log")), routes.lines());
        assertEquals(List.of(1, 1, 1), validator.asked());
    }

    @Test
    @DisplayName("a service where the switch is not set answers as in log mode")
    void theSwitchIsLogUnlessItIsSet() throws Exception {
        assertEquals(List.of("report-1"), ids(send(null, LEARNER_WITH_TEACHER)));
        assertEquals(List.of(refusal(RULE, "not_staff", LEARNER_WITH_TEACHER, "log")), routes.lines());
    }

    @Test
    @DisplayName("enforce: 403 for a learner who also carries TEACHER, one line, and no report is read")
    void enforceRefusesALearnerWhoAlsoCarriesTeacher() throws Exception {
        assertRefused(send("enforce", LEARNER_WITH_TEACHER), "enforce");
        assertEquals(List.of(refusal(RULE, "not_staff", LEARNER_WITH_TEACHER, "enforce")), routes.lines());
    }

    @Test
    @DisplayName("an account with a learner role and TEACHER is staff where the institute does not let learners make courses")
    void aTeacherWhoIsAlsoEnrolled() throws Exception {
        validator.learnersCreateCourses(false);
        for (String mode : MODES) {
            assertEquals(List.of("report-1"), ids(send(mode, LEARNER_WITH_TEACHER)), mode);
            assertEquals(List.of(), routes.lines(), mode);
        }
    }

    // ── no listed role name ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("without a listed role name the answer for someone else's reports is 403 in every mode: the rule is not asked and writes nothing")
    void withoutAListedRoleName() throws Exception {
        for (String mode : MODES) {
            for (SignedInCaller caller : NOT_LISTED) {
                String what = mode + " " + caller;
                assertRefused(send(mode, caller), what);
                assertEquals(NOTHING, validator.asked(), what);
                assertEquals(List.of(), routes.lines(), what);
            }
        }
    }
}
