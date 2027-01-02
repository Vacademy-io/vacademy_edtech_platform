package vacademy.io.admin_core_service.features.workflow.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.institute_learner.entity.StudentSessionInstituteGroupMapping;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionRepository;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.admin_core_service.features.workflow.engine.action.ActivateEnrollmentProcessorStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.action.DataProcessorStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.entity.WorkflowSchedule;
import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowScheduleService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** SCHEDULE_TASK, UPDATE_RECORD and the ACTION that activates an enrolment change records of the workflow's institute. */
class OwnInstituteRecordStepsTest extends OwnInstituteTestBase {

    // ── SCHEDULE_TASK ─────────────────────────────────────────────────────────

    private final WorkflowScheduleService schedules = mock(WorkflowScheduleService.class);

    private Map<String, Object> schedule(String mode, String workflowId, boolean dryRun) {
        when(schedules.createSchedule(any())).thenAnswer(call -> call.getArgument(0));
        Map<String, Object> context = context(OWN);
        context.put("dryRun", dryRun);
        return new ScheduleTaskNodeHandler(json, schedules, guard(mode))
                .handle(context, "{\"delayDuration\":\"PT1H\",\"workflowId\":\"" + workflowId + "\"}", Map.of(), 0);
    }

    @Test
    void aWorkflowOfAnotherInstituteIsScheduledInLogModeAndNotWhenEnforced() {
        for (String mode : MODES) {
            for (boolean dryRun : new boolean[] {false, true}) {
                Map<String, Object> result = schedule(mode, "other-wf", dryRun);
                if ("enforce".equals(mode)) {
                    assertEquals(Map.of("error", otherRecord("workflowId")), result);
                    assertFailedInTheRunLog(otherRecord("workflowId"));
                } else {
                    assertEquals("other-wf", result.get("targetWorkflowId"), mode);
                }
                verify(schedules, times("enforce".equals(mode) || dryRun ? 0 : 1)).createSchedule(any());
                assertLine(mode, "SCHEDULE_TASK", "workflowId", "workflowId");
                startAgain();
                clearInvocations(schedules);
            }
        }
    }

    @Test
    void aWorkflowOfTheSameInstituteIsScheduledInEveryMode() {
        for (String mode : MODES) {
            for (String workflowId : List.of("wf-2", "wf-1", "")) {
                assertNull(schedule(mode, workflowId, false).get("error"), mode);
                ArgumentCaptor<WorkflowSchedule> created = ArgumentCaptor.forClass(WorkflowSchedule.class);
                verify(schedules).createSchedule(created.capture());
                assertEquals(workflowId.isEmpty() ? "wf-1" : workflowId, created.getValue().getWorkflowId());
                // The running workflow's own institute is known.
                verify(records, times("wf-2".equals(workflowId) && !"off".equals(mode) ? 1 : 0))
                        .ofOtherInstitutes(eq(Kind.WORKFLOW), anyCollection(), anyString());
                startAgain();
                clearInvocations(schedules);
            }
        }
        assertEquals(List.of(), lines());
    }

    // ── UPDATE_RECORD ─────────────────────────────────────────────────────────

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);

    private Map<String, Object> update(String mode, String set, String where) {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        Map<String, Object> context = context(OWN);
        context.put("branch", OTHER);
        return new UpdateRecordNodeHandler(json, spel, jdbc, guard(mode)).handle(context,
                "{\"table\":\"student_session\",\"operation\":\"UPDATE\",\"set\":" + set + ",\"where\":" + where + "}", Map.of(), 0);
    }

    private String statement(MapSqlParameterSource[] parameters) {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> given = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), given.capture());
        parameters[0] = given.getValue();
        return sql.getValue();
    }

    @Test
    void aRowNamedWithAnotherInstituteIsUpdatedInLogModeAndNotWhenEnforced() {
        Map<String, String[]> named = Map.of(
                "where", new String[] {"{\"status\":\"DONE\"}", "{\"id\":\"row-1\",\"institute_id\":\"inst-2\"}"},
                "set", new String[] {"{\"Institute_Id\":\"#ctx['branch']\"}", "{\"id\":\"row-1\"}"});
        named.forEach((part, setAndWhere) -> {
            for (String mode : MODES) {
                Map<String, Object> result = update(mode, setAndWhere[0], setAndWhere[1]);
                if ("enforce".equals(mode)) {
                    assertEquals(Map.of("error", OTHER_INSTITUTE), result);
                    verifyNoInteractions(jdbc);
                    assertFailedInTheRunLog(OTHER_INSTITUTE);
                } else {
                    assertEquals(1, result.get("rowsUpdated"), mode);
                    assertFalse(statement(new MapSqlParameterSource[1]).contains("own_institute"), mode);
                }
                assertLine(mode, "UPDATE_RECORD", part, "instituteId");
                startAgain();
                clearInvocations(jdbc);
            }
        });
    }

    @Test
    void onlyRowsOfTheWorkflowsInstituteAreUpdatedWhenEnforced() {
        for (String mode : MODES) {
            for (String where : List.of("{\"id\":\"row-1\"}", "{\"id\":\"row-1\",\"institute_id\":\"inst-1\"}")) {
                assertEquals(1, update(mode, "{\"status\":\"DONE\"}", where).get("rowsUpdated"), mode);
                MapSqlParameterSource[] parameters = new MapSqlParameterSource[1];
                String ofTheStep = "UPDATE student_session SET status = :set_0 WHERE id = :where_0"
                        + (where.contains("institute_id") ? " AND institute_id = :where_1" : "");
                if ("enforce".equals(mode)) {
                    assertEquals(ofTheStep + " AND institute_id = :own_institute", statement(parameters));
                    assertEquals(OWN, parameters[0].getValue("own_institute"));
                } else {
                    assertEquals(ofTheStep, statement(parameters), mode);
                    assertFalse(parameters[0].hasValue("own_institute"), mode);
                }
                clearInvocations(jdbc);
            }
        }
        assertEquals(List.of(), lines());
    }

    // ── ACTION: ACTIVATE_ENROLLMENT ───────────────────────────────────────────

    private final StudentSessionRepository enrolments = mock(StudentSessionRepository.class);
    private final DynamicNotificationService notifications = mock(DynamicNotificationService.class);

    @BeforeEach
    void thePersonHasAnAbandonedCart() {
        when(enrolments.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private Map<String, Object> activate(String mode, String from, String to, String rowOf, String sender) {
        StudentSessionInstituteGroupMapping row = new StudentSessionInstituteGroupMapping();
        row.setId("row-1");
        if (rowOf != null) {
            Institute institute = new Institute();
            institute.setId(rowOf);
            row.setInstitute(institute);
        }
        when(enrolments.findByUserAndPackageSessionAndDestinationAndTypeAndStatus(
                eq("user-1"), eq(from), eq(to), anyString(), anyString())).thenReturn(List.of(row));
        AuthService auth = mock(AuthService.class);
        UserDTO user = new UserDTO();
        user.setId("user-1");
        when(auth.getUserByMobileNumber("910000000001")).thenReturn(user);
        PackageSessionRepository batches = mock(PackageSessionRepository.class);
        when(batches.findById(to)).thenReturn(Optional.of(new PackageSession()));
        EnrollInviteRepository invites = mock(EnrollInviteRepository.class);
        when(invites.findLatestForPackageSessionWithFilters(any(), any(), any(), any())).thenReturn(Optional.empty());

        ActivateEnrollmentProcessorStrategy action = new ActivateEnrollmentProcessorStrategy();
        ReflectionTestUtils.setField(action, "authService", auth);
        ReflectionTestUtils.setField(action, "studentSessionRepository", enrolments);
        ReflectionTestUtils.setField(action, "packageSessionRepository", batches);
        ReflectionTestUtils.setField(action, "userPlanRepository", mock(UserPlanRepository.class));
        ReflectionTestUtils.setField(action, "dynamicNotificationService", notifications);
        ReflectionTestUtils.setField(action, "enrollInviteRepository", invites);
        ReflectionTestUtils.setField(action, "instituteGuard", guard(mode));
        DataProcessorStrategyRegistry registry = mock(DataProcessorStrategyRegistry.class);
        when(registry.getStrategy("ACTIVATE_ENROLLMENT")).thenReturn(action);

        Map<String, Object> context = context(OWN);
        context.put("phone_number", "910000000001");
        context.put("package_session_id", from);
        context.put("destination_package_session_id", to);
        context.put("instituteIdForWhatsapp", sender);
        return new ActionNodeHandler(json, registry, runLog)
                .handle(context, "{\"dataProcessor\":\"ACTIVATE_ENROLLMENT\",\"config\":{}}", Map.of(), 0);
    }

    private void assertActivatedUnlessEnforced(String from, String to, String rowOf, String sender,
                                               String what, String param, String sentence) {
        for (String mode : MODES) {
            Map<String, Object> result = activate(mode, from, to, rowOf, sender);
            if ("enforce".equals(mode)) {
                assertEquals(Map.of("success", false, "error", sentence), result);
                verify(enrolments, never()).save(any());
                verifyNoInteractions(notifications);
                assertFailedInTheRunLog(sentence);
            } else {
                assertActivated(mode, result, rowOf == null ? sender : rowOf);
            }
            assertLine(mode, "ACTION", what, param);
            nextMode();
        }
    }

    private void assertActivated(String mode, Map<String, Object> result, String notifiedFor) {
        assertEquals(true, result.get("success"), mode);
        verify(enrolments, times(2)).save(any());
        verify(notifications).sendDynamicNotification(any(), anyString(), eq(notifiedFor), any(), any(), any());
        verify(runLog).completeNodeExecution(eq("log-1"), eq(ExecutionLogStatus.SUCCESS), any(), eq(null));
    }

    private void nextMode() {
        startAgain();
        clearInvocations(enrolments, notifications);
    }

    @Test
    void anEnrolmentOfAnotherInstituteIsActivatedInLogModeAndNotWhenEnforced() {
        assertActivatedUnlessEnforced("other-ps", "ps-2", OWN, null,
                "ACTIVATE_ENROLLMENT", "package_session_id", otherRecord("package_session_id"));
        assertActivatedUnlessEnforced("ps-1", "other-ps", OWN, null,
                "ACTIVATE_ENROLLMENT", "destination_package_session_id", otherRecord("destination_package_session_id"));
        // The row of a batch that is linked to two institutes.
        assertActivatedUnlessEnforced("ps-1", "ps-2", OTHER, null,
                "ACTIVATE_ENROLLMENT", "phone_number", otherRecord("phone_number"));
        // A row without an institute: the welcome message goes out for the one the context names.
        assertActivatedUnlessEnforced("ps-1", "ps-2", null, OTHER,
                "instituteIdForWhatsapp", "instituteId", OTHER_INSTITUTE);
    }

    @Test
    void anEnrolmentOfTheWorkflowsInstituteIsActivatedInEveryMode() {
        for (String mode : MODES) {
            assertActivated(mode, activate(mode, "ps-1", "ps-2", OWN, null), OWN);
            nextMode();
            assertActivated(mode, activate(mode, "ps-1", "ps-2", null, OWN), OWN);
            nextMode();
        }
        assertEquals(List.of(), lines());
        // Both batches in one look.
        activate("enforce", "ps-1", "ps-2", OWN, null);
        verify(records).ofOtherInstitutes(eq(Kind.PACKAGE_SESSION), anyCollection(), eq(OWN));
    }
}
