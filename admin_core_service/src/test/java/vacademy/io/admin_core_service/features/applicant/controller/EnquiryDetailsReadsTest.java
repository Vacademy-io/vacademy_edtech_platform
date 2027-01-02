package vacademy.io.admin_core_service.features.applicant.controller;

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
import vacademy.io.admin_core_service.features.applicant.service.ApplicantService;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.enquiry.entity.Enquiry;
import vacademy.io.admin_core_service.features.enquiry.repository.EnquiryRepository;
import vacademy.io.common.auth.dto.ParentWithChildDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.Comparator;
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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * GET /applicant/v1/enquiry/details for each value of security.reads.mode: whom the lookup by
 * enquiry id, by phone number and by tracking code answers, what a request looks up and which line
 * is written. Spring wires the controller, the service and the rule as in the service; the
 * institute check is the real one, and the repositories, the accounts service, the guardian links
 * and the lookup of a record's institute are mocks over rows kept here.
 */
class EnquiryDetailsReadsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTE = "/admin-core-service/applicant/v1/enquiry/details";
    private static final String REFUSED = "You do not have access to this record.";
    private static final List<String> CHECKING = List.of("log", "enforce");

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    private static final String THIRD = "inst-third";

    /** An enquiry of this institute and one of another; both families gave the same phone number. */
    private static final String ENQUIRY_HERE = "11111111-1111-1111-1111-111111111111";
    private static final String ENQUIRY_ELSEWHERE = "22222222-2222-2222-2222-222222222222";
    private static final String ENQUIRY_OF_NOBODY = "33333333-3333-3333-3333-333333333333";
    private static final String CODE_HERE = "AB12C";
    private static final String CODE_OF_NOBODY = "ZZ99Z";
    private static final String PHONE = "9000000001";
    private static final String PHONE_OF_A_PLAIN_LEAD = "9000000002";
    private static final String LEAD_HERE_OLDER = "lead-here-older";
    private static final String LEAD_HERE = "lead-here";
    private static final String LEAD_ELSEWHERE = "lead-elsewhere";
    private static final String LEAD_OF_NOBODY = "lead-of-nobody";
    private static final String PLAIN_LEAD = "lead-without-enquiry";

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    private static final List<SignedInCaller> STAFF_HERE = List.of(ADMIN,
            SignedInCaller.of("staff-2").with(HERE, "STUDENT", "COUNSELLOR").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "FRONT DESK").selecting(HERE));
    private static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    private static final SignedInCaller LEARNER_HERE = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);

    /** Signed in, and not staff of this institute. */
    private static final List<SignedInCaller> NOT_STAFF_HERE = List.of(STAFF_ELSEWHERE, LEARNER_HERE,
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE),
            SignedInCaller.of("parent-7").with(HERE, "PARENT").selecting(HERE),
            ADMIN.selecting(null),
            SignedInCaller.of("nobody-1").selecting(HERE));

    /** The accounts the enquiry of this institute is about, and a guardian linked to its child. */
    private static final SignedInCaller PARENT_ON_ENQUIRY = SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE);
    private static final SignedInCaller CHILD_ON_ENQUIRY = SignedInCaller.of("child-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller LINKED_GUARDIAN = SignedInCaller.of("guardian-1").with(HERE, "PARENT").selecting(HERE);

    /** Members of this institute signed in with another account than the enquiry's. */
    private static final List<SignedInCaller> MEMBERS_WITH_ANOTHER_ACCOUNT = List.of(
            SignedInCaller.of("parent-7").with(HERE, "PARENT").selecting(HERE), LEARNER_HERE,
            SignedInCaller.of("shop-1").with(HERE, "COMMERCE_POS_CASHIER").selecting(HERE));

    /** Hold no role in this institute as the request is made; the first is the enquiry's own parent account. */
    private static final List<SignedInCaller> NOT_MEMBERS_HERE = List.of(
            SignedInCaller.of("parent-1").selecting(HERE),
            SignedInCaller.of("parent-1").with(ELSEWHERE, "PARENT").selecting(ELSEWHERE),
            STAFF_ELSEWHERE,
            ADMIN.selecting(null));

    private final AudienceResponseRepository responses = mock(AudienceResponseRepository.class);
    private final EnquiryRepository enquiries = mock(EnquiryRepository.class);
    private final AuthService accounts = mock(AuthService.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final GuardianLinkCacheService guardianLinks = mock(GuardianLinkCacheService.class);
    private final ValidatorWithRoleLookup validator = spy(new ValidatorWithRoleLookup());
    private final Collaborators behind = Collaborators.of(ApplicantService.class, ReadTestsD.class)
            .without(ReadRule.class, ReadTestsD.class)
            .with(AudienceResponseRepository.class, responses)
            .with(EnquiryRepository.class, enquiries)
            .with(AuthService.class, accounts)
            .with(RecordInstituteResolver.class, records)
            .with(GuardianLinkCacheService.class, guardianLinks)
            .with(InstituteAccessValidator.class, validator);

    private final Map<String, AudienceResponse> leads = new LinkedHashMap<>();
    private final Map<String, String> instituteOfLead = new LinkedHashMap<>();
    private final Map<UUID, Enquiry> enquiryById = new LinkedHashMap<>();

    private final Logger ruleLog = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        lead(LEAD_HERE_OLDER, HERE, null, "parent-0", "child-0", PHONE, 1_000L);
        lead(LEAD_HERE, HERE, enquiry(ENQUIRY_HERE, CODE_HERE), "parent-1", "child-1", PHONE, 2_000L);
        lead(LEAD_ELSEWHERE, ELSEWHERE, enquiry(ENQUIRY_ELSEWHERE, "CD34E"), "parent-2", "child-2", PHONE, 3_000L);
        lead(LEAD_OF_NOBODY, null, enquiry(ENQUIRY_OF_NOBODY, CODE_OF_NOBODY), "parent-3", "child-3", "9000000003", 4_000L);
        lead(PLAIN_LEAD, HERE, null, "parent-4", "child-4", PHONE_OF_A_PLAIN_LEAD, 5_000L);

        when(responses.findByEnquiryId(any())).thenAnswer(call -> leads.values().stream()
                .filter(lead -> call.getArgument(0).equals(lead.getEnquiryId())).findFirst());
        when(responses.findFirstByParentMobileOrderByCreatedAtDesc(any())).thenAnswer(call -> withNumber(call.getArgument(0))
                .stream().max(Comparator.comparing(AudienceResponse::getCreatedAt)));
        when(responses.findByParentMobile(any())).thenAnswer(call -> withNumber(call.getArgument(0)));
        when(enquiries.findByEnquiryTrackingId(any())).thenAnswer(call -> enquiryById.values().stream()
                .filter(enquiry -> call.getArgument(0).equals(enquiry.getEnquiryTrackingId())).findFirst());
        when(enquiries.findById(any())).thenAnswer(call -> Optional.ofNullable(enquiryById.get(call.<UUID>getArgument(0))));
        when(accounts.getUsersWithChildren(any())).thenAnswer(call -> {
            String parentId = call.<List<String>>getArgument(0).get(0);
            String childId = leads.values().stream().filter(lead -> parentId.equals(lead.getUserId()))
                    .map(AudienceResponse::getStudentUserId).findFirst().orElseThrow();
            return List.of(new ParentWithChildDTO(person(parentId), person(childId)));
        });
        institutesAsStored();
        when(guardianLinks.childrenOf(anyString())).thenAnswer(call ->
                LINKED_GUARDIAN.userId().equals(call.getArgument(0)) ? List.of(person("child-1")) : List.of());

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

    /** The institute of an enquiry and of a lead, as the lookup of a record's institute answers. */
    private void institutesAsStored() {
        when(records.institutesOf(eq(InstituteRecord.ENQUIRY), any())).thenAnswer(call -> {
            Map<String, Set<String>> found = new LinkedHashMap<>();
            for (String id : call.<Collection<String>>getArgument(1)) {
                for (AudienceResponse lead : leads.values()) {
                    if (id.equals(lead.getEnquiryId())) {
                        Set<String> of = found.computeIfAbsent(id, k -> new LinkedHashSet<>());
                        if (instituteOfLead.get(lead.getId()) != null) {
                            of.add(instituteOfLead.get(lead.getId()));
                        }
                    }
                }
            }
            return found;
        });
        when(records.institutesByLead(any())).thenAnswer(call -> {
            Map<String, String> found = new LinkedHashMap<>();
            for (String id : call.<Collection<String>>getArgument(0)) {
                if (leads.containsKey(id)) {
                    found.put(id, instituteOfLead.get(id));
                }
            }
            return found;
        });
    }

    private String enquiry(String id, String code) {
        Enquiry enquiry = Enquiry.builder().id(UUID.fromString(id)).enquiryTrackingId(code)
                .parentRelationWithChild("MOTHER").build();
        enquiryById.put(enquiry.getId(), enquiry);
        return id;
    }

    private void lead(String id, String institute, String enquiryId, String parent, String child, String phone,
                      long createdAt) {
        AudienceResponse lead = AudienceResponse.builder().id(id).audienceId(institute == null ? null : "list-" + institute)
                .enquiryId(enquiryId).userId(parent).studentUserId(child).parentName("Stored " + parent)
                .parentEmail(parent + ".stored@example.com").parentMobile(phone).createdAt(new Timestamp(createdAt))
                .build();
        leads.put(id, lead);
        instituteOfLead.put(id, institute);
    }

    private List<AudienceResponse> withNumber(String phone) {
        return leads.values().stream().filter(lead -> phone.equals(lead.getParentMobile())).toList();
    }

    /** A person as the accounts service hands one over. */
    private static UserDTO person(String id) {
        UserDTO person = new UserDTO();
        person.setId(id);
        person.setFullName("Name of " + id);
        person.setEmail(id + "@example.com");
        person.setMobileNumber("98" + Math.abs(id.hashCode() % 100_000_000));
        person.setAddressLine("Street of " + id);
        person.setCity("City of " + id);
        person.setPinCode("400001");
        person.setGender("FEMALE");
        return person;
    }

    // ── requests, answers and what they leave behind ───────────────────────────────────────

    private record Answer(int status, String body) {
    }

    private RuleDeployment service(String mode) {
        return behind.giveTo(RuleDeployment.readingIn(mode))
                .start(ReadRule.class, ReadTestsD.class, ApplicantService.class, EnquiryDetailsController.class);
    }

    /** One request to a service started with {@code mode}; what it asked of the mocks stays to be checked. */
    private Answer answer(String mode, SignedInCaller caller, String by, String value) throws Exception {
        if (caller != null) {
            validator.knows(caller);
        }
        try (RuleDeployment service = service(mode)) {
            logs.list.clear(); // the line written at startup has its own test
            clearInvocations(validator, records, guardianLinks, responses, enquiries, accounts);
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(ROUTE);
            if (by != null) {
                request.param(by, value);
            }
            MockHttpServletResponse response = service.routes(EnquiryDetailsController.class)
                    .perform(caller == null ? request : caller.send(request)).andReturn().getResponse();
            return new Answer(response.getStatus(), response.getContentAsString());
        }
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String word, String route, String reason, SignedInCaller caller, String mode) {
        return word + " route=" + route + " reason=" + reason + " user=" + (caller == null ? "-" : caller.userId())
                + " institute=" + (caller == null || caller.selected() == null ? "-" : caller.selected())
                + " mode=" + mode;
    }

    /** The answer is the family of this lead, as the route gives it with the switch off. */
    private void assertFamilyOf(String leadId, Answer answer) throws Exception {
        AudienceResponse lead = leads.get(leadId);
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = JSON.readTree(answer.body());
        assertEquals(lead.getUserId(), body.path("parent").path("id").asText());
        assertEquals("Name of " + lead.getUserId(), body.path("parent").path("name").asText());
        assertEquals(lead.getUserId() + "@example.com", body.path("parent").path("email").asText());
        assertEquals("Street of " + lead.getUserId(), body.path("parent").path("address_line").asText());
        assertEquals(lead.getStudentUserId(), body.path("child").path("id").asText());
        assertEquals("Name of " + lead.getStudentUserId(), body.path("child").path("name").asText());
        assertEquals(lead.getEnquiryId(), body.path("enquiry_id").asText(null));
    }

    /** 403 in plain words, and nothing of any family in it or fetched for it. */
    private void assertRefused(Answer answer) throws Exception {
        assertEquals(403, answer.status(), answer.body());
        assertEquals(REFUSED, JSON.readTree(answer.body()).get("ex").asText());
        assertNothingOfAFamily(answer);
    }

    private void assertNothingOfAFamily(Answer answer) {
        for (String told : List.of("parent-", "child-", "Name of", "Stored", "example.com", "Street of", "lead-",
                ENQUIRY_HERE, ENQUIRY_ELSEWHERE, CODE_HERE, "MOTHER")) {
            assertFalse(answer.body().contains(told), told + " in " + answer.body());
        }
        verifyNoInteractions(accounts);
        verify(enquiries, never()).findById(any());
    }

    private void assertNotFound(String words, Answer answer) throws Exception {
        assertEquals(510, answer.status(), answer.body());
        assertEquals(words, JSON.readTree(answer.body()).get("ex").asText());
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── by enquiry id ──────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("by enquiry id: staff of the enquiry's institute are answered in every mode, with one lookup and no line")
    void byId_staffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            Answer off = answer("off", staff, "enquiryId", ENQUIRY_HERE);
            assertFamilyOf(LEAD_HERE, off);
            assertEquals(CODE_HERE, JSON.readTree(off.body()).get("tracking_id").asText());
            verifyNoInteractions(validator, records, guardianLinks);

            for (String mode : CHECKING) {
                assertEquals(off, answer(mode, staff, "enquiryId", ENQUIRY_HERE), mode + " " + staff);
                assertEquals(List.of(), lines(), mode + " " + staff);
                verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(ENQUIRY_HERE));
                verifyNoMoreInteractions(records);
                verifyNoInteractions(guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("by enquiry id: anyone else is answered as before in off and log, with one line in log, and gets 403 in enforce")
    void byId_anyoneElse() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            Answer off = answer("off", caller, "enquiryId", ENQUIRY_HERE);
            assertFamilyOf(LEAD_HERE, off);
            assertEquals(List.of(), lines(), "off " + caller);
            verifyNoInteractions(validator, records, guardianLinks);

            assertEquals(off, answer("log", caller, "enquiryId", ENQUIRY_HERE), "log " + caller);
            assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byId", "not_staff", caller, "log")), lines());

            assertRefused(answer("enforce", caller, "enquiryId", ENQUIRY_HERE));
            assertEquals(List.of(line("READ_REFUSED", "enquiry.byId", "not_staff", caller, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("by enquiry id: a request without a signed-in caller on it is handled like any other caller who is not staff")
    void byId_noCallerOnTheRequest() throws Exception {
        Answer off = answer("off", null, "enquiryId", ENQUIRY_HERE);
        assertFamilyOf(LEAD_HERE, off);
        assertEquals(off, answer("log", null, "enquiryId", ENQUIRY_HERE));
        assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byId", "not_staff", null, "log")), lines());
        assertRefused(answer("enforce", null, "enquiryId", ENQUIRY_HERE));
    }

    @Test
    @DisplayName("by enquiry id: only staff are looked up; a learner, a parent and a caller without a role cost no lookup")
    void byId_lookupsOfThoseWhoAreNotStaff() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            for (String mode : CHECKING) {
                answer(mode, caller, "enquiryId", ENQUIRY_HERE);
                if (caller == STAFF_ELSEWHERE) {
                    verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(ENQUIRY_HERE));
                    verifyNoMoreInteractions(records);
                } else {
                    verifyNoInteractions(records);
                }
                verifyNoInteractions(guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("by enquiry id: an enquiry that belongs to no institute is answered to no staff in enforce")
    void byId_enquiryOfNoInstitute() throws Exception {
        Answer off = answer("off", ADMIN, "enquiryId", ENQUIRY_OF_NOBODY);
        assertFamilyOf(LEAD_OF_NOBODY, off);
        assertEquals(off, answer("log", ADMIN, "enquiryId", ENQUIRY_OF_NOBODY));
        assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byId", "not_staff", ADMIN, "log")), lines());
        assertRefused(answer("enforce", ADMIN, "enquiryId", ENQUIRY_OF_NOBODY));
    }

    @Test
    @DisplayName("by enquiry id: an id no enquiry has is answered as before, to everyone, without the rule being asked")
    void byId_unknownId() throws Exception {
        String unknown = "99999999-9999-9999-9999-999999999999";
        for (SignedInCaller caller : List.of(ADMIN, LEARNER_HERE, STAFF_ELSEWHERE)) {
            for (String mode : List.of("off", "log", "enforce")) {
                assertNotFound("No enquiry found for ID: " + unknown, answer(mode, caller, "enquiryId", unknown));
                assertEquals(List.of(), lines());
                verifyNoInteractions(validator, records, guardianLinks, accounts);
            }
        }
    }

    @Test
    @DisplayName("by enquiry id: when the institute cannot be looked up, staff are answered and the failed check is written")
    void byId_lookupFails() throws Exception {
        Answer off = answer("off", ADMIN, "enquiryId", ENQUIRY_HERE);
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection to " + ENQUIRY_HERE));
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, ADMIN, "enquiryId", ENQUIRY_HERE), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=enquiry.byId reason=not_staff user=staff-1 institute=" + HERE
                    + " error=IllegalStateException mode=" + mode), lines());
        }
    }

    // ── by phone number ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("by phone: staff of the institute of the newest response with the number are answered in every mode, with one lookup and no line")
    void byPhone_staffOfTheNewestResponsesInstitute() throws Exception {
        Answer off = answer("off", STAFF_ELSEWHERE, "phone", PHONE);
        assertFamilyOf(LEAD_ELSEWHERE, off);
        verifyNoInteractions(validator, records, guardianLinks);

        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, STAFF_ELSEWHERE, "phone", PHONE), mode);
            assertEquals(List.of(), lines(), mode);
            verify(records).institutesByLead(List.of(LEAD_ELSEWHERE));
            verifyNoMoreInteractions(records);
            verify(responses, never()).findByParentMobile(any());
        }
    }

    @Test
    @DisplayName("by phone: a lead that is no enquiry is answered to staff of its institute")
    void byPhone_aLeadWithoutEnquiry() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            Answer off = answer("off", staff, "phone", PHONE_OF_A_PLAIN_LEAD);
            assertFamilyOf(PLAIN_LEAD, off);
            for (String mode : CHECKING) {
                assertEquals(off, answer(mode, staff, "phone", PHONE_OF_A_PLAIN_LEAD), mode + " " + staff);
                assertEquals(List.of(), lines(), mode + " " + staff);
            }
        }
        assertNotFound("No enquiry found for phone: " + PHONE_OF_A_PLAIN_LEAD,
                answer("enforce", STAFF_ELSEWHERE, "phone", PHONE_OF_A_PLAIN_LEAD));
    }

    @Test
    @DisplayName("by phone: staff of another institute that also has the number get the newest response overall in off and log, and the newest of their own institute in enforce")
    void byPhone_staffOfAnotherInstituteWithTheNumber() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            Answer off = answer("off", staff, "phone", PHONE);
            assertFamilyOf(LEAD_ELSEWHERE, off);
            assertEquals(List.of(), lines());
            verifyNoInteractions(validator, records, guardianLinks);

            assertEquals(off, answer("log", staff, "phone", PHONE), "log " + staff);
            assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byPhone", "not_staff", staff, "log")), lines());
            verify(responses, never()).findByParentMobile(any());

            Answer own = answer("enforce", staff, "phone", PHONE);
            assertFamilyOf(LEAD_HERE, own);
            assertEquals(List.of(line("READ_REFUSED", "enquiry.byPhone", "not_staff", staff, "enforce")), lines());
            for (String ofTheOtherInstitute : List.of("parent-2", "child-2", ENQUIRY_ELSEWHERE, "CD34E")) {
                assertFalse(own.body().contains(ofTheOtherInstitute), ofTheOtherInstitute);
            }
            verify(accounts, never()).getUsersWithChildren(List.of("parent-2"));
            verify(accounts).getUsersWithChildren(List.of("parent-1"));
        }
    }

    @Test
    @DisplayName("by phone: staff of an institute without the number get, in enforce, the answer of a number nobody has")
    void byPhone_staffOfAnInstituteWithoutTheNumber() throws Exception {
        SignedInCaller staffOfThird = SignedInCaller.of("third-1").with(THIRD, "ADMIN").selecting(THIRD);
        Answer off = answer("off", staffOfThird, "phone", PHONE);
        assertFamilyOf(LEAD_ELSEWHERE, off);
        assertEquals(off, answer("log", staffOfThird, "phone", PHONE));
        assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byPhone", "not_staff", staffOfThird, "log")), lines());

        Answer none = answer("enforce", staffOfThird, "phone", PHONE);
        assertNotFound("No enquiry found for phone: " + PHONE, none);
        assertNothingOfAFamily(none);
        assertEquals(List.of(line("READ_REFUSED", "enquiry.byPhone", "not_staff", staffOfThird, "enforce")), lines());

        Answer ofNobody = answer("enforce", staffOfThird, "phone", "9000000009");
        assertEquals(none.status(), ofNobody.status());
        assertEquals(JSON.readTree(none.body()).get("ex").asText().replace(PHONE, "9000000009"),
                JSON.readTree(ofNobody.body()).get("ex").asText());
    }

    @Test
    @DisplayName("by phone: a caller who is staff nowhere gets, in enforce, the answer of a number nobody has, and no response is read for it")
    void byPhone_notStaffAnywhere() throws Exception {
        for (SignedInCaller caller : List.of(LEARNER_HERE, ADMIN.selecting(null), SignedInCaller.of("nobody-1").selecting(HERE),
                SignedInCaller.of("parent-7").with(HERE, "PARENT").selecting(HERE))) {
            Answer off = answer("off", caller, "phone", PHONE);
            assertFamilyOf(LEAD_ELSEWHERE, off);
            assertEquals(off, answer("log", caller, "phone", PHONE), "log " + caller);
            assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byPhone", "not_staff", caller, "log")), lines());
            verifyNoInteractions(records);

            Answer none = answer("enforce", caller, "phone", PHONE);
            assertNotFound("No enquiry found for phone: " + PHONE, none);
            assertNothingOfAFamily(none);
            assertEquals(List.of(line("READ_REFUSED", "enquiry.byPhone", "not_staff", caller, "enforce")), lines());
            verify(responses, never()).findByParentMobile(any());
            verifyNoInteractions(records);
        }
        Answer none = answer("enforce", null, "phone", PHONE);
        assertNotFound("No enquiry found for phone: " + PHONE, none);
        assertNothingOfAFamily(none);
    }

    @Test
    @DisplayName("by phone: a number nobody has is answered as before, without the rule being asked")
    void byPhone_unknownNumber() throws Exception {
        for (SignedInCaller caller : List.of(ADMIN, LEARNER_HERE)) {
            for (String mode : List.of("off", "log", "enforce")) {
                assertNotFound("No enquiry found for phone: 9000000009", answer(mode, caller, "phone", "9000000009"));
                assertEquals(List.of(), lines());
                verifyNoInteractions(validator, records, guardianLinks, accounts);
            }
        }
    }

    @Test
    @DisplayName("by phone: when the institute cannot be looked up, the caller is answered as before and the failed check is written")
    void byPhone_lookupFails() throws Exception {
        Answer off = answer("off", ADMIN, "phone", PHONE);
        doThrow(new IllegalStateException("no connection")).when(records).institutesByLead(any());
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, ADMIN, "phone", PHONE), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=enquiry.byPhone reason=not_staff user=staff-1 institute=" + HERE
                    + " error=IllegalStateException mode=" + mode), lines());
        }
    }

    // ── by tracking code ───────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("by tracking code: the parent and the child account of the enquiry are answered in every mode, with one lookup and no line")
    void byCode_theAccountsOfTheEnquiry() throws Exception {
        for (SignedInCaller own : List.of(PARENT_ON_ENQUIRY, CHILD_ON_ENQUIRY)) {
            Answer off = answer("off", own, "enquiryTrackingId", CODE_HERE);
            assertFamilyOf(LEAD_HERE, off);
            verifyNoInteractions(validator, records, guardianLinks);

            for (String mode : CHECKING) {
                assertEquals(off, answer(mode, own, "enquiryTrackingId", CODE_HERE), mode + " " + own);
                assertEquals(List.of(), lines(), mode + " " + own);
                verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(ENQUIRY_HERE));
                verifyNoMoreInteractions(records);
                verifyNoInteractions(guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("by tracking code: a guardian linked to the child of the enquiry is answered in every mode, with no line")
    void byCode_aLinkedGuardian() throws Exception {
        Answer off = answer("off", LINKED_GUARDIAN, "enquiryTrackingId", CODE_HERE);
        assertFamilyOf(LEAD_HERE, off);
        verifyNoInteractions(validator, records, guardianLinks);

        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, LINKED_GUARDIAN, "enquiryTrackingId", CODE_HERE), mode);
            assertEquals(List.of(), lines(), mode);
            verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(ENQUIRY_HERE));
            verifyNoMoreInteractions(records);
            verify(guardianLinks).childrenOf(LINKED_GUARDIAN.userId());
        }
    }

    @Test
    @DisplayName("by tracking code: staff of the enquiry's institute are answered in every mode, with no line")
    void byCode_staffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            Answer off = answer("off", staff, "enquiryTrackingId", CODE_HERE);
            assertFamilyOf(LEAD_HERE, off);
            for (String mode : CHECKING) {
                assertEquals(off, answer(mode, staff, "enquiryTrackingId", CODE_HERE), mode + " " + staff);
                assertEquals(List.of(), lines(), mode + " " + staff);
                verifyNoInteractions(guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("by tracking code: a member signed in with another account causes the line of the account rule, and gets 403 in enforce")
    void byCode_aMemberWithAnotherAccount() throws Exception {
        for (SignedInCaller member : MEMBERS_WITH_ANOTHER_ACCOUNT) {
            Answer off = answer("off", member, "enquiryTrackingId", CODE_HERE);
            assertFamilyOf(LEAD_HERE, off);
            assertEquals(List.of(), lines(), "off " + member);
            verifyNoInteractions(validator, records, guardianLinks);

            assertEquals(off, answer("log", member, "enquiryTrackingId", CODE_HERE), "log " + member);
            assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byTrackingCode.account", "not_own", member, "log")),
                    lines());

            assertRefused(answer("enforce", member, "enquiryTrackingId", CODE_HERE));
            assertEquals(List.of(line("READ_REFUSED", "enquiry.byTrackingCode.account", "not_own", member, "enforce")),
                    lines());
            verify(records).institutesOf(InstituteRecord.ENQUIRY, List.of(ENQUIRY_HERE));
            verifyNoMoreInteractions(records);
        }
    }

    @Test
    @DisplayName("by tracking code: a caller without a role in the enquiry's institute causes the line of the member rule only, and gets 403 in enforce")
    void byCode_notAMember() throws Exception {
        for (SignedInCaller caller : NOT_MEMBERS_HERE) {
            Answer off = answer("off", caller, "enquiryTrackingId", CODE_HERE);
            assertFamilyOf(LEAD_HERE, off);
            assertEquals(List.of(), lines(), "off " + caller);
            verifyNoInteractions(validator, records, guardianLinks);

            assertEquals(off, answer("log", caller, "enquiryTrackingId", CODE_HERE), "log " + caller);
            assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byTrackingCode", "not_member", caller, "log")), lines());
            verifyNoInteractions(guardianLinks);

            assertRefused(answer("enforce", caller, "enquiryTrackingId", CODE_HERE));
            assertEquals(List.of(line("READ_REFUSED", "enquiry.byTrackingCode", "not_member", caller, "enforce")), lines());
            verify(responses, never()).findByEnquiryId(any());
            verifyNoInteractions(guardianLinks);
        }
        Answer off = answer("off", null, "enquiryTrackingId", CODE_HERE);
        assertEquals(off, answer("log", null, "enquiryTrackingId", CODE_HERE));
        assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byTrackingCode", "not_member", null, "log")), lines());
        assertRefused(answer("enforce", null, "enquiryTrackingId", CODE_HERE));
    }

    @Test
    @DisplayName("by tracking code: an enquiry that belongs to no institute has no members")
    void byCode_enquiryOfNoInstitute() throws Exception {
        SignedInCaller parent = SignedInCaller.of("parent-3").with(HERE, "PARENT").selecting(HERE);
        Answer off = answer("off", parent, "enquiryTrackingId", CODE_OF_NOBODY);
        assertFamilyOf(LEAD_OF_NOBODY, off);
        assertEquals(off, answer("log", parent, "enquiryTrackingId", CODE_OF_NOBODY));
        assertEquals(List.of(line("READ_WOULD_REFUSE", "enquiry.byTrackingCode", "not_member", parent, "log")), lines());
        assertRefused(answer("enforce", parent, "enquiryTrackingId", CODE_OF_NOBODY));
    }

    @Test
    @DisplayName("by tracking code: a code no enquiry has is answered as before, without the rule being asked")
    void byCode_unknownCode() throws Exception {
        for (SignedInCaller caller : List.of(PARENT_ON_ENQUIRY, ADMIN, STAFF_ELSEWHERE)) {
            for (String mode : List.of("off", "log", "enforce")) {
                assertNotFound("No enquiry found for tracking ID: QQ00Q", answer(mode, caller, "enquiryTrackingId", "QQ00Q"));
                assertEquals(List.of(), lines());
                verifyNoInteractions(validator, records, guardianLinks, accounts);
            }
        }
    }

    @Test
    @DisplayName("by tracking code: when the institute cannot be looked up, the caller is answered, one failed check is written and the account rule is not asked")
    void byCode_instituteLookupFails() throws Exception {
        SignedInCaller member = MEMBERS_WITH_ANOTHER_ACCOUNT.get(0);
        Answer off = answer("off", member, "enquiryTrackingId", CODE_HERE);
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection"));
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, member, "enquiryTrackingId", CODE_HERE), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=enquiry.byTrackingCode reason=not_member user=" + member.userId()
                    + " institute=" + HERE + " error=IllegalStateException mode=" + mode), lines());
            verifyNoInteractions(guardianLinks);
        }
    }

    @Test
    @DisplayName("by tracking code: when the guardian link cannot be read, the member is answered and the failed check is written")
    void byCode_guardianLookupFails() throws Exception {
        SignedInCaller member = MEMBERS_WITH_ANOTHER_ACCOUNT.get(0);
        Answer off = answer("off", member, "enquiryTrackingId", CODE_HERE);
        when(guardianLinks.childrenOf(anyString())).thenThrow(new IllegalStateException("no answer"));
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, member, "enquiryTrackingId", CODE_HERE), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=enquiry.byTrackingCode.account reason=not_own user="
                    + member.userId() + " institute=" + HERE + " error=IllegalStateException mode=" + mode), lines());
        }
    }

    // ── every lookup ───────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a platform super admin is answered by every lookup in every mode, with no line and nothing looked up")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(THIRD);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(platform.userId())) {
            Map<String, List<String>> lookups = new LinkedHashMap<>();
            lookups.put(LEAD_HERE, List.of("enquiryId", ENQUIRY_HERE));
            lookups.put(LEAD_OF_NOBODY, List.of("enquiryId", ENQUIRY_OF_NOBODY));
            lookups.put(LEAD_ELSEWHERE, List.of("phone", PHONE));
            for (String mode : List.of("off", "log", "enforce")) {
                for (Map.Entry<String, List<String>> lookup : lookups.entrySet()) {
                    assertFamilyOf(lookup.getKey(), answer(mode, platform, lookup.getValue().get(0), lookup.getValue().get(1)));
                    assertEquals(List.of(), lines(), mode + " " + lookup.getValue());
                    verifyNoInteractions(records, guardianLinks);
                }
                assertFamilyOf(LEAD_HERE, answer(mode, platform, "enquiryTrackingId", CODE_HERE));
                assertEquals(List.of(), lines(), mode + " by tracking code");
                verifyNoInteractions(records, guardianLinks);
            }
            // The list does not make another caller pass.
            assertRefused(answer("enforce", LEARNER_HERE, "enquiryId", ENQUIRY_HERE));
        }
    }

    @Test
    @DisplayName("a request that names nothing to look up is answered as before in every mode")
    void nothingToLookUp() throws Exception {
        for (String mode : List.of("off", "log", "enforce")) {
            assertNotFound("Please provide either enquiryId, enquiryTrackingId, or phone", answer(mode, ADMIN, null, null));
            assertEquals(List.of(), lines());
            verifyNoInteractions(validator, records, guardianLinks, responses, enquiries, accounts);
        }
    }

    @Test
    @DisplayName("whose enquiry it is decides: once it belongs to the other institute, that institute's staff are answered and this one's are not")
    void theInstituteOfTheEnquiryDecides() throws Exception {
        instituteOfLead.put(LEAD_HERE, ELSEWHERE);
        assertFamilyOf(LEAD_HERE, answer("enforce", STAFF_ELSEWHERE, "enquiryId", ENQUIRY_HERE));
        assertRefused(answer("enforce", ADMIN, "enquiryId", ENQUIRY_HERE));
        assertTrue(lines().get(0).startsWith("READ_REFUSED route=enquiry.byId reason=not_staff user=staff-1"));
    }
}
