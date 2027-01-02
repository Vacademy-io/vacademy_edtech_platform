package vacademy.io.assessment_service.features.learner_assessment.manager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.BeanUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.announcement.service.AnnouncementService;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.assessment.service.AttemptDataParserService;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.dto.response.AssessmentRestartResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.response.LearnerUpdateStatusResponse;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentLLMAnalyticsService;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptAfterHandIn;
import vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService;
import vacademy.io.assessment_service.features.learner_assessment.service.StoredPaperMarksJob;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * A save or a restart that has read the attempt and is about to write it when another request
 * hands the paper in. The row is held in memory: every request works on a copy of its own, and
 * the statements write to the row where their conditions hold. HandedInPaperDbTest shows the same
 * overlaps on a database.
 */
class HandInDuringASaveTest {

    private static final String EARLIER = paper("earlier");
    private static final String LATE = paper("late");
    private static final String HANDED_IN = paper("handed in");
    private static final String SAVED = "200 saved minutes=60 announcements=[] duration=[] control=[]";
    private static final String RESTART_REFUSED = "VacademyException: Failed To Restart: Assessment Already Ended";

    private static String paper(String answers) {
        return "{\"clientLastSync\":\"2026-11-05T08:30:15.250Z\",\"answers\":\"" + answers + "\"}";
    }

    /** One attempt with its row, and the learner's requests for it. */
    private static final class Exam {
        private final StudentAttempt row = new StudentAttempt();
        private final StudentAttemptRepository attempts = mock(StudentAttemptRepository.class);
        private final StudentAttemptService service = spy(new StudentAttemptService());
        private final LearnerAssessmentAttemptStatusManager manager = new LearnerAssessmentAttemptStatusManager();
        private final CustomUserDetails learner = mock(CustomUserDetails.class);
        /** The copy of the request that is running. */
        private StudentAttempt session;
        /** Happens once, between the read and the write of a request. */
        private Runnable meanwhile;

        Exam(String mode, String status) {
            when(learner.getUserId()).thenReturn("learner");
            Assessment assessment = new Assessment();
            assessment.setId("test");
            assessment.setEvaluationType("AUTO");
            assessment.setDurationDistribution("ASSESSMENT");
            AssessmentUserRegistration registration = new AssessmentUserRegistration();
            registration.setId("registration");
            registration.setUserId("learner");
            registration.setAssessment(assessment);
            row.setId("a");
            row.setRegistration(registration);
            row.setStatus(status);
            row.setMaxTime(60);
            row.setStartTime(new Date());
            row.setServerLastSync(new Date(0));
            row.setAttemptData("{}");

            when(attempts.findById("a")).thenAnswer(call -> {
                if (session == null) {
                    session = new StudentAttempt();
                    BeanUtils.copyProperties(row, session);
                }
                return Optional.of(session);
            });
            when(attempts.save(any())).thenAnswer(call -> {
                whatHappensMeanwhile();
                BeanUtils.copyProperties(call.<StudentAttempt>getArgument(0), row);
                return call.getArgument(0);
            });
            when(attempts.updatePaperWhileRunning(any(), any(), any(), any())).thenAnswer(call -> {
                whatHappensMeanwhile();
                return row.getSubmitTime() == null && !"ENDED".equals(row.getStatus()) ? write(call.getArguments()) : 0;
            });
            when(attempts.updatePaperUntilHandedIn(any(), any(), any(), any())).thenAnswer(call -> {
                whatHappensMeanwhile();
                return row.getSubmitTime() == null ? write(call.getArguments()) : 0;
            });
            AttemptDataParserService parser = new AttemptDataParserService();
            AnnouncementService announcements = mock(AnnouncementService.class);
            when(announcements.createBasicLevelAnnouncementDto(any())).thenReturn(List.of());
            ReflectionTestUtils.setField(service, "studentAttemptRepository", attempts);
            doReturn(CompletableFuture.completedFuture(null)).when(service)
                    .updateStudentAttemptWithTotalAfterMarksCalculationAsync(any());
            doReturn(CompletableFuture.completedFuture(null)).when(service)
                    .updateStudentAttemptResultAfterMarksCalculationAsync(any());

            RestartAssessmentService restarts = new RestartAssessmentService();
            AttemptAfterHandIn rule = new AttemptAfterHandIn(mode);
            ReflectionTestUtils.setField(restarts, "studentAttemptService", service);
            ReflectionTestUtils.setField(restarts, "attemptDataParserService", parser);
            ReflectionTestUtils.setField(restarts, "attemptAfterHandIn", rule);
            manager.attemptAfterHandIn = rule;
            manager.studentAttemptRepository = attempts;
            manager.studentAttemptService = service;
            manager.attemptDataParserService = parser;
            manager.announcementService = announcements;
            manager.restartAssessmentService = restarts;
            manager.learnerAssessmentAttemptStartManager = mock(LearnerAssessmentAttemptStartManager.class);
            manager.examInterfaceService = mock(ExamInterfaceService.class);
            manager.aiEvaluationSubmissionEnqueuer = mock(AiEvaluationSubmissionEnqueuer.class);
            manager.assessmentLLMAnalyticsService = mock(AssessmentLLMAnalyticsService.class);
            manager.assessmentWorkflowEventPublisher = mock(AssessmentWorkflowEventPublisher.class);
            manager.typedAnswerEvaluation = mock(TypedAnswerEvaluation.class);
            manager.storedPaperMarksJob = mock(StoredPaperMarksJob.class);
        }

        private void whatHappensMeanwhile() {
            Runnable now = meanwhile;
            meanwhile = null;
            if (now != null) {
                now.run();
            }
        }

        private int write(Object[] columns) {
            row.setAttemptData((String) columns[1]);
            row.setServerLastSync((Date) columns[2]);
            row.setClientLastSync((Date) columns[3]);
            return 1;
        }

        private String request(Supplier<ResponseEntity<?>> work) {
            StudentAttempt around = session;
            session = null;
            try {
                ResponseEntity<?> response = work.get();
                return response.getStatusCode().value() + " " + text(response.getBody());
            } catch (RuntimeException e) {
                return e.getClass().getSimpleName() + ": " + e.getMessage();
            } finally {
                session = around;
            }
        }

        private static String text(Object body) {
            if (body instanceof LearnerUpdateStatusResponse saved) {
                return "saved minutes=" + saved.getMaxTimeMinutes() + " announcements=" + saved.getAnnouncements()
                        + " duration=" + saved.getDuration() + " control=" + saved.getControl();
            }
            return body instanceof AssessmentRestartResponse reopened ? "reopened " + reopened.getAttemptDataJson()
                    : String.valueOf(body);
        }

        String save(String paper) {
            return request(() -> manager.updateLearnerStatus(learner, "test", "a",
                    new AssessmentAttemptUpdateRequest(paper, null)));
        }

        String restart(String paper) {
            return request(() -> manager.restartAssessment(learner, "test", "a",
                    new AssessmentAttemptUpdateRequest(paper, null)));
        }

        String handIn(String paper) {
            return request(() -> manager.submitAssessment(learner, "test", "a",
                    new AssessmentAttemptUpdateRequest(paper, null)));
        }

        /** The next write of a request finds the paper handed in. */
        void handedInMeanwhile() {
            meanwhile = () -> assertThat(handIn(HANDED_IN)).isEqualTo("200 Done");
        }

        String stored() {
            return "status=" + row.getStatus() + " attempt_data=" + row.getAttemptData() + " submit_data="
                    + row.getSubmitData() + " handed_in=" + row.getSubmitTime() + " result=" + row.getResultStatus()
                    + " server_sync=" + row.getServerLastSync() + " client_sync=" + row.getClientLastSync();
        }

        void assertHandedIn(String at) {
            assertThat(meanwhile).as(at + ": the request came to its write").isNull();
            assertThat(row.getStatus()).as(at).isEqualTo("ENDED");
            assertThat(row.getAttemptData()).as(at).isEqualTo(HANDED_IN);
            assertThat(row.getSubmitData()).as(at).isEqualTo(HANDED_IN);
            assertThat(row.getSubmitTime()).as(at).isNotNull();
            assertThat(row.getResultStatus()).as(at).isEqualTo("PENDING");
        }

        /** The calls that store the attempt or start the marks of a save. */
        Map<String, Long> writes() {
            Map<String, Long> writes = new TreeMap<>();
            for (Object asked : new Object[] {attempts, service}) {
                mockingDetails(asked).getInvocations().forEach(call -> {
                    String name = call.getMethod().getName();
                    if (List.of("save", "updatePaperWhileRunning", "updatePaperUntilHandedIn",
                            "updateStudentAttemptWithTotalAfterMarksCalculationAsync").contains(name)) {
                        writes.merge(name, 1L, Long::sum);
                    }
                });
            }
            return writes;
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    void aSaveOfARunningAttemptThatIsOvertakenStoresNothingAndIsAnsweredLikeEverySave(String mode) {
        Exam exam = new Exam(mode, "LIVE");
        assertThat(exam.save(EARLIER)).isEqualTo(SAVED);

        exam.handedInMeanwhile();
        assertThat(exam.save(LATE)).isEqualTo(SAVED);

        exam.assertHandedIn(mode);
        // Two saves came to their write, one of them started a marks job; the row was saved by the hand-in only.
        assertThat(exam.writes()).isEqualTo(Map.of("updatePaperWhileRunning", 2L, "save", 1L,
                "updateStudentAttemptWithTotalAfterMarksCalculationAsync", 1L));
    }

    @Test
    void inEnforceModeAnOvertakenSaveAndALaterOneAreTheSameForTheApp() {
        for (String status : new String[] {"LIVE", "ENDED"}) {
            Exam exam = new Exam("enforce", status);
            exam.handedInMeanwhile();
            String overtaken = exam.save(LATE);
            exam.assertHandedIn(status);
            String afterTheHandIn = exam.stored();
            Map<String, Long> writes = exam.writes();

            assertThat(exam.save(LATE)).as(status).isEqualTo(overtaken).isEqualTo(SAVED);

            assertThat(exam.stored()).as(status).isEqualTo(afterTheHandIn);
            assertThat(exam.writes()).as(status).isEqualTo(writes)
                    .doesNotContainKey("updateStudentAttemptWithTotalAfterMarksCalculationAsync");
        }
    }

    @Test
    void anAttemptTheClockHasEndedIsSavedByOneWriteInEveryMode() {
        for (String mode : new String[] {"off", "log", "enforce"}) {
            Exam exam = new Exam(mode, "ENDED");

            assertThat(exam.save(LATE)).as(mode).isEqualTo(SAVED);

            assertThat(exam.row.getAttemptData()).as(mode).isEqualTo(LATE);
            assertThat(exam.row.getServerLastSync()).as(mode).isCloseTo(new Date(), 10_000);
            assertThat(exam.row.getClientLastSync()).as(mode).isNotNull();
            assertThat(exam.row.getStatus()).as(mode).isEqualTo("ENDED");
            assertThat(exam.row.getSubmitTime()).as(mode).isNull();
            assertThat(exam.writes()).as(mode).isEqualTo(
                    Map.of("enforce".equals(mode) ? "updatePaperUntilHandedIn" : "save", 1L,
                            "updateStudentAttemptWithTotalAfterMarksCalculationAsync", 1L));
        }
    }

    @Test
    void aRestartThatIsOvertakenIsRefusedLikeALaterOneInEnforceMode() {
        Exam exam = new Exam("enforce", "LIVE");
        exam.handedInMeanwhile();
        assertThat(exam.restart(LATE)).isEqualTo(RESTART_REFUSED);
        exam.assertHandedIn("enforce");
        String afterTheHandIn = exam.stored();

        assertThat(exam.restart(LATE)).isEqualTo(RESTART_REFUSED);
        assertThat(exam.stored()).isEqualTo(afterTheHandIn);
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log"})
    void aRestartThatIsOvertakenIsAnsweredWithItsPaperInTheOtherModesAndStoresNothing(String mode) {
        Exam exam = new Exam(mode, "LIVE");
        exam.handedInMeanwhile();
        assertThat(exam.restart(LATE)).isEqualTo("200 reopened " + LATE);
        exam.assertHandedIn(mode);
        // A later one is refused in every mode: the attempt has ended.
        assertThat(exam.restart(LATE)).isEqualTo(RESTART_REFUSED);
        exam.assertHandedIn(mode);
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "log", "enforce"})
    void aRestartOfARunningAttemptIsStoredAndAnsweredInEveryMode(String mode) {
        Exam exam = new Exam(mode, "LIVE");
        assertThat(exam.restart(LATE)).isEqualTo("200 reopened " + LATE);
        assertThat(exam.row.getAttemptData()).isEqualTo(LATE);
        assertThat(exam.row.getStatus()).isEqualTo("LIVE");
        assertThat(exam.writes()).isEqualTo(Map.of("updatePaperWhileRunning", 1L));
    }
}
