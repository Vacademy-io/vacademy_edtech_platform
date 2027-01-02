package vacademy.io.admin_core_service.features.enquiry.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.GuardianLinkCacheService;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsD;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.enquiry.entity.Enquiry;
import vacademy.io.admin_core_service.features.enquiry.repository.EnquiryRepository;
import vacademy.io.admin_core_service.features.enquiry.repository.LinkedUsersRepository;
import vacademy.io.admin_core_service.features.enquiry.service.EnquiryService;
import vacademy.io.common.auth.dto.ParentWithChildDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * GET /enquiry/v1/admin/details for each value of security.reads.mode: whom the whole enquiry is
 * answered to, what a request looks up and which line is written. Spring wires the controller, the
 * service and the rule as in the service; the institute check is the real one, and the
 * repositories, the accounts service and the lookup of a record's institute are mocks over rows
 * kept here.
 */
class EnquiryAdminDetailsReadsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTE = "/admin-core-service/enquiry/v1/admin/details";
    private static final String REFUSED = "You do not have access to this record.";
    private static final List<String> CHECKING = List.of("log", "enforce");
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";

    private static final String ENQUIRY_HERE = "11111111-1111-1111-1111-111111111111";
    /** Its lead list carries no institute. */
    private static final String ENQUIRY_OF_A_LIST_OF_NOBODY = "33333333-3333-3333-3333-333333333333";
    /** No form response points at it. */
    private static final String ENQUIRY_WITHOUT_RESPONSE = "44444444-4444-4444-4444-444444444444";

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    /** The roles the enquiry tab of the student side view is used with. */
    private static final List<SignedInCaller> STAFF_HERE = List.of(ADMIN,
            SignedInCaller.of("staff-2").with(HERE, "COUNSELLOR").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "STUDENT", "COUNSELLOR").selecting(HERE),
            SignedInCaller.of("staff-4").with(HERE, "ADMISSIONS DESK").selecting(HERE),
            SignedInCaller.of("staff-5").with(HERE, "TEACHER").with(ELSEWHERE, "ADMIN").selecting(HERE));
    private static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    private static final SignedInCaller LEARNER_HERE = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);

    /** Signed in, and not staff of this institute as the request is made. */
    private static final List<SignedInCaller> NOT_STAFF_HERE = List.of(STAFF_ELSEWHERE, LEARNER_HERE,
            SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE),
            SignedInCaller.of("staff-5").with(HERE, "TEACHER").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            ADMIN.selecting(null),
            SignedInCaller.of("nobody-1").selecting(HERE));

    private final EnquiryRepository enquiries = mock(EnquiryRepository.class);
    private final AudienceResponseRepository responses = mock(AudienceResponseRepository.class);
    private final AuthService accounts = mock(AuthService.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final GuardianLinkCacheService guardianLinks = mock(GuardianLinkCacheService.class);
    private final ValidatorWithRoleLookup validator = spy(new ValidatorWithRoleLookup());
    private final Collaborators behind = Collaborators.of(EnquiryService.class, ReadTestsD.class)
            .without(ReadRule.class, ReadTestsD.class)
            .with(EnquiryRepository.class, enquiries)
            .with(AudienceResponseRepository.class, responses)
            .with(AuthService.class, accounts)
            .with(RecordInstituteResolver.class, records)
            .with(GuardianLinkCacheService.class, guardianLinks)
            .with(InstituteAccessValidator.class, validator);

    private final Map<UUID, Enquiry> enquiryById = new LinkedHashMap<>();
    private final Map<String, AudienceResponse> leadByEnquiry = new LinkedHashMap<>();
    private final Map<String, String> instituteOfEnquiry = new LinkedHashMap<>();

    private final Logger ruleLog = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        enquiry(ENQUIRY_HERE, "AB12C", HERE, true);
        enquiry(ENQUIRY_OF_A_LIST_OF_NOBODY, "EF56G", null, true);
        enquiry(ENQUIRY_WITHOUT_RESPONSE, "HJ78K", null, false);

        when(enquiries.findById(any())).thenAnswer(call -> Optional.ofNullable(enquiryById.get(call.<UUID>getArgument(0))));
        when(responses.findByEnquiryId(any())).thenAnswer(call ->
                Optional.ofNullable(leadByEnquiry.get(call.<String>getArgument(0))));
        when(accounts.getUsersWithChildren(any())).thenAnswer(call -> {
            String parentId = call.<List<String>>getArgument(0).get(0);
            return List.of(new ParentWithChildDTO(person(parentId), person(parentId.replace("parent", "child"))));
        });
        when(records.institutesOf(eq(InstituteRecord.ENQUIRY), any())).thenAnswer(call -> {
            Map<String, Set<String>> found = new LinkedHashMap<>();
            for (String id : call.<Collection<String>>getArgument(1)) {
                if (leadByEnquiry.containsKey(id)) {
                    Set<String> of = found.computeIfAbsent(id, k -> new LinkedHashSet<>());
                    if (instituteOfEnquiry.get(id) != null) {
                        of.add(instituteOfEnquiry.get(id));
                    }
                }
            }
            return found;
        });

        levelBefore = ruleLog.getLevel();
        ruleLog.setLevel(Level.INFO);
        logs.start();
        ruleLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ruleLog.detachAppender(logs);
        ruleLog.setLevel(levelBefore);
    }

    private void enquiry(String id, String code, String institute, boolean withResponse) {
        String n = id.substring(0, 1);
        enquiryById.put(UUID.fromString(id), Enquiry.builder().id(UUID.fromString(id)).enquiryTrackingId(code)
                .enquiryStatus("NEW").notes("Stored notes " + n).feeRangeExpectation("Stored fee range " + n)
                .parentRelationWithChild("MOTHER").build());
        if (withResponse) {
            leadByEnquiry.put(id, AudienceResponse.builder().id("lead-" + n).audienceId("list-" + n).enquiryId(id)
                    .userId("parent-" + n).studentUserId("child-" + n).parentName("Stored parent " + n)
                    .parentEmail("stored" + n + "@example.com").parentMobile("900000000" + n).overallStatus("ENQUIRY")
                    .build());
        }
        instituteOfEnquiry.put(id, institute);
    }

    private static UserDTO person(String id) {
        UserDTO person = new UserDTO();
        person.setId(id);
        person.setFullName("Name of " + id);
        person.setEmail(id + "@example.com");
        person.setMobileNumber("98000000" + id.substring(id.length() - 1));
        person.setAddressLine("Street of " + id);
        person.setCity("City of " + id);
        person.setPinCode("400001");
        return person;
    }

    // ── requests, answers and what they leave behind ───────────────────────────────────────

    private record Answer(int status, String body) {
    }

    private RuleDeployment service(String mode) {
        return behind.giveTo(RuleDeployment.readingIn(mode))
                .start(ReadRule.class, ReadTestsD.class, EnquiryService.class, EnquiryInternalController.class);
    }

    /** One request to a service started with {@code mode}; what it asked of the mocks stays to be checked. */
    private Answer answer(String mode, SignedInCaller caller, String enquiryId) throws Exception {
        if (caller != null) {
            validator.knows(caller);
        }
        try (RuleDeployment service = service(mode)) {
            logs.list.clear(); // the line written at startup has its own test
            clearInvocations(behind.mocks());
            clearInvocations(validator, records, guardianLinks, responses, enquiries, accounts);
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(ROUTE).param("enquiryId", enquiryId);
            MockHttpServletResponse response = service.routes(EnquiryInternalController.class)
                    .perform(caller == null ? request : caller.send(request)).andReturn().getResponse();
            return new Answer(response.getStatus(), response.getContentAsString());
        }
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String word, SignedInCaller caller, String mode) {
        return word + " route=enquiry.adminDetails reason=not_staff user=" + (caller == null ? "-" : caller.userId())
                + " institute=" + (caller == null || caller.selected() == null ? "-" : caller.selected())
                + " mode=" + mode;
    }

    /** The whole enquiry with its family, as the route gives it with the switch off. */
    private void assertWholeEnquiry(String enquiryId, Answer answer) throws Exception {
        String n = enquiryId.substring(0, 1);
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = JSON.readTree(answer.body());
        assertEquals(enquiryId, body.path("enquiry_id").asText());
        assertEquals("Stored notes " + n, body.path("notes").asText());
        assertEquals("Stored fee range " + n, body.path("fee_range_expectation").asText());
        if (leadByEnquiry.containsKey(enquiryId)) {
            assertEquals("parent-" + n, body.path("parent").path("id").asText());
            assertEquals("parent-" + n + "@example.com", body.path("parent").path("email").asText());
            assertEquals("Street of parent-" + n, body.path("parent").path("address_line").asText());
            assertEquals("Name of child-" + n, body.path("child").path("name").asText());
            assertEquals("list-" + n, body.path("campaign").path("audience_id").asText());
        }
    }

    /** 403 in plain words; nothing of the enquiry in it, and nothing of it read after the enquiry was found. */
    private void assertRefused(Answer answer) throws Exception {
        assertEquals(403, answer.status(), answer.body());
        assertEquals(REFUSED, JSON.readTree(answer.body()).get("ex").asText());
        for (String told : List.of("Stored", "parent-", "child-", "Name of", "example.com", "Street of", "lead-",
                "list-", "AB12C", "EF56G", "HJ78K", "MOTHER", "NEW")) {
            assertFalse(answer.body().contains(told), told + " in " + answer.body());
        }
        verify(responses, never()).findByEnquiryId(any());
        verifyNoInteractions(accounts, behind.get(LinkedUsersRepository.class));
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── who is answered ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the enquiry's institute are answered in every mode: admins, counsellors and an institute's own roles; one lookup, no line")
    void staffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            Answer off = answer("off", staff, ENQUIRY_HERE);
            assertWholeEnquiry(ENQUIRY_HERE, off);
            assertEquals(List.of(), lines(), "off " + staff);
            verifyNoInteractions(validator, records, guardianLinks);

            for (String mode : CHECKING) {
                assertEquals(off, answer(mode, staff, ENQUIRY_HERE), mode + " " + staff);
                assertEquals(List.of(), lines(), mode + " " + staff);
                verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(ENQUIRY_HERE));
                verifyNoMoreInteractions(records);
                verifyNoInteractions(guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("anyone else is answered as before in off and log, with one line in log, and gets 403 in enforce")
    void anyoneElse() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            Answer off = answer("off", caller, ENQUIRY_HERE);
            assertWholeEnquiry(ENQUIRY_HERE, off);
            assertEquals(List.of(), lines(), "off " + caller);
            verifyNoInteractions(validator, records, guardianLinks);

            assertEquals(off, answer("log", caller, ENQUIRY_HERE), "log " + caller);
            assertEquals(List.of(line("READ_WOULD_REFUSE", caller, "log")), lines());

            assertRefused(answer("enforce", caller, ENQUIRY_HERE));
            assertEquals(List.of(line("READ_REFUSED", caller, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("a request without a signed-in caller on it is handled like any other caller who is not staff")
    void noCallerOnTheRequest() throws Exception {
        Answer off = answer("off", null, ENQUIRY_HERE);
        assertWholeEnquiry(ENQUIRY_HERE, off);
        assertEquals(off, answer("log", null, ENQUIRY_HERE));
        assertEquals(List.of(line("READ_WOULD_REFUSE", null, "log")), lines());
        assertRefused(answer("enforce", null, ENQUIRY_HERE));
        assertEquals(List.of(line("READ_REFUSED", null, "enforce")), lines());
    }

    @Test
    @DisplayName("only staff where the request is made are looked up; a learner, a parent and a caller without a role cost no lookup")
    void lookupsOfThoseWhoAreNotStaff() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            boolean staffWhereAsked = ELSEWHERE.equals(caller.selected());
            for (String mode : CHECKING) {
                answer(mode, caller, ENQUIRY_HERE);
                if (staffWhereAsked) {
                    verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(ENQUIRY_HERE));
                    verifyNoMoreInteractions(records);
                } else {
                    verifyNoInteractions(records);
                }
            }
        }
    }

    @Test
    @DisplayName("an enquiry that belongs to no institute is answered to no staff in enforce: its list carries none, or no response points at it")
    void anEnquiryOfNoInstitute() throws Exception {
        for (String enquiryId : List.of(ENQUIRY_OF_A_LIST_OF_NOBODY, ENQUIRY_WITHOUT_RESPONSE)) {
            for (SignedInCaller staff : List.of(ADMIN, STAFF_ELSEWHERE)) {
                Answer off = answer("off", staff, enquiryId);
                assertWholeEnquiry(enquiryId, off);
                assertEquals(off, answer("log", staff, enquiryId), "log " + staff);
                assertEquals(List.of(line("READ_WOULD_REFUSE", staff, "log")), lines());
                assertRefused(answer("enforce", staff, enquiryId));
                assertEquals(List.of(line("READ_REFUSED", staff, "enforce")), lines());
            }
        }
    }

    @Test
    @DisplayName("an id no enquiry has, and one that is no id, are answered as before to everyone, without the rule being asked")
    void noSuchEnquiry() throws Exception {
        String unknown = "99999999-9999-9999-9999-999999999999";
        for (SignedInCaller caller : List.of(ADMIN, LEARNER_HERE, STAFF_ELSEWHERE)) {
            for (String mode : MODES) {
                Answer none = answer(mode, caller, unknown);
                assertEquals(510, none.status(), none.body());
                assertEquals("Enquiry not found with ID: " + unknown, JSON.readTree(none.body()).get("ex").asText());
                assertEquals(511, answer(mode, caller, "not-an-id").status());
                assertEquals(List.of(), lines());
                verifyNoInteractions(validator, records, guardianLinks, accounts);
            }
        }
    }

    @Test
    @DisplayName("an id written in capital letters: the institute is looked up by the id as stored, so staff are answered and others are not")
    void anIdInCapitalLetters() throws Exception {
        String capitals = "AAAAAAAA-AAAA-AAAA-AAAA-AAAAAAAAAAAA";
        String stored = capitals.toLowerCase();
        enquiry(stored, "LM90N", HERE, true);

        Answer off = answer("off", ADMIN, capitals);
        assertEquals(200, off.status(), off.body());
        assertEquals(stored, JSON.readTree(off.body()).get("enquiry_id").asText());
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, ADMIN, capitals), mode);
            assertEquals(List.of(), lines(), mode);
            verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(stored));
        }
        Answer refused = answer("enforce", LEARNER_HERE, capitals);
        assertEquals(403, refused.status(), refused.body());
        assertEquals(REFUSED, JSON.readTree(refused.body()).get("ex").asText());
    }

    @Test
    @DisplayName("when the institute cannot be looked up, staff are answered and the failed check is written")
    void lookupFails() throws Exception {
        Answer off = answer("off", ADMIN, ENQUIRY_HERE);
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection to " + ENQUIRY_HERE));
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, ADMIN, ENQUIRY_HERE), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=enquiry.adminDetails reason=not_staff user=staff-1 institute="
                    + HERE + " error=IllegalStateException mode=" + mode), lines());
        }
    }

    @Test
    @DisplayName("a platform super admin is answered in every mode, also for an enquiry of no institute, with no line and nothing looked up")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(platform.userId())) {
            for (String mode : MODES) {
                for (String enquiryId : List.of(ENQUIRY_HERE, ENQUIRY_OF_A_LIST_OF_NOBODY, ENQUIRY_WITHOUT_RESPONSE)) {
                    assertWholeEnquiry(enquiryId, answer(mode, platform, enquiryId));
                    assertEquals(List.of(), lines(), mode);
                    verifyNoInteractions(records, guardianLinks);
                }
            }
            // The list does not make another caller pass.
            assertRefused(answer("enforce", LEARNER_HERE, ENQUIRY_HERE));
        }
    }

    @Test
    @DisplayName("whose enquiry it is decides: once it belongs to the other institute, that institute's staff are answered and this one's are not")
    void theInstituteOfTheEnquiryDecides() throws Exception {
        instituteOfEnquiry.put(ENQUIRY_HERE, ELSEWHERE);
        assertWholeEnquiry(ENQUIRY_HERE, answer("enforce", STAFF_ELSEWHERE, ENQUIRY_HERE));
        assertEquals(List.of(), lines());
        assertRefused(answer("enforce", ADMIN, ENQUIRY_HERE));
        assertTrue(lines().get(0).startsWith("READ_REFUSED route=enquiry.adminDetails reason=not_staff user=staff-1"));
    }
}
