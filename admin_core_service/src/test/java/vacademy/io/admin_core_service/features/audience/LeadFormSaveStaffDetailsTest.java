package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.OpenStaffAddresses;
import vacademy.io.admin_core_service.features.audience.controller.AudienceController;
import vacademy.io.admin_core_service.features.audience.controller.PublicAudienceController;
import vacademy.io.admin_core_service.features.audience.dto.AudienceDTO;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What the lead list update ({@code PUT /v1/audience/campaign/{audienceId}}) stores for the
 * parts that the lead form answer leaves out for some callers ({@code to_notify}, the creator's
 * id and the counsellor ids of the list's own allocation block), for each value of
 * {@code open.staff-addresses.answer}.
 */
class LeadFormSaveStaffDetailsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSTITUTE = "inst-1";
    private static final String FORM = "aud-1";

    private static final String RECIPIENTS = "lead-desk@example.com, head@example.com";
    private static final String CREATOR = "user-creator";

    private static final String ALLOCATION_START =
            "{\"formAppearance\":{\"headline\":\"Admissions 2027\"},"
                    + "\"SCHOOL_SETTING\":{\"data\":{\"COUNSELLOR_ALLOCATION_SETTING\":{\"data\":{"
                    + "\"autoAssignEnabled\":true";
    private static final String ALLOCATION_END = "}}}}}";
    /** A list with its own counsellor allocation. */
    private static final String SETTINGS = ALLOCATION_START
            + ",\"counsellorIds\":[\"user-a\",\"user-b\"],\"counsellorWeights\":{\"user-a\":3,\"user-b\":2}"
            + ALLOCATION_END;
    /** The same text as a caller without the staff details receives it. */
    private static final String SETTINGS_WITHOUT_COUNSELLORS = ALLOCATION_START + ALLOCATION_END;
    private static final String SETTINGS_WITH_EMPTY_COUNSELLORS = ALLOCATION_START
            + ",\"counsellorIds\":[],\"counsellorWeights\":{}" + ALLOCATION_END;
    private static final String SETTINGS_WITH_OTHER_COUNSELLORS = ALLOCATION_START
            + ",\"counsellorIds\":[\"user-c\"],\"counsellorWeights\":{\"user-c\":1}" + ALLOCATION_END;

    private final InstituteAccessValidator validator = new InstituteAccessValidator();

    private AudienceService service;
    private OpenStaffAddresses staffAddresses;
    private PublicAudienceController formRoute;
    private AudienceController updateRoute;
    private Audience stored;

    @BeforeEach
    void setUp() {
        AudienceRepository audiences = mock(AudienceRepository.class);
        service = new AudienceService();
        ReflectionTestUtils.setField(service, "audienceRepository", audiences);
        ReflectionTestUtils.setField(service, "instituteCustomFiledService", mock(InstituteCustomFiledService.class));
        ReflectionTestUtils.setField(service, "instituteRepository", mock(InstituteRepository.class));
        staffAddresses = new OpenStaffAddresses(new OpenRouteGuard("enforce"), validator);
        formRoute = new PublicAudienceController();
        ReflectionTestUtils.setField(formRoute, "audienceService", service);
        ReflectionTestUtils.setField(formRoute, "staffAddresses", staffAddresses);
        updateRoute = new AudienceController();
        ReflectionTestUtils.setField(updateRoute, "audienceService", service);
        ReflectionTestUtils.setField(updateRoute, "staffAddresses", staffAddresses);

        stored = new Audience();
        stored.setId(FORM);
        stored.setInstituteId(INSTITUTE);
        stored.setCampaignName("Admissions 2027");
        stored.setStatus("ACTIVE");
        stored.setToNotify(RECIPIENTS);
        stored.setSettingJson(SETTINGS);
        stored.setCreatedByUserId(CREATOR);
        when(audiences.findById(FORM)).thenAnswer(call -> Optional.of(stored));
        when(audiences.findByIdAndInstituteId(FORM, INSTITUTE)).thenAnswer(call -> Optional.of(stored));
        when(audiences.saveAndFlush(any(Audience.class))).thenAnswer(call -> call.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    // ── callers and bodies ────────────────────────────────────────────────────

    private static CustomUserDetails account(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId + "@example.com");
        dto.setFullName("Test User");
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private static final CustomUserDetails STAFF = account("staff-1", "ADMIN");

    /** The lead form answer as a caller with no sign-in token receives it. */
    private AudienceDTO answerWithoutSignIn() {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return formRoute.getCampaign(INSTITUTE, FORM, request).getBody();
    }

    /** The lead form answer as staff of the institute receive it. */
    private AudienceDTO answerForStaff() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(STAFF, null, STAFF.getAuthorities()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        request.addHeader("Authorization", "Bearer header.payload.signature");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return formRoute.getCampaign(INSTITUTE, FORM, request).getBody();
    }

    /** A save request made from an answer: every key of it is sent back, as a client that edits one part does. */
    private static AudienceDTO sentBack(AudienceDTO answer) throws Exception {
        ObjectNode body = JSON.valueToTree(answer);
        body.remove("institute_custom_fields");
        body.put("description", "Edited");
        return JSON.treeToValue(body, AudienceDTO.class);
    }

    private static AudienceDTO body(String toNotify, String settingJson) {
        return AudienceDTO.builder().instituteId(INSTITUTE).campaignName("Admissions 2027")
                .toNotify(toNotify).settingJson(settingJson).createdByUserId("user-editor").build();
    }

    private ResponseEntity<String> save(String value, AudienceDTO body) {
        ReflectionTestUtils.setField(staffAddresses, "answer", value);
        return updateRoute.updateCampaign(FORM, body, STAFF);
    }

    private static JsonNode tree(String json) throws Exception {
        return JSON.readTree(json);
    }

    // ── full ──────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("full: the body's values are stored as sent, as the two-argument update stores them")
    void fullStoresTheBodyAsSent() {
        for (String value : new String[]{"full", "anything-else"}) {
            stored.setToNotify(RECIPIENTS);
            stored.setSettingJson(SETTINGS);
            ResponseEntity<String> answer = save(value, body(null, SETTINGS_WITHOUT_COUNSELLORS));
            assertEquals(FORM, answer.getBody(), value);
            assertEquals(200, answer.getStatusCode().value(), value);
            assertNull(stored.getToNotify(), value);
            assertSame(SETTINGS_WITHOUT_COUNSELLORS, stored.getSettingJson(), value);

            stored.setToNotify(RECIPIENTS);
            save(value, body("", SETTINGS_WITH_EMPTY_COUNSELLORS));
            assertEquals("", stored.getToNotify(), value);
            assertSame(SETTINGS_WITH_EMPTY_COUNSELLORS, stored.getSettingJson(), value);

            save(value, body("new-desk@example.com", SETTINGS_WITH_OTHER_COUNSELLORS));
            assertEquals("new-desk@example.com", stored.getToNotify(), value);
            assertSame(SETTINGS_WITH_OTHER_COUNSELLORS, stored.getSettingJson(), value);
        }

        // The update without the third argument is the same code path.
        stored.setToNotify(RECIPIENTS);
        stored.setSettingJson(SETTINGS);
        assertEquals(FORM, service.updateCampaign(FORM, body(null, SETTINGS_WITHOUT_COUNSELLORS)));
        assertNull(stored.getToNotify());
        assertSame(SETTINGS_WITHOUT_COUNSELLORS, stored.getSettingJson());
        assertEquals(CREATOR, stored.getCreatedByUserId());
    }

    @Test
    @DisplayName("a controller built without the switch stores the body as sent")
    void withoutTheSwitchTheBodyIsStoredAsSent() {
        ReflectionTestUtils.setField(updateRoute, "staffAddresses", null);

        assertEquals(FORM, updateRoute.updateCampaign(FORM, body(null, SETTINGS_WITHOUT_COUNSELLORS), STAFF).getBody());

        assertNull(stored.getToNotify());
        assertSame(SETTINGS_WITHOUT_COUNSELLORS, stored.getSettingJson());
    }

    // ── minimal ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("minimal: a body that does not carry the staff details keeps the stored ones")
    void minimalKeepsWhatTheBodyDoesNotCarry() throws Exception {
        ResponseEntity<String> answer = save("minimal", body(null, SETTINGS_WITHOUT_COUNSELLORS));

        assertEquals(FORM, answer.getBody());
        assertEquals(200, answer.getStatusCode().value());
        assertEquals(RECIPIENTS, stored.getToNotify());
        assertEquals(tree(SETTINGS), tree(stored.getSettingJson()));
        assertEquals(CREATOR, stored.getCreatedByUserId());

        // The same body with the value full: the stored ones are replaced by what was sent.
        save("full", body(null, SETTINGS_WITHOUT_COUNSELLORS));
        assertNull(stored.getToNotify());
        assertEquals(tree(SETTINGS_WITHOUT_COUNSELLORS), tree(stored.getSettingJson()));
    }

    @Test
    @DisplayName("minimal: an empty value still clears")
    void minimalStillClears() {
        save("minimal", body("", SETTINGS_WITH_EMPTY_COUNSELLORS));

        assertEquals("", stored.getToNotify());
        assertSame(SETTINGS_WITH_EMPTY_COUNSELLORS, stored.getSettingJson());
    }

    @Test
    @DisplayName("minimal: new values replace the stored ones")
    void minimalReplaces() {
        save("minimal", body("new-desk@example.com", SETTINGS_WITH_OTHER_COUNSELLORS));

        assertEquals("new-desk@example.com", stored.getToNotify());
        assertSame(SETTINGS_WITH_OTHER_COUNSELLORS, stored.getSettingJson());
    }

    @Test
    @DisplayName("minimal: a body without settings text leaves the stored text, as with full")
    void bodyWithoutSettingsText() {
        for (String value : new String[]{"minimal", "full"}) {
            stored.setSettingJson(SETTINGS);
            save(value, body(RECIPIENTS, null));
            assertSame(SETTINGS, stored.getSettingJson(), value);
            save(value, body(RECIPIENTS, " "));
            assertSame(SETTINGS, stored.getSettingJson(), value);
        }
    }

    // ── an answer that is sent back ───────────────────────────────────────────

    @Test
    @DisplayName("minimal: the answer given without the staff details, sent back whole, leaves them stored")
    void reducedAnswerSentBack() throws Exception {
        ReflectionTestUtils.setField(staffAddresses, "answer", "minimal");
        AudienceDTO reduced = answerWithoutSignIn();
        assertNull(reduced.getToNotify());
        assertNull(reduced.getCreatedByUserId());
        assertEquals(tree(SETTINGS_WITHOUT_COUNSELLORS), tree(reduced.getSettingJson()));

        assertEquals(FORM, save("minimal", sentBack(reduced)).getBody());

        assertEquals(RECIPIENTS, stored.getToNotify());
        assertEquals(CREATOR, stored.getCreatedByUserId());
        assertEquals(tree(SETTINGS), tree(stored.getSettingJson()));
        assertEquals("Edited", stored.getDescription());
    }

    @Test
    @DisplayName("the answer given to staff, sent back whole, stores the same values with either value")
    void wholeAnswerSentBack() throws Exception {
        for (String value : new String[]{"full", "minimal"}) {
            stored.setDescription(null);
            ReflectionTestUtils.setField(staffAddresses, "answer", value);
            AudienceDTO whole = answerForStaff();
            assertEquals(RECIPIENTS, whole.getToNotify(), value);
            assertEquals(SETTINGS, whole.getSettingJson(), value);

            assertEquals(FORM, save(value, sentBack(whole)).getBody(), value);

            assertEquals(RECIPIENTS, stored.getToNotify(), value);
            assertEquals(CREATOR, stored.getCreatedByUserId(), value);
            assertEquals(SETTINGS, stored.getSettingJson(), value);
            assertEquals("Edited", stored.getDescription(), value);
        }
    }

    @Test
    @DisplayName("staff who load the whole answer and empty the recipients clear them with either value")
    void staffClearTheRecipients() throws Exception {
        for (String value : new String[]{"full", "minimal"}) {
            stored.setToNotify(RECIPIENTS);
            ReflectionTestUtils.setField(staffAddresses, "answer", value);
            AudienceDTO edited = sentBack(answerForStaff());
            edited.setToNotify("");

            save(value, edited);

            assertEquals("", stored.getToNotify(), value);
            assertEquals(SETTINGS, stored.getSettingJson(), value);
        }
    }

    @Test
    @DisplayName("a body with an empty recipients text clears them with either value, whatever answer it was made from")
    void emptyRecipientsTextClears() throws Exception {
        ReflectionTestUtils.setField(staffAddresses, "answer", "minimal");
        AudienceDTO fromReduced = sentBack(answerWithoutSignIn());
        fromReduced.setToNotify("");

        save("minimal", fromReduced);

        assertEquals("", stored.getToNotify());
        // The counsellor ids, which that body does not carry, stay.
        assertTrue(stored.getSettingJson().contains("user-a"));
    }
}
