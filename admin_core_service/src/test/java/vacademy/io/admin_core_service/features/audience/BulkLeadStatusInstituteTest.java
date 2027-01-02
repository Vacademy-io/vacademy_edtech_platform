package vacademy.io.admin_core_service.features.audience;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.audience.controller.LeadStatusController;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.audience.service.AdmissionCourseRuleService;
import vacademy.io.admin_core_service.features.audience.service.BulkLeadStatusService;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Changing the status of many leads at once ({@code POST /v1/lead-status/leads/bulk}) for each
 * value of security.lead-record.mode: which leads change, what the answer counts and which line
 * is written. The real bulk service runs; record-1 is a lead of the institute HERE and record-2
 * one of ELSEWHERE.
 */
class BulkLeadStatusInstituteTest extends LeadRecordRule {

    private static final String BULK = "/admin-core-service/v1/lead-status/leads/bulk";

    private final Collaborators collaborators = mocksFor(LeadStatusController.class, BulkLeadStatusService.class)
            .without(BulkLeadStatusService.class);
    private final AudienceResponseRepository leads = collaborators.get(AudienceResponseRepository.class);
    private final LeadStatusService statuses = collaborators.get(LeadStatusService.class);
    private final AdmissionCourseRuleService courseRule = collaborators.get(AdmissionCourseRuleService.class);

    /** The leads there are, with the status each of them has. */
    private final Map<String, String> stored = new LinkedHashMap<>();
    private final List<String> changed = new ArrayList<>();

    @BeforeEach
    void setUp() {
        stored.put("record-1", "status-old");
        stored.put("record-2", "status-old");
        when(collaborators.get(LeadStatusRepository.class).existsById("status-1")).thenReturn(true);
        when(leads.findAllById(any())).thenAnswer(call -> {
            Iterable<String> ids = call.getArgument(0);
            return StreamSupport.stream(ids.spliterator(), false).filter(stored::containsKey)
                    .map(BulkLeadStatusInstituteTest.this::lead).toList();
        });
        when(courseRule.refusedForStaff(any(), any())).thenReturn(Set.of());
        when(statuses.changeLeadStatus(any(), any(), any(), any())).thenAnswer(call -> {
            changed.add(call.getArgument(0));
            return null;
        });
    }

    private AudienceResponse lead(String id) {
        AudienceResponse lead = new AudienceResponse();
        lead.setId(id);
        lead.setLeadStatusId(stored.get(id));
        return lead;
    }

    @Override
    Collaborators collaborators() {
        return collaborators;
    }

    @Override
    Class<?>[] started() {
        return new Class<?>[]{LeadStatusController.class, BulkLeadStatusService.class};
    }

    /** What the answer counts, its messages and the leads that were changed. */
    private record Outcome(int updated, int unchanged, int failed, List<String> errors, List<String> changed) {
    }

    private Outcome change(String mode, SignedInCaller caller, String... ids) throws Exception {
        changed.clear();
        Answer answer = send(mode, caller, LeadStatusController.class,
                body(post(BULK), Map.of("response_ids", List.of(ids), "status_id", "status-1")));
        assertEquals(200, answer.status(), mode + " " + caller);
        var counts = JSON.readTree(answer.body());
        List<String> errors = new ArrayList<>();
        counts.get("errors").forEach(error -> errors.add(error.asText()));
        return new Outcome(counts.get("updated").asInt(), counts.get("unchanged").asInt(), counts.get("failed").asInt(),
                errors, List.copyOf(changed));
    }

    private static String gone(String id) {
        return "Lead " + id + " no longer exists";
    }

    @Test
    @DisplayName("staff of the institute of every lead change them all in every mode")
    void staffOfTheirInstitute() throws Exception {
        SignedInCaller both = STAFF.with(ELSEWHERE, "COUNSELLOR");
        for (String mode : MODES) {
            for (SignedInCaller staff : STAFF_HERE) {
                assertEquals(new Outcome(1, 0, 0, List.of(), List.of("record-1")), change(mode, staff, "record-1"));
                assertLines(mode + " " + staff);
            }
            assertEquals(new Outcome(2, 0, 0, List.of(), List.of("record-1", "record-2")),
                    change(mode, both, "record-1", "record-2"));
            assertLines(mode + " " + both);
        }
    }

    @Test
    @DisplayName("a lead of another institute is outside the rule: a line with counts in log mode, a lead that does not exist in enforce mode")
    void aLeadOfAnotherInstitute() throws Exception {
        String line = line("status_bulk", STAFF, ELSEWHERE, "not_staff");
        Outcome all = new Outcome(2, 0, 1, List.of(gone("record-9")), List.of("record-2", "record-1"));
        assertEquals(all, change("off", STAFF, "record-2", "record-9", "record-1"));
        assertLines("off");
        assertEquals(all, change("log", STAFF, "record-2", "record-9", "record-1"));
        assertLines("log", line + "log outside=1 of=2");

        assertEquals(new Outcome(1, 0, 2, List.of(gone("record-2"), gone("record-9")), List.of("record-1")),
                change("enforce", STAFF, "record-2", "record-9", "record-1"));
        assertLines("enforce", line + "enforce outside=1 of=2");
        // The rule for courses is asked about the leads that are left, not about the others.
        verify(courseRule).refusedForStaff("status-1", List.of("record-1"));
    }

    @Test
    @DisplayName("a caller who works in none of their institutes changes nothing in enforce mode")
    void aCallerFromNeither() throws Exception {
        stored.put("record-of-none", "status-old");
        for (SignedInCaller caller : List.of(SignedInCaller.of("other-1").with("inst-third", "ADMIN").selecting("inst-third"),
                SignedInCaller.of("other-2").with(HERE, "STUDENT").selecting(HERE))) {
            String[] ids = {"record-of-none", "record-1", "record-2"};
            // The line names the first institute there is.
            String line = line("status_bulk", caller, HERE, "not_staff");
            assertEquals(3, change("log", caller, ids).updated());
            assertLines("log", line + "log outside=3 of=3");
            assertEquals(new Outcome(0, 0, 3, List.of(gone("record-of-none"), gone("record-1"), gone("record-2")), List.of()),
                    change("enforce", caller, ids));
            assertLines("enforce", line + "enforce outside=3 of=3");
        }
        assertEquals(1, change("log", STAFF, "record-1", "record-of-none").failed()
                + change("enforce", STAFF, "record-1", "record-of-none").failed());
        assertLines("enforce", line("status_bulk", STAFF, "-", "no_institute") + "enforce outside=1 of=2");
    }

    @Test
    @DisplayName("a platform super admin changes them all in every mode; the same account off the list does not")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            for (String mode : MODES) {
                assertEquals(2, change(mode, platform, "record-1", "record-2").updated());
                assertLines(mode);
            }
        }
        assertEquals(0, change("enforce", platform, "record-1", "record-2").updated());
    }

    @Test
    @DisplayName("the institutes of all leads are one lookup, however many leads there are, and none when the switch is off")
    void oneLookup() throws Exception {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            String id = "lead-" + i;
            stored.put(id, "status-old");
            institutes.put(id, i % 3 == 0 ? ELSEWHERE : HERE);
            many.add(id);
        }
        String[] ids = many.toArray(String[]::new);
        for (String mode : List.of("log", "enforce")) {
            assertEquals("enforce".equals(mode) ? 200 : 300, change(mode, STAFF, ids).updated());
            assertLines(mode, line("status_bulk", STAFF, ELSEWHERE, "not_staff") + mode + " outside=100 of=300");
            verify(records).institutesByLead(any()); // for all 300, as the line counts them
            verifyNoMoreInteractions(records);
        }
        assertEquals(300, change("off", STAFF, ids).updated());
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("a lookup that fails: log mode changes no answer and writes its own line, enforce mode changes no lead")
    void aFailedLookup() throws Exception {
        doThrow(new IllegalStateException("down")).when(records).institutesByLead(any());
        assertEquals(2, change("log", STAFF, "record-1", "record-2").updated());
        assertLines("log", "WARN LEAD_RECORD_CHECK_FAILED route=status_bulk mode=log error=IllegalStateException");
        assertEquals(2, change("off", STAFF, "record-1", "record-2").updated());
        assertLines("off");

        changed.clear();
        assertNotEquals(200, send("enforce", STAFF, LeadStatusController.class, body(post(BULK),
                Map.of("response_ids", List.of("record-1"), "status_id", "status-1"))).status());
        assertEquals(List.of(), changed);
    }
}
