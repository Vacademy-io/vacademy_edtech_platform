package vacademy.io.admin_core_service.features.audience;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.audience.controller.AudienceController;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.institute.entity.Institute;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The lead routes for admins, for each value of security.lead-record.mode: deleting, restoring and
 * moving leads is for an ADMIN of the institute the body names, and changing or deleting a lead
 * list, where the institute of the list keeps that to admins, for an ADMIN of that institute. The
 * real service runs on one lead and its list, kept in memory.
 */
class LeadAdminInstituteTest extends LeadRecordRule {

    private static final String AUDIENCE = "/admin-core-service/v1/audience";

    private final Collaborators collaborators = mocksFor(AudienceController.class, AudienceService.class)
            .without(AudienceService.class);
    private final AudienceRepository lists = collaborators.get(AudienceRepository.class);
    private final AudienceResponseRepository leads = collaborators.get(AudienceResponseRepository.class);

    private final AudienceResponse lead = new AudienceResponse();
    private final Audience list = new Audience();
    private final Audience otherList = new Audience();
    private final Institute institute = new Institute();

    private interface Request {
        MockHttpServletRequestBuilder build() throws Exception;
    }

    /**
     * @param word    what the lines of the route carry
     * @param refusal what the route tells a caller who is not an admin
     * @param status  the status of the lead before the request
     * @param request the request, naming the institute {@code HERE} or a list of it
     * @param went    what is stored when the request goes on
     */
    private record Route(String word, String refusal, String status, Request request, Runnable went) {
        @Override
        public String toString() {
            return word;
        }
    }

    private final Route delete = new Route("delete", "Only an admin can delete or restore a lead", "ACTIVE",
            () -> body(post(AUDIENCE + "/leads/delete"), Map.of("institute_id", HERE, "response_ids", List.of("lead-1"))),
            () -> {
                assertEquals("INACTIVE", lead.getAudienceStatus());
                verify(leads).save(lead);
            });
    private final Route restore = new Route("restore", "Only an admin can delete or restore a lead", "INACTIVE",
            () -> body(post(AUDIENCE + "/leads/restore"), Map.of("institute_id", HERE, "response_ids", List.of("lead-1"))),
            () -> {
                assertEquals("ACTIVE", lead.getAudienceStatus());
                verify(leads).save(lead);
            });
    private final Route migrate = new Route("migrate", "Only an admin can move a lead to another list", "ACTIVE",
            () -> body(post(AUDIENCE + "/leads/migrate"), Map.of("institute_id", HERE, "response_ids", List.of("lead-1"),
                    "target_audience_id", "list-2")),
            () -> {
                assertEquals("list-2", lead.getAudienceId());
                verify(leads).saveAll(List.of(lead));
            });
    private final Route updateList = new Route("update_list", "Only an admin can change or delete a lead list at this institute",
            "ACTIVE", () -> body(put(AUDIENCE + "/campaign/list-1"), Map.of("institute_id", HERE, "description", "Edited")),
            () -> {
                assertEquals("Edited", list.getDescription());
                verify(lists).saveAndFlush(list);
            });
    private final Route deleteList = new Route("delete_list", "Only an admin can change or delete a lead list at this institute",
            "ACTIVE", () -> delete(AUDIENCE + "/campaign/" + HERE + "/list-1"),
            () -> {
                assertEquals("DELETED", list.getStatus());
                verify(lists).save(list);
            });

    /** The routes that read the institute from the body or the stored list, whatever is selected. */
    private final List<Route> routes = List.of(delete, restore, migrate, updateList);

    @BeforeEach
    void setUp() {
        institute.setSetting("{\"setting\":{\"LEAD_SETTING\":{\"data\":{\"campaignEditAdminOnly\":true}}}}");
        when(collaborators.get(InstituteRepository.class).findById(HERE)).thenReturn(Optional.of(institute));
        lead.setId("lead-1");
        list.setId("list-1");
        list.setInstituteId(HERE);
        otherList.setId("list-2");
        otherList.setInstituteId(HERE);
        when(leads.findAllByInstituteAndIds(HERE, List.of("lead-1"))).thenReturn(List.of(lead));
        when(lists.findById("list-1")).thenReturn(Optional.of(list));
        when(lists.findByIdAndInstituteId("list-1", HERE)).thenReturn(Optional.of(list));
        when(lists.findById("list-2")).thenReturn(Optional.of(otherList));
        when(lists.saveAndFlush(any(Audience.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Override
    Collaborators collaborators() {
        return collaborators;
    }

    @Override
    Class<?>[] started() {
        return new Class<?>[]{AudienceController.class, AudienceService.class};
    }

    private Answer send(String mode, SignedInCaller caller, Route route) throws Exception {
        lead.setAudienceStatus(route.status());
        lead.setAudienceId("list-1");
        list.setDescription("Stored");
        list.setStatus("ACTIVE");
        return send(mode, caller, AudienceController.class, route.request().build());
    }

    private void goesOn(String mode, SignedInCaller caller, Route route, String... lines) throws Exception {
        assertEquals(200, send(mode, caller, route).status(), route + " " + mode + " " + caller);
        route.went().run();
        assertLines(route + " " + mode + " " + caller, lines);
        verifyNoInteractions(records);
    }

    private void isRefused(String mode, SignedInCaller caller, Route route, String... lines) throws Exception {
        Answer answer = send(mode, caller, route);
        assertEquals(403, answer.status(), route + " " + mode + " " + caller);
        assertEquals(route.refusal(), answer.sentence());
        verify(leads, never()).save(any());
        verify(leads, never()).saveAll(any());
        verify(lists, never()).save(any());
        verify(lists, never()).saveAndFlush(any());
        assertLines(route + " " + mode + " " + caller, lines);
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("an admin of that institute passes in every mode")
    void anAdminOfThatInstitute() throws Exception {
        for (Route route : routes) {
            for (SignedInCaller admin : List.of(STAFF, STAFF.selecting(null), STAFF.with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE))) {
                for (String mode : MODES) {
                    goesOn(mode, admin, route);
                }
            }
        }
        for (SignedInCaller admin : List.of(STAFF, STAFF.selecting(null))) {
            for (String mode : MODES) {
                goesOn(mode, admin, deleteList);
            }
        }
    }

    @Test
    @DisplayName("an admin of another institute is outside the rule: a line in log mode, 403 in enforce mode")
    void anAdminOfAnotherInstitute() throws Exception {
        SignedInCaller admin = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        for (Route route : routes) {
            for (SignedInCaller caller : List.of(admin, admin.with(HERE, "STUDENT"), admin.with(HERE, "COUNSELLOR"))) {
                String line = line(route.word(), caller, HERE, "not_admin");
                goesOn("off", caller, route);
                goesOn("log", caller, route, line + "log");
                isRefused("enforce", caller, route, line + "enforce");
            }
        }
    }

    @Test
    @DisplayName("staff who are no admins are refused in every mode, without a line")
    void staffWhoAreNoAdmins() throws Exception {
        for (Route route : List.of(delete, restore, migrate, updateList, deleteList)) {
            for (String mode : MODES) {
                isRefused(mode, SignedInCaller.of("staff-2").with(HERE, "COUNSELLOR").selecting(HERE), route);
            }
        }
    }

    @Test
    @DisplayName("an admin of that institute who works as something else in the selected one passes in enforce mode")
    void anAdminWithAnotherInstituteSelected() throws Exception {
        SignedInCaller admin = STAFF.with(ELSEWHERE, "COUNSELLOR").selecting(ELSEWHERE);
        for (Route route : routes) {
            isRefused("off", admin, route);
            isRefused("log", admin, route);
            goesOn("enforce", admin, route);
        }
    }

    @Test
    @DisplayName("a platform super admin is inside the rule for every institute")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        SignedInCaller admin = platform.with(ELSEWHERE, "ADMIN");
        for (Route route : routes) {
            try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
                for (String mode : MODES) {
                    goesOn(mode, admin, route);
                }
                isRefused("off", platform, route);
                isRefused("log", platform, route);
                goesOn("enforce", platform, route);
            }
            goesOn("log", admin, route, line(route.word(), admin, HERE, "not_admin") + "log");
            isRefused("enforce", platform, route);
        }
    }

    @Test
    @DisplayName("where the institute lets everyone change its lists, no admin is asked for")
    void anInstituteThatDoesNotAsk() throws Exception {
        institute.setSetting(null);
        SignedInCaller elsewhere = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        SignedInCaller counsellor = SignedInCaller.of("staff-2").with(HERE, "COUNSELLOR").selecting(HERE);
        for (String mode : MODES) {
            goesOn(mode, elsewhere, updateList);
            goesOn(mode, counsellor, updateList);
            goesOn(mode, counsellor, deleteList);
        }
    }

    @Test
    @DisplayName("a list named under another institute than its own is not found; enforce mode answers 403 first to a caller outside the rule")
    void deletingAListUnderAnotherInstitute() throws Exception {
        SignedInCaller caller = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(ELSEWHERE);
        Route mistaken = new Route("delete_list", deleteList.refusal(), "ACTIVE",
                () -> delete(AUDIENCE + "/campaign/" + ELSEWHERE + "/list-1"), () -> { });
        String line = line("delete_list", caller, HERE, "not_admin");
        for (String mode : List.of("off", "log")) {
            Answer notFound = send(mode, caller, mistaken);
            assertEquals(510, notFound.status(), mode);
            assertEquals("Audience not found", notFound.sentence());
            assertLines(mode, "off".equals(mode) ? new String[0] : new String[]{line + mode});
        }
        isRefused("enforce", caller, mistaken, line + "enforce");
    }
}
