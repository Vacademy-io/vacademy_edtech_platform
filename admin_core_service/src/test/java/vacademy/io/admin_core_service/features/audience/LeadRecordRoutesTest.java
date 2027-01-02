package vacademy.io.admin_core_service.features.audience;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.audience.controller.AudienceController;
import vacademy.io.admin_core_service.features.audience.controller.LeadFollowupController;
import vacademy.io.admin_core_service.features.audience.controller.LeadStatusController;
import vacademy.io.admin_core_service.features.audience.controller.LeadTierController;
import vacademy.io.admin_core_service.features.audience.dto.LeadDetailDTO;
import vacademy.io.admin_core_service.features.audience.dto.LeadFollowupDto;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.entity.LeadTier;
import vacademy.io.admin_core_service.features.audience.service.AdmissionCourseRuleService;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.audience.service.LeadFollowupService;
import vacademy.io.admin_core_service.features.audience.service.LeadRecordGuard;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;
import vacademy.io.admin_core_service.features.audience.service.LeadTierService;
import vacademy.io.admin_core_service.features.audience.service.ManualLeadOwnerGuard;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The lead routes that name one lead, list, follow-up, status or tier, for each value of
 * security.lead-record.mode: who may use them, whether the request reaches the service behind the
 * route, and which line is written.
 */
class LeadRecordRoutesTest extends LeadRecordRule {

    private static final String AUDIENCE = "/admin-core-service/v1/audience";
    private static final String FOLLOWUP = "/admin-core-service/v1/lead-followup";
    private static final String STATUS = "/admin-core-service/v1/lead-status";
    private static final String TIER = "/admin-core-service/v1/lead-tier";
    private static final String REFUSED = "Only staff of the institute this record belongs to can do this";

    private final Collaborators collaborators = mocksFor(AudienceController.class, LeadStatusController.class,
            LeadTierController.class, LeadFollowupController.class);
    private final AudienceService audiences = collaborators.get(AudienceService.class);
    private final LeadStatusService statuses = collaborators.get(LeadStatusService.class);
    private final LeadTierService tiers = collaborators.get(LeadTierService.class);
    private final LeadFollowupService followups = collaborators.get(LeadFollowupService.class);

    /** A request about the record with this id. */
    private interface To {
        MockHttpServletRequestBuilder record(String id) throws Exception;
    }

    /**
     * @param word   what the lines of the route carry
     * @param lookup how the institute of its record is read
     * @param went   what the route does with the record when the request goes on
     * @param counts the end of the line of a request with many records
     */
    private record Route(String word, Class<?> controller, To to, Consumer<RecordInstituteResolver> lookup,
                         Consumer<String> went, String counts) {
        Route(String word, Class<?> controller, To to, Consumer<RecordInstituteResolver> lookup, Consumer<String> went) {
            this(word, controller, to, lookup, went, "");
        }

        @Override
        public String toString() {
            return word;
        }
    }

    private static final Consumer<RecordInstituteResolver> LEAD = records -> records.institutesByLead(List.of("record-1"));
    private static final Consumer<RecordInstituteResolver> LIST = records -> records.institutesByAudience(List.of("record-1"));
    private static final Consumer<RecordInstituteResolver> FOLLOW_UP = records -> records.institutesByLeadFollowup(List.of("record-1"));

    private final List<Route> routes = List.of(
            new Route("lead", AudienceController.class, id -> get(AUDIENCE + "/lead/" + id), LEAD,
                    id -> verify(audiences).getLeadById(id)),
            new Route("score", AudienceController.class, id -> get(AUDIENCE + "/lead/" + id + "/score"), LEAD,
                    id -> verify(audiences).getLeadScore(id)),
            new Route("manual_score", AudienceController.class,
                    id -> body(put(AUDIENCE + "/lead/" + id + "/score/manual"), Map.of("score", 75)), LEAD,
                    id -> verify(audiences).setManualScore(eq(id), eq(75), any(), any())),
            new Route("send", AudienceController.class,
                    id -> body(post(AUDIENCE + "/campaign/" + id + "/send"), Map.of("channel", "EMAIL")), LIST,
                    id -> verify(audiences).sendAudienceMessage(argThat(sent -> id.equals(sent.getAudienceId())))),
            new Route("communications", AudienceController.class,
                    id -> get(AUDIENCE + "/campaign/" + id + "/communications"), LIST,
                    id -> verify(audiences).getCommunications(id, 0, 20)),
            new Route("recalculate_scores", AudienceController.class,
                    id -> post(AUDIENCE + "/campaign/" + id + "/recalculate-scores"), LIST,
                    id -> verify(audiences).recalculateScoresForAudience(id)),
            new Route("enquiries", AudienceController.class,
                    id -> body(post(AUDIENCE + "/enquiries"), Map.of("audience_id", id)), LIST,
                    id -> verify(audiences).getEnquiriesWithResponses(argThat(filter -> id.equals(filter.getAudienceId())))),
            new Route("submit", AudienceController.class,
                    id -> body(post(AUDIENCE + "/lead/submit"), Map.of("audience_id", id)), LIST,
                    id -> verify(audiences).submitLead(argThat(lead -> id.equals(lead.getAudienceId())))),
            new Route("bulk_submit", AudienceController.class,
                    id -> body(post(AUDIENCE + "/lead/bulk-submit"), Map.of("audience_id", id,
                            "rows", List.of(Map.of("source_type", "A"), Map.of("source_type", "B")))), LIST,
                    id -> verify(audiences).bulkSubmitLead(argThat(leads -> leads.getRows().size() == 2)), " outside=1 of=1"),
            new Route("walk_in", AudienceController.class,
                    id -> body(post(AUDIENCE + "/walk-in/submit"), Map.of("audience_id", id)), LIST,
                    id -> verify(audiences).submitWalkIn(argThat(lead -> id.equals(lead.getAudienceId())), any())),
            new Route("status_update", LeadStatusController.class,
                    id -> body(put(STATUS + "/" + id), Map.of("label", "New label")),
                    records -> records.institutesByLeadStatus(List.of("record-1")),
                    id -> verify(statuses).update(eq(id), any(), any())),
            new Route("status_delete", LeadStatusController.class, id -> delete(STATUS + "/" + id),
                    records -> records.institutesByLeadStatus(List.of("record-1")),
                    id -> verify(statuses).deactivate(eq(id), any())),
            new Route("status_of_lead", LeadStatusController.class,
                    id -> post(STATUS + "/lead/" + id).param("statusId", "status-1"), LEAD,
                    id -> verify(statuses).changeLeadStatus(eq(id), eq("status-1"), any(), eq("MANUAL"))),
            new Route("tier_update", LeadTierController.class,
                    id -> body(put(TIER + "/" + id), Map.of("label", "New label")),
                    records -> records.institutesByLeadTier(List.of("record-1")),
                    id -> verify(tiers).update(eq(id), any(), eq(false), any())),
            new Route("tier_delete", LeadTierController.class, id -> delete(TIER + "/" + id),
                    records -> records.institutesByLeadTier(List.of("record-1")),
                    id -> verify(tiers).deactivate(eq(id), any())),
            new Route("followup_create", LeadFollowupController.class,
                    id -> body(post(FOLLOWUP), Map.of("audience_response_id", id, "content", "Call back")), LEAD,
                    id -> verify(followups).create(argThat(added -> id.equals(added.getAudienceResponseId())), any(), eq(true))),
            new Route("followup_list", LeadFollowupController.class, id -> get(FOLLOWUP + "/" + id), LEAD,
                    id -> verify(followups).listForLead(eq(id), any())),
            new Route("followup_update", LeadFollowupController.class,
                    id -> body(put(FOLLOWUP + "/" + id), Map.of("content", "Call back")), FOLLOW_UP,
                    id -> verify(followups).update(eq(id), any(), any())),
            new Route("followup_close", LeadFollowupController.class,
                    id -> body(put(FOLLOWUP + "/" + id + "/close"), Map.of("closer_reason", "Done")), FOLLOW_UP,
                    id -> verify(followups).close(eq(id), any(), any())));

    @BeforeEach
    void setUp() {
        when(audiences.getLeadById(any())).thenAnswer(call ->
                LeadDetailDTO.builder().responseId(call.getArgument(0)).build());
        when(statuses.update(any(), any(), any())).thenAnswer(call -> LeadStatus.builder().id(call.getArgument(0)).build());
        when(tiers.update(any(), any(), anyBoolean(), any())).thenAnswer(call -> LeadTier.builder().id(call.getArgument(0)).build());
        when(followups.create(any(), any(), anyBoolean())).thenAnswer(call -> LeadFollowupDto.builder().id("followup-1").build());
    }

    @Override
    Collaborators collaborators() {
        return collaborators;
    }

    @Override
    Class<?>[] started() {
        return new Class<?>[]{AudienceController.class, LeadStatusController.class, LeadTierController.class,
                LeadFollowupController.class};
    }

    private Answer send(String mode, SignedInCaller caller, Route route, String record) throws Exception {
        return send(mode, caller, route.controller(), route.to().record(record));
    }

    /** Every mode gives the same answer, uses the record and writes no line. */
    private void inside(Route route, SignedInCaller caller, String record) throws Exception {
        for (String mode : MODES) {
            assertEquals(200, send(mode, caller, route, record).status(), route + " " + mode + " " + caller);
            route.went().accept(record);
            assertLines(route + " " + mode + " " + caller);
        }
    }

    /** off and log answer the same and use the record, log with the line; enforce answers 403 and touches nothing. */
    private void outside(Route route, SignedInCaller caller, String record, String line) throws Exception {
        Answer answer = send("off", caller, route, record);
        assertEquals(200, answer.status(), route + " off " + caller);
        route.went().accept(record);
        assertLines(route + " off " + caller);

        assertEquals(answer, send("log", caller, route, record), route + " log " + caller);
        route.went().accept(record);
        assertLines(route + " log " + caller, line + "log" + route.counts());

        Answer refused = send("enforce", caller, route, record);
        assertEquals(403, refused.status(), route + " enforce " + caller);
        assertEquals(REFUSED, refused.sentence());
        verifyNoInteractions(collaborators.mocks());
        assertLines(route + " enforce " + caller, line + "enforce" + route.counts());
    }

    // ── who may use a record ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the record's institute use every route, with it, another one or none selected")
    void staffOfItsInstitute() throws Exception {
        for (Route route : routes) {
            for (SignedInCaller staff : STAFF_HERE) {
                inside(route, staff, "record-1");
            }
        }
    }

    @Test
    @DisplayName("anyone who does not work in the record's institute is outside the rule on every route")
    void anyoneElse() throws Exception {
        for (Route route : routes) {
            for (SignedInCaller other : NOT_STAFF_HERE) {
                outside(route, other, "record-1", line(route.word(), other, HERE, "not_staff"));
            }
        }
    }

    @Test
    @DisplayName("a platform super admin uses every record; the same account off the list does not")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        for (Route route : routes) {
            try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
                inside(route, platform, "record-1");
                inside(route, platform, "record-of-none");
            }
            outside(route, platform, "record-1", line(route.word(), platform, HERE, "not_staff"));
        }
    }

    // ── the record itself ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a record that does not exist is left to the route in every mode")
    void aRecordThatDoesNotExist() throws Exception {
        for (Route route : routes) {
            inside(route, STAFF, "record-of-nobody");
            inside(route, NOT_STAFF_HERE.get(0), "record-of-nobody");
        }
    }

    @Test
    @DisplayName("a record that carries no institute is nobody's")
    void aRecordWithoutAnInstitute() throws Exception {
        for (Route route : routes) {
            outside(route, STAFF, "record-of-none", line(route.word(), STAFF, "-", "no_institute"));
        }
    }

    @Test
    @DisplayName("the institute is one lookup by the record's id, and none when the switch is off")
    void oneLookup() throws Exception {
        for (Route route : routes) {
            for (SignedInCaller caller : List.of(STAFF, NOT_STAFF_HERE.get(0))) {
                for (String mode : List.of("log", "enforce")) {
                    send(mode, caller, route, "record-1");
                    route.lookup().accept(verify(records));
                    verifyNoMoreInteractions(records);
                }
                send("off", caller, route, "record-1");
                verifyNoInteractions(records);
            }
        }
    }

    @Test
    @DisplayName("a lookup that fails: log mode changes no answer and writes its own line, enforce mode lets nothing through")
    void aFailedLookup() throws Exception {
        List<Answer> before = new ArrayList<>();
        for (Route route : routes) {
            before.add(send("log", STAFF, route, "record-1"));
        }
        IllegalStateException down = new IllegalStateException("down");
        doThrow(down).when(records).institutesByLead(any());
        doThrow(down).when(records).institutesByAudience(any());
        doThrow(down).when(records).institutesByLeadFollowup(any());
        doThrow(down).when(records).institutesByLeadStatus(any());
        doThrow(down).when(records).institutesByLeadTier(any());
        for (Route route : routes) {
            for (SignedInCaller caller : List.of(STAFF, NOT_STAFF_HERE.get(0))) {
                assertEquals(before.get(routes.indexOf(route)), send("log", caller, route, "record-1"));
                route.went().accept("record-1");
                assertLines(route + " log", "WARN LEAD_RECORD_CHECK_FAILED route=" + route.word()
                        + " mode=log error=IllegalStateException");

                assertNotEquals(200, send("enforce", caller, route, "record-1").status());
                verifyNoInteractions(collaborators.mocks());
                assertLines(route + " enforce");

                assertEquals(before.get(routes.indexOf(route)), send("off", caller, route, "record-1"));
                route.went().accept("record-1");
                assertLines(route + " off");
            }
        }
    }

    // ── an institute the request itself names ──────────────────────────────────────────────

    @Test
    @DisplayName("sending to a list and adding a follow-up: the institute the body gives is asked too")
    void theInstituteTheBodyGives() throws Exception {
        SignedInCaller both = STAFF.with(ELSEWHERE, "COUNSELLOR");
        SignedInCaller learnerThere = SignedInCaller.of("staff-4").with(HERE, "ADMIN").with(ELSEWHERE, "STUDENT").selecting(HERE);
        for (Route named : List.of(
                new Route("send", AudienceController.class, institute -> body(post(AUDIENCE + "/campaign/record-1/send"),
                        Map.of("channel", "EMAIL", "institute_id", institute)), LIST,
                        institute -> verify(audiences).sendAudienceMessage(argThat(sent -> institute.equals(sent.getInstituteId())))),
                new Route("followup_create", LeadFollowupController.class, institute -> body(post(FOLLOWUP),
                        Map.of("audience_response_id", "record-1", "institute_id", institute)), LEAD,
                        institute -> verify(followups).create(argThat(added -> institute.equals(added.getInstituteId())), any(), eq(true))))) {
            inside(named, STAFF, HERE);
            inside(named, both, ELSEWHERE);
            inside(named, learnerThere, HERE);
            outside(named, learnerThere, ELSEWHERE, line(named.word(), learnerThere, ELSEWHERE, "not_staff"));
            // Outside of both: one line, with the record's institute.
            SignedInCaller nowhere = SignedInCaller.of("other-4").with("inst-third", "ADMIN").selecting("inst-third");
            outside(named, nowhere, ELSEWHERE, line(named.word(), nowhere, HERE, "not_staff"));

            send("log", learnerThere, named, ELSEWHERE);
            named.lookup().accept(verify(records));
            verifyNoMoreInteractions(records);
        }
    }

    @Test
    @DisplayName("completed follow-ups: staff of the institute the body names; without one the route answers with the caller's own")
    void completedFollowUps() throws Exception {
        Route completed = new Route("followup_completed", LeadFollowupController.class,
                institute -> body(post(FOLLOWUP + "/completed"), institute == null ? Map.of() : Map.of("institute_id", institute)),
                records -> { }, institute -> verify(followups).completed(any(), eq(institute), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), eq(false)));
        for (SignedInCaller staff : STAFF_HERE) {
            inside(completed, staff, HERE);
        }
        for (SignedInCaller other : NOT_STAFF_HERE) {
            outside(completed, other, HERE, line("followup_completed", other, HERE, "not_staff"));
            inside(completed, other, null);
        }
        verifyNoInteractions(records);
    }

    // ── many lists in one import ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("an import asks for the lists its rows go to, in one lookup, and is refused as a whole")
    void theListsOfAnImport() throws Exception {
        Route imported = new Route("bulk_submit", AudienceController.class, root -> body(post(AUDIENCE + "/lead/bulk-submit"),
                Map.of("audience_id", root, "rows", Arrays.asList(Map.of("audience_id", "record-1"), Map.of("source_type", "A"),
                        null, Map.of("audience_id", "record-1"), Map.of("audience_id", "record-of-nobody")))),
                records -> records.institutesByAudience(List.of("record-1", "record-2", "record-of-nobody")),
                root -> verify(audiences).bulkSubmitLead(argThat(leads -> leads.getRows().size() == 5)), " outside=1 of=2");
        SignedInCaller both = STAFF.with(ELSEWHERE, "COUNSELLOR");
        inside(imported, both, "record-2");
        outside(imported, STAFF, "record-2", line("bulk_submit", STAFF, ELSEWHERE, "not_staff"));
        send("enforce", STAFF, imported, "record-2");
        imported.lookup().accept(verify(records));
        verifyNoMoreInteractions(records);
    }

    @Test
    @DisplayName("an import without rows is left to the route")
    void anImportWithoutRows() throws Exception {
        for (String mode : MODES) {
            for (Map<String, ?> request : List.of(Map.of("audience_id", "record-2"), Map.of("audience_id", "record-2", "rows", List.of()))) {
                assertEquals(200, send(mode, STAFF, AudienceController.class,
                        body(post(AUDIENCE + "/lead/bulk-submit"), request)).status());
                verify(audiences).bulkSubmitLead(any());
                assertLines(mode);
            }
        }
    }

    // ── the rules that were there ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("the other rules of a route refuse as they do, for staff in every mode and for others in log mode")
    void theOtherRulesOfARoute() throws Exception {
        doThrow(new ForbiddenException("Not yours to add")).when(collaborators.get(ManualLeadOwnerGuard.class)).checkCanAdd(any(), any());
        doThrow(new ForbiddenException("No course yet")).when(collaborators.get(AdmissionCourseRuleService.class))
                .requireAllowedForStaff(any(), any());
        for (Route route : routes.stream().filter(r -> List.of("submit", "status_of_lead").contains(r.word())).toList()) {
            String refusal = "submit".equals(route.word()) ? "Not yours to add" : "No course yet";
            for (String mode : MODES) {
                Answer answer = send(mode, STAFF, route, "record-1");
                assertEquals(403, answer.status());
                assertEquals(refusal, answer.sentence());
                assertLines(route + " " + mode);
            }
            SignedInCaller other = NOT_STAFF_HERE.get(0);
            assertEquals(refusal, send("log", other, route, "record-1").sentence());
            assertLines(route + " log", line(route.word(), other, HERE, "not_staff") + "log");
            assertEquals(REFUSED, send("enforce", other, route, "record-1").sentence());
            verifyNoInteractions(audiences, statuses);
        }
    }

    // ── the switch ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the switch is log unless SECURITY_LEAD_RECORD_MODE says off or enforce, and startup names it")
    void theSwitch() {
        assertEquals("${SECURITY_LEAD_RECORD_MODE:log}", RuleDeployment.propertyFile().getProperty(LeadRecordGuard.PROPERTY));
        assertStartsWith("log", RuleDeployment.withoutSettings());
        assertStartsWith("log", RuleDeployment.with(Map.of()));
        for (String value : List.of("", "log", "on", "true", "enforced")) {
            assertStartsWith("log", RuleDeployment.with(Map.of("SECURITY_LEAD_RECORD_MODE", value)));
        }
        assertStartsWith("off", RuleDeployment.with(Map.of("SECURITY_LEAD_RECORD_MODE", "OFF")));
        assertStartsWith("enforce", RuleDeployment.with(Map.of("SECURITY_LEAD_RECORD_MODE", " Enforce ")));
    }

    private void assertStartsWith(String mode, RuleDeployment deployment) {
        log.clear();
        start(deployment).close();
        assertLines(mode, "INFO Lead routes are for staff of the institute the record belongs to: "
                + "security.lead-record.mode=" + mode + ".");
    }
}
