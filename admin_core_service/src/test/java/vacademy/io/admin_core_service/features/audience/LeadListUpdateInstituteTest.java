package vacademy.io.admin_core_service.features.audience;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.controller.AudienceController;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.service.AdmissionCourseRuleService;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.audience.service.LeadAssignmentNotifier;
import vacademy.io.admin_core_service.features.audience.service.LeadCreatorAttributionService;
import vacademy.io.admin_core_service.features.audience.service.LeadDeduplicationService;
import vacademy.io.admin_core_service.features.audience.service.LeadListUpdateGuard;
import vacademy.io.admin_core_service.features.audience.service.LeadVisibilityResolver;
import vacademy.io.admin_core_service.features.audience.service.ManualLeadOwnerGuard;
import vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.institute.entity.Institute;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Changing a lead list ({@code PUT /v1/audience/campaign/{audienceId}}) for each value of
 * security.lead-list-update.mode: who may, what is stored and which line is written. Spring wires
 * the controller and the rule as in the service; the real update, the real institute check and
 * the real reader of the caller's token run on a list kept in memory, and what auth_service says
 * of a caller comes from the test.
 */
class LeadListUpdateInstituteTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String REFUSED = "Only staff of the institute this lead list belongs to can change it";
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String LIST = "list-1";
    private static final String RECIPIENTS = "lead-desk@example.com";

    private static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller STAFF_OF_BOTH = STAFF.with(ELSEWHERE, "BRANCH OFFICE");

    /** Works in the list's institute, whatever the app has selected. */
    private static final List<SignedInCaller> STAFF_HERE = List.of(STAFF, STAFF.selecting(null),
            STAFF_OF_BOTH, STAFF_OF_BOTH.selecting(ELSEWHERE),
            SignedInCaller.of("staff-2").with(HERE, "SALES OFFICE").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "SALES OFFICE").selecting(null),
            SignedInCaller.of("staff-4").with(HERE, "STUDENT", "COUNSELLOR").selecting(null),
            SignedInCaller.of("staff-5").with(HERE, "STUDENT", "SALES OFFICE").selecting(HERE),
            SignedInCaller.of("staff-6").with(HERE, "PARENT", "EVALUATOR").selecting(HERE));

    /** Works in an institute of their own, and is at most a learner or shop staff in the list's. */
    private static final List<SignedInCaller> NOT_STAFF_HERE = List.of(
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(ELSEWHERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT", "TEACHER").selecting(ELSEWHERE),
            SignedInCaller.of("other-3").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            SignedInCaller.of("other-4").with(ELSEWHERE, "ADMIN").with(HERE, "PARENT").selecting(HERE),
            SignedInCaller.of("other-5").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(null),
            SignedInCaller.of("other-6").with(HERE, "COMMERCE_POS_CASHIER").selecting(null),
            SignedInCaller.of("other-7").with(HERE, "STUDENT", "SALES OFFICE").selecting(null),
            SignedInCaller.of("other-8").with(HERE, "STUDENT", "TEACHER").selecting(HERE));

    private final AudienceRepository lists = mock(AudienceRepository.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final InstituteCustomFiledService customFields = mock(InstituteCustomFiledService.class);
    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final AudienceRoleAccessService tokenRoles = new AudienceRoleAccessService(
            mock(InstituteSettingService.class), mock(CounselorPoolRepository.class));
    private final AudienceService audienceService = new AudienceService();
    private final Audience stored = new Audience();
    private final Logger guardLog = (Logger) LoggerFactory.getLogger(LeadListUpdateGuard.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        listAsEveryTestFindsIt();
        when(lists.findById(LIST)).thenReturn(Optional.of(stored));
        when(lists.saveAndFlush(any(Audience.class))).thenAnswer(call -> call.getArgument(0));
        when(records.institutesByAudience(any())).thenAnswer(call -> institutesOf(call.getArgument(0)));
        ReflectionTestUtils.setField(audienceService, "audienceRepository", lists);
        ReflectionTestUtils.setField(audienceService, "instituteRepository", institutes);
        ReflectionTestUtils.setField(audienceService, "instituteCustomFiledService", customFields);
        ReflectionTestUtils.setField(audienceService, "audienceRoleAccessService", tokenRoles);
        levelBefore = guardLog.getLevel();
        guardLog.setLevel(Level.INFO);
        logs.start();
        guardLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        guardLog.detachAppender(logs);
        guardLog.setLevel(levelBefore);
    }

    /** What the lookup finds: the institute the stored list has, null for one that has none. */
    private Map<String, String> institutesOf(Collection<String> listIds) {
        Map<String, String> found = new HashMap<>();
        for (String id : listIds) {
            lists.findById(id).ifPresent(list -> found.put(id, "".equals(list.getInstituteId()) ? null : list.getInstituteId()));
        }
        return found;
    }

    private void listAsEveryTestFindsIt() {
        stored.setId(LIST);
        stored.setInstituteId(HERE);
        stored.setCampaignName("Admissions");
        stored.setStatus("ACTIVE");
        stored.setDescription("Stored");
        stored.setToNotify(RECIPIENTS);
    }

    // ── requests, answers and what they leave behind ───────────────────────────────────────

    private record Answer(int status, String body) {
    }

    private RuleDeployment start(RuleDeployment service) {
        return service.given(audienceService, tokenRoles, validator, records,
                        mock(UserLeadProfileService.class), mock(TimelineEventService.class),
                        mock(LeadAssignmentNotifier.class), mock(LeadCreatorAttributionService.class),
                        mock(ManualLeadOwnerGuard.class), mock(LeadVisibilityResolver.class),
                        mock(LeadDeduplicationService.class), mock(AdmissionCourseRuleService.class))
                .start(InstituteStaffCheck.class, LeadListUpdateGuard.class, AudienceController.class);
    }

    /** One update sent to a service started with {@code mode}, on the list every test starts from. */
    private Answer update(String mode, SignedInCaller caller, String listId, String instituteInBody) throws Exception {
        listAsEveryTestFindsIt();
        validator.knows(caller);
        try (RuleDeployment service = start(RuleDeployment.with(Map.of("SECURITY_LEAD_LIST_UPDATE_MODE", mode)))) {
            logs.list.clear(); // the line written at startup has its own test
            clearInvocations(lists, records, customFields);
            String body = JSON.writeValueAsString(Map.of("institute_id", instituteInBody,
                    "campaign_name", "Admissions", "description", "Edited"));
            MockHttpServletResponse response = service.routes(AudienceController.class)
                    .perform(caller.send(MockMvcRequestBuilders.put("/admin-core-service/v1/audience/campaign/" + listId)
                            .contentType(MediaType.APPLICATION_JSON).content(body)))
                    .andReturn().getResponse();
            return new Answer(response.getStatus(), response.getContentAsString());
        }
    }

    private Answer update(String mode, SignedInCaller caller) throws Exception {
        return update(mode, caller, LIST, HERE);
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private void assertStored() {
        assertEquals("Edited", stored.getDescription());
        assertNull(stored.getToNotify()); // the body carries no recipients
        verify(lists).saveAndFlush(stored);
    }

    private void assertNothingStored() {
        assertEquals("Stored", stored.getDescription());
        assertEquals(RECIPIENTS, stored.getToNotify());
        verify(lists, never()).saveAndFlush(any());
        verify(lists, never()).save(any());
        verifyNoInteractions(customFields);
    }

    /** Every mode stores the change and writes no line. */
    private void inside(SignedInCaller caller) throws Exception {
        for (String mode : MODES) {
            assertEquals(new Answer(200, LIST), update(mode, caller), mode + " " + caller);
            assertStored();
            assertEquals(List.of(), lines(), mode + " " + caller);
        }
    }

    /** off and log store the change, log with the line; enforce answers 403, stores nothing and writes the line. */
    private void outside(SignedInCaller caller, String line) throws Exception {
        String written = "LEAD_LIST_UPDATE_WOULD_REFUSE user=" + caller.userId() + " " + line;
        assertEquals(new Answer(200, LIST), update("off", caller), "off " + caller);
        assertStored();
        assertEquals(List.of(), lines(), "off " + caller);

        assertEquals(new Answer(200, LIST), update("log", caller), "log " + caller);
        assertStored();
        assertEquals(List.of(written + " mode=log"), lines(), "log " + caller);

        Answer refused = update("enforce", caller);
        assertEquals(403, refused.status(), "enforce " + caller);
        assertEquals(REFUSED, JSON.readTree(refused.body()).get("ex").asText());
        assertNothingStored();
        assertEquals(List.of(written + " mode=enforce"), lines(), "enforce " + caller);
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── who may change the list ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the list's institute change it, with it, another one or none selected")
    void staffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            inside(staff);
        }
    }

    @Test
    @DisplayName("anyone who does not work in the list's institute is outside the rule")
    void anyoneElse() throws Exception {
        for (SignedInCaller other : NOT_STAFF_HERE) {
            outside(other, "institute=" + HERE + " reason=not_staff");
        }
    }

    @Test
    @DisplayName("a platform super admin changes any list; the same account off the list does not")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1");
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            inside(platform.selecting(null));
            inside(platform.selecting(ELSEWHERE));
        }
        outside(platform, "institute=" + HERE + " reason=not_staff");
    }

    // ── answers that do not depend on the rule ─────────────────────────────────────────────

    @Test
    @DisplayName("a list that does not exist is answered the same in every mode")
    void aListThatDoesNotExist() throws Exception {
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(STAFF, NOT_STAFF_HERE.get(0))) {
                Answer answer = update(mode, caller, "list-of-nobody", HERE);
                assertEquals(510, answer.status(), mode);
                assertEquals("Audience not found with ID: list-of-nobody", JSON.readTree(answer.body()).get("ex").asText());
                assertEquals(List.of(), lines(), mode);
                assertNothingStored();
            }
        }
    }

    @Test
    @DisplayName("a list keeps its institute: a body that names another one is not stored in any mode")
    void aBodyThatNamesAnotherInstitute() throws Exception {
        for (String mode : MODES) {
            Answer answer = update(mode, STAFF_OF_BOTH, LIST, ELSEWHERE);
            assertEquals(510, answer.status(), mode);
            assertEquals("Institute ID mismatch", JSON.readTree(answer.body()).get("ex").asText());
            assertEquals(HERE, stored.getInstituteId());
            assertEquals(List.of(), lines(), mode);
            assertNothingStored();
        }
    }

    @Test
    @DisplayName("where only admins change lists, that answer comes first and no line is written")
    void whereOnlyAdminsChangeLists() throws Exception {
        Institute institute = new Institute();
        institute.setSetting("{\"setting\":{\"LEAD_SETTING\":{\"data\":{\"campaignEditAdminOnly\":true}}}}");
        when(institutes.findById(HERE)).thenReturn(Optional.of(institute));
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(SignedInCaller.of("staff-2").with(HERE, "COUNSELLOR").selecting(HERE),
                    SignedInCaller.of("other-1").with(ELSEWHERE, "COUNSELLOR").with(HERE, "STUDENT").selecting(ELSEWHERE))) {
                Answer answer = update(mode, caller);
                assertEquals(403, answer.status(), mode);
                assertEquals("Only an admin can change or delete a lead list at this institute",
                        JSON.readTree(answer.body()).get("ex").asText());
                assertEquals(List.of(), lines(), mode);
                assertNothingStored();
            }
        }
        inside(STAFF);
        outside(NOT_STAFF_HERE.get(0), "institute=" + HERE + " reason=not_staff");
    }

    // ── the list itself ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a list that carries no institute is nobody's")
    void aListWithoutAnInstitute() throws Exception {
        Audience none = new Audience();
        none.setId("list-2");
        none.setInstituteId("");
        none.setCampaignName("Admissions");
        when(lists.findById("list-2")).thenReturn(Optional.of(none));
        String line = "LEAD_LIST_UPDATE_WOULD_REFUSE user=staff-1 institute=- reason=no_institute mode=";

        assertEquals(403, update("enforce", STAFF, "list-2", "").status());
        assertNull(none.getDescription());
        assertEquals(List.of(line + "enforce"), lines());

        assertEquals(200, update("log", STAFF, "list-2", "").status());
        assertEquals("Edited", none.getDescription());
        assertEquals(List.of(line + "log"), lines());
    }

    @Test
    @DisplayName("the institute is one lookup by the list's id, and none when the switch is off")
    void oneLookup() throws Exception {
        for (SignedInCaller caller : List.of(STAFF, NOT_STAFF_HERE.get(0))) {
            for (String mode : List.of("log", "enforce")) {
                update(mode, caller);
                verify(records).institutesByAudience(List.of(LIST));
                verifyNoMoreInteractions(records);
            }
            update("off", caller);
            verifyNoInteractions(records);
        }
    }

    @Test
    @DisplayName("a lookup that fails: log mode changes no answer and writes its own line, enforce mode lets nothing through")
    void aFailedLookup() throws Exception {
        doThrow(new IllegalStateException("down")).when(records).institutesByAudience(any());
        for (SignedInCaller caller : List.of(STAFF, NOT_STAFF_HERE.get(0))) {
            assertEquals(new Answer(200, LIST), update("log", caller));
            assertStored();
            assertEquals(List.of("LEAD_LIST_UPDATE_CHECK_FAILED mode=log error=IllegalStateException"), lines());
            assertEquals(Level.WARN, logs.list.get(0).getLevel());

            assertNotEquals(200, update("enforce", caller).status());
            assertEquals(List.of(), lines());
            assertNothingStored();

            assertEquals(new Answer(200, LIST), update("off", caller));
            assertEquals(List.of(), lines());
        }
    }

    // ── the switch ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the switch is log unless SECURITY_LEAD_LIST_UPDATE_MODE says off or enforce, and startup names it")
    void theSwitch() {
        assertEquals("${SECURITY_LEAD_LIST_UPDATE_MODE:log}",
                RuleDeployment.propertyFile().getProperty(LeadListUpdateGuard.PROPERTY));
        assertStartsWith("log", RuleDeployment.withoutSettings());
        assertStartsWith("log", RuleDeployment.with(Map.of()));
        for (String value : List.of("", "log", "on", "true", "enforced")) {
            assertStartsWith("log", RuleDeployment.with(Map.of("SECURITY_LEAD_LIST_UPDATE_MODE", value)));
        }
        assertStartsWith("off", RuleDeployment.with(Map.of("SECURITY_LEAD_LIST_UPDATE_MODE", "OFF")));
        assertStartsWith("enforce", RuleDeployment.with(Map.of("SECURITY_LEAD_LIST_UPDATE_MODE", " Enforce ")));
    }

    private void assertStartsWith(String mode, RuleDeployment deployment) {
        logs.list.clear();
        start(deployment).close();
        assertEquals(List.of("Lead lists are changed by staff of the institute they belong to: "
                + "security.lead-list-update.mode=" + mode + "."), lines());
        assertEquals(Level.INFO, logs.list.get(0).getLevel());
    }
}
