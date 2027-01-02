package vacademy.io.admin_core_service.features.audience;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.OpenStaffAddresses;
import vacademy.io.admin_core_service.features.audience.controller.PublicAudienceController;
import vacademy.io.admin_core_service.features.audience.dto.AudienceDTO;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.common.dto.InstituteCustomFieldDTO;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the lead form route that needs no sign-in
 * ({@code GET /open/v1/audience/campaign/{instituteId}/{audienceId}}) answers to each kind of
 * caller, for each value of {@code open.staff-addresses.answer}.
 */
class LeadFormAnswerStaffDetailsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER = "inst-2";
    private static final String FORM = "aud-1";
    private static final String SUPER_ADMIN_ID = "ops-1";

    private static final String RECIPIENTS = "lead-desk@example.com, head@example.com";
    private static final String CREATOR = "user-creator";
    private static final long STARTS = 1_767_225_600_000L;
    private static final long ENDS = 1_798_761_599_000L;

    private static final String OTHER_SETTINGS =
            "\"postSubmitConfiguration\":{\"enabled\":true,\"successTitle\":\"Thank you\"},"
                    + "\"formAppearance\":{\"headline\":\"Admissions 2027\"},"
                    + "\"contactVerification\":{\"email\":{\"enabled\":true,\"onForm\":true}}";
    /** A form with its own counsellor allocation. */
    private static final String SETTINGS = "{" + OTHER_SETTINGS
            + ",\"SCHOOL_SETTING\":{\"data\":{\"COUNSELLOR_ALLOCATION_SETTING\":{\"data\":{"
            + "\"autoAssignEnabled\":true,\"counsellorIds\":[\"user-a\",\"user-b\"],"
            + "\"counsellorWeights\":{\"user-a\":3,\"user-b\":2}}}}}}";
    private static final String SETTINGS_WITHOUT_COUNSELLORS = "{" + OTHER_SETTINGS
            + ",\"SCHOOL_SETTING\":{\"data\":{\"COUNSELLOR_ALLOCATION_SETTING\":{\"data\":{"
            + "\"autoAssignEnabled\":true}}}}}";
    /** A form without an allocation of its own. */
    private static final String PLAIN_SETTINGS = "{ " + OTHER_SETTINGS + " }";

    /** Stands in for the env allowlist, which a unit test cannot set. */
    private final InstituteAccessValidator validator = new InstituteAccessValidator() {
        @Override
        public boolean isPlatformSuperAdmin(CustomUserDetails user) {
            return user != null && SUPER_ADMIN_ID.equals(user.getUserId());
        }
    };

    private AudienceRepository audiences;
    private AudienceService service;
    private OpenStaffAddresses staffAddresses;
    private PublicAudienceController controller;
    private Audience stored;
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void setUp() {
        audiences = mock(AudienceRepository.class);
        InstituteCustomFiledService customFields = mock(InstituteCustomFiledService.class);
        service = new AudienceService();
        ReflectionTestUtils.setField(service, "audienceRepository", audiences);
        ReflectionTestUtils.setField(service, "instituteCustomFiledService", customFields);
        staffAddresses = new OpenStaffAddresses(new OpenRouteGuard("enforce"), validator);
        controller = new PublicAudienceController();
        ReflectionTestUtils.setField(controller, "audienceService", service);
        ReflectionTestUtils.setField(controller, "staffAddresses", staffAddresses);

        stored = filledForm(SETTINGS);
        when(audiences.findByIdAndInstituteId(FORM, INSTITUTE)).thenAnswer(call -> Optional.of(stored));
        when(customFields.findCustomFieldsAsJson(anyString(), anyString(), anyString()))
                .thenReturn(List.of(InstituteCustomFieldDTO.builder().id("icf-1").fieldId("cf-1")
                        .instituteId(INSTITUTE).type("AUDIENCE_FORM").typeId(FORM).individualOrder(1)
                        .isMandatory(true).status("ACTIVE").build()));

        logger = (Logger) LoggerFactory.getLogger(OpenStaffAddresses.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    // ── the stored form and the answers expected for it ───────────────────────

    private static Audience filledForm(String settingJson) {
        Audience form = new Audience();
        form.setId(FORM);
        form.setInstituteId(INSTITUTE);
        form.setCampaignName("Admissions 2027");
        form.setCampaignType("WEBSITE");
        form.setDescription("Enquiry form");
        form.setCampaignObjective("LEAD_GENERATION");
        form.setStartDate(new Timestamp(STARTS));
        form.setEndDate(new Timestamp(ENDS));
        form.setStatus("ACTIVE");
        form.setJsonWebMetadata("{\"embed\":\"compact\"}");
        form.setToNotify(RECIPIENTS);
        form.setSendRespondentEmail(true);
        form.setSessionId("session-1");
        form.setSettingJson(settingJson);
        form.setDefaultInitialScore(20);
        form.setSubOrgId("sub-1");
        form.setTagsJson("{\"course\":\"MBA\"}");
        form.setCreatedByUserId(CREATOR);
        return form;
    }

    /** A form on which nothing but its name was ever filled. */
    private static Audience unfilledForm() {
        Audience form = new Audience();
        form.setId(FORM);
        form.setInstituteId(INSTITUTE);
        form.setCampaignName("Walk in");
        return form;
    }

    /** The answer of the filled form, key by key, with the three parts as given. */
    private static ObjectNode expected(String toNotify, String createdBy, String settingJson) {
        ObjectNode field = JSON.createObjectNode();
        field.put("id", "icf-1").put("field_id", "cf-1").put("institute_id", INSTITUTE)
                .put("type", "AUDIENCE_FORM").put("type_id", FORM).putNull("group_name").putNull("custom_field")
                .put("individual_order", 1).putNull("group_internal_order").put("is_mandatory", true)
                .put("status", "ACTIVE");
        ObjectNode answer = JSON.createObjectNode();
        answer.put("id", FORM).put("institute_id", INSTITUTE).put("campaign_name", "Admissions 2027")
                .put("campaign_type", "WEBSITE").put("description", "Enquiry form")
                .put("campaign_objective", "LEAD_GENERATION").put("start_date_local", STARTS)
                .put("end_date_local", ENDS).put("status", "ACTIVE")
                .put("json_web_metadata", "{\"embed\":\"compact\"}").put("to_notify", toNotify)
                .put("send_respondent_email", true).put("session_id", "session-1")
                .put("setting_json", settingJson).put("created_by_user_id", createdBy)
                .put("default_initial_score", 20).put("sub_org_id", "sub-1").putNull("pool_id")
                .putNull("pool_name").putNull("tags");
        answer.putArray("institute_custom_fields").add(field);
        return answer;
    }

    private static ObjectNode wholeAnswer() {
        return expected(RECIPIENTS, CREATOR, SETTINGS);
    }

    private static ObjectNode reducedAnswer() {
        return expected(null, null, SETTINGS_WITHOUT_COUNSELLORS);
    }

    /** The form as the service builds it, which is the answer of the route with the value full. */
    private AudienceDTO asBuilt() {
        return service.getCampaignById(FORM, INSTITUTE);
    }

    // ── callers ───────────────────────────────────────────────────────────────

    private enum Caller {
        /** The public form page: no sign-in token. */
        NO_TOKEN,
        STAFF_ADMIN, STAFF_TEACHER, STAFF_COUNSELLOR, SUPER_ADMIN,
        LEARNER, STAFF_OF_ANOTHER_INSTITUTE, TOKEN_NOT_ACCEPTED;

        boolean staffOfTheInstitute() {
            return this == STAFF_ADMIN || this == STAFF_TEACHER || this == STAFF_COUNSELLOR || this == SUPER_ADMIN;
        }
    }

    private static CustomUserDetails account(String userId, boolean root, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId + "@example.com");
        dto.setFullName("Test User");
        dto.setRootUser(root);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** Signs the caller in for this thread; returns the institute header and whether a token is sent. */
    private static String[] signIn(Caller caller) {
        SecurityContextHolder.clearContext();
        CustomUserDetails account = switch (caller) {
            case STAFF_ADMIN -> account("staff-1", false, "ADMIN");
            case STAFF_TEACHER -> account("staff-2", true, "TEACHER");
            case STAFF_COUNSELLOR -> account("staff-3", false, "COUNSELLOR");
            case SUPER_ADMIN -> account(SUPER_ADMIN_ID, false);
            case LEARNER -> account("learner-1", true, "STUDENT");
            case STAFF_OF_ANOTHER_INSTITUTE -> account("staff-9", false, "ADMIN");
            default -> null;
        };
        if (account != null) {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(account, null, account.getAuthorities()));
        }
        String clientId = switch (caller) {
            case NO_TOKEN -> null;
            case STAFF_OF_ANOTHER_INSTITUTE, SUPER_ADMIN -> OTHER;
            default -> INSTITUTE;
        };
        return new String[]{clientId, caller == Caller.NO_TOKEN ? null : "Bearer header.payload.signature"};
    }

    /** The body the route answers this caller with. */
    private AudienceDTO body(Caller caller) {
        String[] headers = signIn(caller);
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (headers[0] != null) {
            request.addHeader("clientId", headers[0]);
        }
        if (headers[1] != null) {
            request.addHeader("Authorization", headers[1]);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return controller.getCampaign(INSTITUTE, FORM, request).getBody();
    }

    private JsonNode answer(String value, Caller caller) {
        ReflectionTestUtils.setField(staffAddresses, "answer", value);
        return JSON.valueToTree(body(caller));
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    // ── full ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("with no value set, every caller is answered with the form as the service builds it")
    void answerIsUnchangedWithNoValueSet() throws Exception {
        String asBuilt = JSON.writeValueAsString(asBuilt());
        assertEquals(wholeAnswer(), JSON.readTree(asBuilt));

        for (Caller caller : Caller.values()) {
            AudienceDTO body = body(caller);
            assertEquals(asBuilt, JSON.writeValueAsString(body), "caller: " + caller);
            assertEquals(wholeAnswer(), JSON.valueToTree(body), "caller: " + caller);
        }
    }

    @Test
    @DisplayName("full: every caller is answered with the form as the service builds it")
    void fullAnswer() throws Exception {
        String asBuilt = JSON.writeValueAsString(asBuilt());

        for (Caller caller : Caller.values()) {
            JsonNode answer = answer("full", caller);
            assertEquals(wholeAnswer(), answer, "caller: " + caller);
            assertEquals(asBuilt, JSON.writeValueAsString(answer), "caller: " + caller);
            assertEquals(RECIPIENTS, answer.get("to_notify").asText(), "caller: " + caller);
            assertEquals(CREATOR, answer.get("created_by_user_id").asText(), "caller: " + caller);
            assertEquals(SETTINGS, answer.get("setting_json").asText(), "caller: " + caller);
        }
    }

    @Test
    @DisplayName("full: a form on which nothing was filled is answered with the same keys, empty")
    void fullAnswerOfAnUnfilledForm() throws Exception {
        stored = unfilledForm();
        String asBuilt = JSON.writeValueAsString(asBuilt());

        for (Caller caller : Caller.values()) {
            JsonNode answer = answer("full", caller);
            assertEquals(asBuilt, JSON.writeValueAsString(answer), "caller: " + caller);
            assertEquals(wholeAnswer().size(), answer.size(), "caller: " + caller);
            assertTrue(answer.has("to_notify") && answer.get("to_notify").isNull(), "caller: " + caller);
            assertTrue(answer.has("created_by_user_id") && answer.get("created_by_user_id").isNull(),
                    "caller: " + caller);
            assertTrue(answer.has("setting_json") && answer.get("setting_json").isNull(), "caller: " + caller);
        }
    }

    // ── minimal ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("minimal: staff of the institute and platform super admins get the whole answer")
    void minimalAnswerForStaff() throws Exception {
        String asBuilt = JSON.writeValueAsString(asBuilt());

        for (Caller caller : Caller.values()) {
            if (!caller.staffOfTheInstitute()) {
                continue;
            }
            JsonNode answer = answer("minimal", caller);
            assertEquals(wholeAnswer(), answer, "caller: " + caller);
            assertEquals(asBuilt, JSON.writeValueAsString(answer), "caller: " + caller);
        }
        assertTrue(lines().isEmpty());
    }

    @Test
    @DisplayName("minimal: every other caller gets the answer with the staff details unfilled")
    void minimalAnswerForEveryOtherCaller() throws Exception {
        for (Caller caller : Caller.values()) {
            if (caller.staffOfTheInstitute()) {
                continue;
            }
            // The same caller is answered with the staff details when the value is full.
            JsonNode whole = answer("full", caller);
            assertEquals(wholeAnswer(), whole, "caller: " + caller);
            assertTrue(whole.toString().contains("lead-desk@example.com"), "caller: " + caller);
            assertTrue(whole.toString().contains(CREATOR), "caller: " + caller);
            assertTrue(whole.toString().contains("user-a"), "caller: " + caller);

            JsonNode answer = answer("minimal", caller);
            assertEquals(reducedAnswer(), answer, "caller: " + caller);
            // The fields stay in the answer, so a page that reads them finds them empty.
            assertTrue(answer.has("to_notify") && answer.get("to_notify").isNull(), "caller: " + caller);
            assertTrue(answer.has("created_by_user_id") && answer.get("created_by_user_id").isNull(),
                    "caller: " + caller);
            String text = answer.toString();
            assertFalse(text.contains("lead-desk@example.com"), text);
            assertFalse(text.contains("head@example.com"), text);
            assertFalse(text.contains(CREATOR), text);
            assertFalse(text.contains("user-a"), text);
            assertFalse(text.contains("user-b"), text);
        }
    }

    @Test
    @DisplayName("minimal: the fields left out look as they do on a form where they were never filled")
    void fieldsLeftOutLookNeverFilled() {
        JsonNode reduced = answer("minimal", Caller.NO_TOKEN);
        stored = unfilledForm();
        JsonNode neverFilled = answer("full", Caller.NO_TOKEN);

        for (String key : List.of("to_notify", "created_by_user_id")) {
            assertTrue(neverFilled.has(key), key);
            assertEquals(neverFilled.get(key), reduced.get(key), key);
        }
        assertEquals(neverFilled.size(), reduced.size());
    }

    @Test
    @DisplayName("minimal: everything the form page reads is the same as with full")
    void whatTheFormPageReadsIsUnchanged() throws Exception {
        JsonNode whole = answer("full", Caller.NO_TOKEN);
        JsonNode reduced = answer("minimal", Caller.NO_TOKEN);

        for (String key : List.of("id", "institute_id", "campaign_name", "campaign_type", "description",
                "campaign_objective", "start_date_local", "end_date_local", "status", "json_web_metadata",
                "send_respondent_email", "session_id", "default_initial_score", "sub_org_id", "pool_id",
                "pool_name", "tags", "institute_custom_fields")) {
            assertEquals(whole.get(key), reduced.get(key), key);
        }
        JsonNode settings = JSON.readTree(reduced.get("setting_json").asText());
        JsonNode wholeSettings = JSON.readTree(whole.get("setting_json").asText());
        for (String key : List.of("postSubmitConfiguration", "formAppearance", "contactVerification")) {
            assertEquals(wholeSettings.get(key), settings.get(key), key);
        }
        assertEquals(JSON.readTree(SETTINGS_WITHOUT_COUNSELLORS), settings);
    }

    @Test
    @DisplayName("minimal: the settings text of a form without counsellor ids is the same string")
    void settingsTextWithoutCounsellorIds() {
        stored = filledForm(PLAIN_SETTINGS);

        assertEquals(PLAIN_SETTINGS, answer("minimal", Caller.NO_TOKEN).get("setting_json").asText());
        assertEquals(PLAIN_SETTINGS, answer("full", Caller.NO_TOKEN).get("setting_json").asText());
    }

    @Test
    @DisplayName("minimal: a form on which nothing was filled is answered as with full")
    void minimalAnswerOfAnUnfilledForm() throws Exception {
        stored = unfilledForm();
        String asBuilt = JSON.writeValueAsString(asBuilt());

        for (Caller caller : Caller.values()) {
            assertEquals(asBuilt, JSON.writeValueAsString(answer("minimal", caller)), "caller: " + caller);
        }
    }

    @Test
    @DisplayName("a reduced answer changes neither the stored form nor what the service builds from it")
    void storedFormIsNotChanged() throws Exception {
        String asBuilt = JSON.writeValueAsString(asBuilt());

        assertEquals(reducedAnswer(), answer("minimal", Caller.NO_TOKEN));
        assertEquals(reducedAnswer(), answer("minimal", Caller.LEARNER));

        assertEquals(RECIPIENTS, stored.getToNotify());
        assertEquals(CREATOR, stored.getCreatedByUserId());
        assertEquals(SETTINGS, stored.getSettingJson());
        // The same service method is read by other code, which gets the whole form.
        assertEquals(asBuilt, JSON.writeValueAsString(asBuilt()));
        assertEquals(wholeAnswer(), answer("minimal", Caller.STAFF_ADMIN));
    }

    // ── the line ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a caller with a token who is not staff writes the line; applied says whether the answer was reduced")
    void lineOfACallerWithAToken() {
        assertEquals(reducedAnswer(), answer("minimal", Caller.LEARNER));
        assertEquals(List.of("OPEN_STAFF_ADDRESSES_REDUCED route=campaign reason=not_staff institute=inst-1 applied=true"),
                lines());

        logs.list.clear();
        staffAddresses = new OpenStaffAddresses(new OpenRouteGuard("enforce"), validator);
        ReflectionTestUtils.setField(controller, "staffAddresses", staffAddresses);
        assertEquals(wholeAnswer(), answer("full", Caller.LEARNER));
        assertEquals(wholeAnswer(), answer("full", Caller.STAFF_OF_ANOTHER_INSTITUTE));
        assertEquals(wholeAnswer(), answer("full", Caller.TOKEN_NOT_ACCEPTED));
        assertEquals(List.of(
                "OPEN_STAFF_ADDRESSES_REDUCED route=campaign reason=not_staff institute=inst-1 applied=false",
                "OPEN_STAFF_ADDRESSES_REDUCED route=campaign reason=other_institute institute=inst-1 applied=false",
                "OPEN_STAFF_ADDRESSES_REDUCED route=campaign reason=token_not_accepted institute=inst-1 applied=false"),
                lines());
        for (String line : lines()) {
            assertFalse(line.contains("@"), line);
        }
    }

    @Test
    @DisplayName("the public form page and staff write no line")
    void noLineWithoutATokenOrForStaff() {
        for (String value : List.of("full", "minimal")) {
            answer(value, Caller.NO_TOKEN);
            answer(value, Caller.STAFF_ADMIN);
            answer(value, Caller.SUPER_ADMIN);
        }
        assertTrue(lines().isEmpty());
    }

    // ── the request as it is sent ─────────────────────────────────────────────

    private JsonNode answerToTheRequest(String value, Caller caller) throws Exception {
        ReflectionTestUtils.setField(staffAddresses, "answer", value);
        String[] headers = signIn(caller);
        MockHttpServletRequestBuilder request =
                get("/admin-core-service/open/v1/audience/campaign/{instituteId}/{audienceId}", INSTITUTE, FORM);
        if (headers[0] != null) {
            request.header("clientId", headers[0]);
        }
        if (headers[1] != null) {
            request.header("Authorization", headers[1]);
        }
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        return JSON.readTree(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    @DisplayName("the request of the public form page, with no login, gets the whole answer or the reduced one")
    void requestOfThePublicFormPage() throws Exception {
        assertEquals(wholeAnswer(), answerToTheRequest("full", Caller.NO_TOKEN));

        JsonNode reduced = answerToTheRequest("minimal", Caller.NO_TOKEN);
        assertEquals(reducedAnswer(), reduced);
        assertTrue(reduced.has("to_notify") && reduced.get("to_notify").isNull());
        assertTrue(reduced.has("created_by_user_id") && reduced.get("created_by_user_id").isNull());
    }

    @Test
    @DisplayName("the request of a staff screen, with its token and institute header, gets the whole answer")
    void requestOfAStaffScreen() throws Exception {
        assertEquals(wholeAnswer(), answerToTheRequest("full", Caller.STAFF_ADMIN));
        assertEquals(wholeAnswer(), answerToTheRequest("minimal", Caller.STAFF_ADMIN));
        // The same request from a learner's session is answered without the staff details.
        assertEquals(reducedAnswer(), answerToTheRequest("minimal", Caller.LEARNER));
    }

    // ── a form that is not there ──────────────────────────────────────────────

    @Test
    @DisplayName("a form that does not exist in the institute is refused the same way with either value")
    void unknownForm() {
        when(audiences.findByIdAndInstituteId("no-such-form", INSTITUTE)).thenReturn(Optional.empty());

        for (String value : List.of("full", "minimal")) {
            ReflectionTestUtils.setField(staffAddresses, "answer", value);
            signIn(Caller.TOKEN_NOT_ACCEPTED);
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader("Authorization", "Bearer header.payload.signature");
            VacademyException refused = assertThrows(VacademyException.class,
                    () -> controller.getCampaign(INSTITUTE, "no-such-form", request), value);
            assertEquals("Audience not found", refused.getMessage(), value);
        }
        assertTrue(lines().isEmpty());
    }
}
