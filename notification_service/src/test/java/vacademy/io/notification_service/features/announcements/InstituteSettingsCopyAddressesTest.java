package vacademy.io.notification_service.features.announcements;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.config.OpenStaffAddresses;
import vacademy.io.notification_service.features.announcements.controller.InstituteAnnouncementSettingsController;
import vacademy.io.notification_service.features.announcements.dto.InstituteAnnouncementSettingsRequest;
import vacademy.io.notification_service.features.announcements.dto.InstituteAnnouncementSettingsResponse;
import vacademy.io.notification_service.features.announcements.entity.InstituteAnnouncementSettings;
import vacademy.io.notification_service.features.announcements.repository.InstituteAnnouncementSettingsRepository;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The institute settings answer ({@code GET /v1/institute-settings/institute/{instituteId}}) and
 * its save ({@code POST /v1/institute-settings}) for each value of
 * {@code open.staff-addresses.answer}: the real controller and service over a stored row.
 *
 * <p>With {@code full} every caller receives the answer the service builds and a save stores the
 * request as it was sent. With {@code minimal} a caller who is not staff of the institute
 * receives the answer without the e-mail copy addresses and the senders, and a save keeps the
 * stored value of each of those parts that the request does not carry.
 */
class InstituteSettingsCopyAddressesTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER = "inst-2";

    /** The parts of the stored settings that hold no address. */
    private static final String OTHER_PARTS = """
            "community":{"students_can_send":false,"teachers_can_send":true,"admins_can_send":true,
                         "allow_replies":true,"moderation_enabled":false,"allowed_tags":["notice"]},
            "general":{"announcement_approval_required":false,"max_announcements_per_day":10,
                       "allowed_mediums":["EMAIL","PUSH"],"default_timezone":"Asia/Kolkata",
                       "retention_days":365,"email_tracking_enabled":true},
            "firebase":{"enabled":true,"serviceAccountJson":"{\\"type\\":\\"service_account\\"}"},
            "chat":{"enabled":true,"community":{"enabled":true,"students_can_post":false}}
            """;

    /** A stored e-mail copy block with every address part filled. */
    private static final String COPIES = """
            {"enabled":true,"mode":"CC","global_cc":["office@example.com"],
             "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":["admissions@example.com"]},
                         "INVOICE":{"enabled":false,"cc":["accounts@example.com","owner@example.com"]}},
             "senders":{"INVOICE":"accounts"}}
            """;

    /** The same block as a screen saves it when no address was ever added. */
    private static final String COPIES_NEVER_FILLED = """
            {"enabled":true,"mode":"BCC","global_cc":[],
             "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":[]}},"senders":{}}
            """;

    private enum Caller { NO_TOKEN, TOKEN_NOT_ACCEPTED, LEARNER, ADMIN, TEACHER, ADMIN_OF_ANOTHER_INSTITUTE }

    private static final List<Caller> NOT_STAFF = List.of(Caller.NO_TOKEN, Caller.TOKEN_NOT_ACCEPTED,
            Caller.LEARNER, Caller.ADMIN_OF_ANOTHER_INSTITUTE);
    private static final List<Caller> STAFF = List.of(Caller.ADMIN, Caller.TEACHER);

    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .findAndRegisterModules();

    private InstituteAnnouncementSettingsRepository repo;
    private InstituteAnnouncementSettingsService service;
    private OpenStaffAddresses staffAddresses;
    private InstituteAnnouncementSettingsController controller;
    private InstituteAnnouncementSettings row;
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void setUp() {
        repo = mock(InstituteAnnouncementSettingsRepository.class);
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repo.findByInstituteId(any())).thenReturn(Optional.empty());
        service = new InstituteAnnouncementSettingsService(repo, mapper);
        staffAddresses = new OpenStaffAddresses();
        controller = new InstituteAnnouncementSettingsController(service, staffAddresses);
        logger = (Logger) LoggerFactory.getLogger(OpenStaffAddresses.class);
        logger.setLevel(Level.INFO);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logger.setLevel(null);
        SecurityContextHolder.clearContext();
    }

    // ── set-up ────────────────────────────────────────────────────────────────

    private void answer(String value) {
        ReflectionTestUtils.setField(staffAddresses, "answer", value);
    }

    /** Stores a row for the institute; {@code copies} is its e-mail copy block, or null for none. */
    private InstituteAnnouncementSettings storedRow(String copies) throws Exception {
        ObjectNode settings = (ObjectNode) mapper.readTree("{" + OTHER_PARTS + "}");
        if (copies != null) {
            settings.set("emailCc", mapper.readTree(copies));
        }
        row = new InstituteAnnouncementSettings();
        row.setId("row-1");
        row.setInstituteId(INSTITUTE);
        row.setSettings(mapper.convertValue(settings, new TypeReference<LinkedHashMap<String, Object>>() { }));
        row.setCreatedAt(LocalDateTime.of(2026, 1, 5, 10, 0));
        row.setUpdatedAt(LocalDateTime.of(2026, 2, 6, 11, 30));
        when(repo.findByInstituteId(INSTITUTE)).thenReturn(Optional.of(row));
        return row;
    }

    private static CustomUserDetails account(String userId, String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId + "@example.com");
        dto.setFullName("Test User");
        dto.setAuthorities(List.of(roles));
        return new CustomUserDetails(dto);
    }

    /** The request of {@code caller}; also puts the caller on the thread as the token filter does. */
    private static MockHttpServletRequest as(Caller caller) {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest();
        switch (caller) {
            case NO_TOKEN -> { }
            case TOKEN_NOT_ACCEPTED -> signIn(request, null, INSTITUTE);
            case LEARNER -> signIn(request, account("learner-1", "STUDENT"), INSTITUTE);
            case ADMIN -> signIn(request, account("admin-1", "ADMIN"), INSTITUTE);
            case TEACHER -> signIn(request, account("teacher-1", "TEACHER"), INSTITUTE);
            case ADMIN_OF_ANOTHER_INSTITUTE -> signIn(request, account("admin-2", "ADMIN"), OTHER);
        }
        return request;
    }

    private static void signIn(MockHttpServletRequest request, CustomUserDetails caller, String clientId) {
        request.addHeader("Authorization", "Bearer header.payload.signature");
        request.addHeader("clientId", clientId);
        if (caller != null) {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
        }
    }

    /** The answer the handler gives {@code caller}, as JSON. */
    private String answerFor(Caller caller) throws Exception {
        ResponseEntity<InstituteAnnouncementSettingsResponse> response =
                controller.getSettingsByInstituteId(INSTITUTE, as(caller));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders()).isEmpty();
        return mapper.writeValueAsString(response.getBody());
    }

    /** The answer as the service builds it, which is the answer of the route with the value full. */
    private String answerOfTheService() throws Exception {
        return mapper.writeValueAsString(service.getSettingsByInstituteId(INSTITUTE));
    }

    /** {@code answer} with the three address parts of the copy block unfilled, and nothing else changed. */
    private String withoutAddresses(String answer) throws Exception {
        JsonNode whole = mapper.readTree(answer);
        ObjectNode copies = (ObjectNode) whole.get("settings").get("emailCc");
        copies.putNull("global_cc");
        copies.putNull("senders");
        copies.get("triggers").forEach(kind -> ((ObjectNode) kind).putNull("cc"));
        return mapper.writeValueAsString(whole);
    }

    private JsonNode copiesOf(String answer) throws Exception {
        return mapper.readTree(answer).get("settings").get("emailCc");
    }

    /** The copy block in the answer of a save. */
    private JsonNode copiesOf(ResponseEntity<InstituteAnnouncementSettingsResponse> saved) {
        return mapper.valueToTree(saved.getBody().getSettings().getEmailCc());
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** A save request with {@code settings} as its settings object. */
    private InstituteAnnouncementSettingsRequest body(String settings) throws Exception {
        return mapper.readValue("{\"instituteId\":\"" + INSTITUTE + "\",\"settings\":" + settings + "}",
                InstituteAnnouncementSettingsRequest.class);
    }

    /** A save request built the way a screen builds it: the settings object of an answer, sent back. */
    private InstituteAnnouncementSettingsRequest sentBack(String answer) throws Exception {
        return body(mapper.readTree(answer).get("settings").toString());
    }

    /** A save request that carries {@code copies} and one other part. */
    private InstituteAnnouncementSettingsRequest bodyWithCopies(String copies) throws Exception {
        return body("{\"chat\":{\"enabled\":false},\"emailCc\":" + copies + "}");
    }

    private ResponseEntity<InstituteAnnouncementSettingsResponse> save(InstituteAnnouncementSettingsRequest request) {
        return controller.createOrUpdateSettings(request, account("admin-1", "ADMIN"), INSTITUTE);
    }

    private Map<String, Object> saved() {
        ArgumentCaptor<InstituteAnnouncementSettings> saved = ArgumentCaptor.forClass(InstituteAnnouncementSettings.class);
        verify(repo, atLeastOnce()).save(saved.capture());
        return saved.getValue().getSettings();
    }

    private JsonNode savedCopies() {
        return mapper.valueToTree(saved().get("emailCc"));
    }

    private JsonNode tree(String json) throws Exception {
        return mapper.readTree(json);
    }

    // ── the answer with full ──────────────────────────────────────────────────

    @Test
    @DisplayName("full: every caller receives the answer of the service, for a row with copy addresses")
    void fullIsTheAnswerOfTheService() throws Exception {
        storedRow(COPIES);
        String ofTheService = answerOfTheService();
        assertThat(ofTheService).contains("office@example.com", "admissions@example.com", "accounts@example.com",
                "owner@example.com", "\"senders\":{\"INVOICE\":\"accounts\"}");

        for (String value : new String[] {"full", "FULL", "", "anything-else", null}) {
            answer(value);
            for (Caller caller : Caller.values()) {
                assertThat(answerFor(caller)).as("%s with %s", caller, value).isEqualTo(ofTheService);
            }
        }
    }

    @Test
    @DisplayName("full: every caller receives the answer of the service, for the other forms of a row")
    void fullIsTheAnswerOfTheServiceForOtherRows() throws Exception {
        answer("full");
        for (String copies : new String[] {COPIES_NEVER_FILLED, null, "{\"enabled\":true}", "{}"}) {
            storedRow(copies);
            String ofTheService = answerOfTheService();
            for (Caller caller : Caller.values()) {
                assertThat(answerFor(caller)).as("%s with block %s", caller, copies).isEqualTo(ofTheService);
            }
        }
    }

    @Test
    @DisplayName("full: an institute without a row receives the default answer of the service")
    void fullForAnInstituteWithoutARow() throws Exception {
        answer("full");
        InstituteAnnouncementSettingsResponse ofTheService = service.getSettingsByInstituteId(INSTITUTE);
        // The default answer carries the time it was built at; the rest is compared.
        ofTheService.setCreatedAt(null);
        ofTheService.setUpdatedAt(null);

        for (Caller caller : Caller.values()) {
            InstituteAnnouncementSettingsResponse given =
                    controller.getSettingsByInstituteId(INSTITUTE, as(caller)).getBody();
            assertThat(given.getCreatedAt()).isNotNull();
            assertThat(given.getUpdatedAt()).isNotNull();
            given.setCreatedAt(null);
            given.setUpdatedAt(null);
            assertThat(mapper.writeValueAsString(given)).as("%s", caller).isEqualTo(mapper.writeValueAsString(ofTheService));
        }
        assertThat(ofTheService.getId()).isNull();
        assertThat(ofTheService.getSettings().getEmailCc()).isNull();
    }

    // ── the answer with minimal ───────────────────────────────────────────────

    @Test
    @DisplayName("minimal: a caller who is not staff of the institute receives the answer without the addresses, and nothing else differs")
    void minimalLeavesTheAddressesOut() throws Exception {
        storedRow(COPIES);
        String ofTheService = answerOfTheService();
        String expected = withoutAddresses(ofTheService);
        assertThat(expected).isNotEqualTo(ofTheService);

        for (Caller caller : NOT_STAFF) {
            // The same caller and row with full: the addresses are there.
            answer("full");
            String full = answerFor(caller);
            assertThat(full).as("%s", caller).isEqualTo(ofTheService).contains("office@example.com",
                    "admissions@example.com", "accounts@example.com", "owner@example.com", "\"INVOICE\":\"accounts\"");

            answer("minimal");
            String reduced = answerFor(caller);
            assertThat(reduced).as("%s", caller).isEqualTo(expected)
                    .doesNotContain("@example.com").doesNotContain("\"accounts\"");
        }
    }

    @Test
    @DisplayName("minimal: the parts left out are unfilled; the switches, the copy type and the kinds of message stay")
    void minimalKeepsWhatIsNotAnAddress() throws Exception {
        storedRow(COPIES);
        answer("full");
        JsonNode full = copiesOf(answerFor(Caller.NO_TOKEN));
        answer("minimal");
        JsonNode reduced = copiesOf(answerFor(Caller.NO_TOKEN));

        assertThat(full.get("global_cc")).isEqualTo(tree("[\"office@example.com\"]"));
        assertThat(full.get("senders")).isEqualTo(tree("{\"INVOICE\":\"accounts\"}"));
        assertThat(full.get("triggers").get("LEARNER_ENROLL").get("cc")).isEqualTo(tree("[\"admissions@example.com\"]"));
        assertThat(full.get("triggers").get("INVOICE").get("cc"))
                .isEqualTo(tree("[\"accounts@example.com\",\"owner@example.com\"]"));

        // Unfilled is the key with a null value, as the class writes a part that was never filled.
        assertThat(reduced).isEqualTo(tree("""
                {"enabled":true,"mode":"CC","global_cc":null,
                 "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":null},"INVOICE":{"enabled":false,"cc":null}},
                 "senders":null}
                """));
        assertThat(reduced.fieldNames()).toIterable().containsExactlyElementsOf(() -> full.fieldNames());
    }

    @Test
    @DisplayName("minimal: the reduced answer is the answer of a row in which the address parts were never filled")
    void minimalLooksLikeARowNeverFilled() throws Exception {
        answer("minimal");
        storedRow(COPIES);
        String reduced = answerFor(Caller.NO_TOKEN);

        // The same row, stored with the switches of the block only.
        storedRow("""
                {"enabled":true,"mode":"CC",
                 "triggers":{"LEARNER_ENROLL":{"enabled":true},"INVOICE":{"enabled":false}}}
                """);
        answer("full");

        assertThat(reduced).isEqualTo(answerFor(Caller.NO_TOKEN)).isEqualTo(answerOfTheService());
    }

    @Test
    @DisplayName("minimal: staff of the institute receive the answer of the service")
    void minimalGivesStaffTheWholeAnswer() throws Exception {
        storedRow(COPIES);
        String ofTheService = answerOfTheService();
        answer("minimal");

        for (Caller caller : STAFF) {
            assertThat(answerFor(caller)).as("%s", caller).isEqualTo(ofTheService).contains("office@example.com");
        }
        // The same request without the staff caller: reduced.
        assertThat(answerFor(Caller.LEARNER)).isNotEqualTo(ofTheService).doesNotContain("office@example.com");
    }

    @Test
    @DisplayName("minimal: what a learner screen reads is the same in both answers")
    void minimalKeepsTheChatSwitch() throws Exception {
        storedRow(COPIES);
        answer("full");
        JsonNode full = tree(answerFor(Caller.LEARNER));
        answer("minimal");
        JsonNode reduced = tree(answerFor(Caller.LEARNER));

        assertThat(reduced.get("settings").get("chat").get("enabled").asBoolean()).isTrue();
        for (String part : List.of("community", "dashboardPins", "systemAlerts", "directMessages", "streams",
                "resources", "appOverlays", "general", "firebase", "chat")) {
            assertThat(reduced.get("settings").get(part)).as(part).isEqualTo(full.get("settings").get(part));
        }
        for (String part : List.of("id", "instituteId", "createdAt", "updatedAt")) {
            assertThat(reduced.get(part)).as(part).isEqualTo(full.get(part));
        }
        assertThat(reduced.get("settings").get("emailCc")).isNotEqualTo(full.get("settings").get("emailCc"));
    }

    @Test
    @DisplayName("minimal: a row without a copy block, and an institute without a row, are answered as with full")
    void minimalWithNothingToLeaveOut() throws Exception {
        answer("minimal");

        storedRow(null);
        String withoutBlock = answerOfTheService();
        assertThat(tree(withoutBlock).get("settings").get("emailCc").isNull()).isTrue();
        for (Caller caller : Caller.values()) {
            assertThat(answerFor(caller)).as("%s", caller).isEqualTo(withoutBlock);
        }

        when(repo.findByInstituteId(INSTITUTE)).thenReturn(Optional.empty());
        InstituteAnnouncementSettingsResponse given =
                controller.getSettingsByInstituteId(INSTITUTE, as(Caller.NO_TOKEN)).getBody();
        InstituteAnnouncementSettingsResponse ofTheService = service.getSettingsByInstituteId(INSTITUTE);
        given.setCreatedAt(null);
        given.setUpdatedAt(null);
        ofTheService.setCreatedAt(null);
        ofTheService.setUpdatedAt(null);
        assertThat(mapper.writeValueAsString(given)).isEqualTo(mapper.writeValueAsString(ofTheService));
    }

    @Test
    @DisplayName("minimal: a block with empty lists is answered like any block without its addresses")
    void minimalWithEmptyLists() throws Exception {
        storedRow(COPIES_NEVER_FILLED);
        answer("full");
        assertThat(copiesOf(answerFor(Caller.NO_TOKEN))).isEqualTo(tree(COPIES_NEVER_FILLED));

        answer("minimal");
        assertThat(copiesOf(answerFor(Caller.NO_TOKEN))).isEqualTo(tree("""
                {"enabled":true,"mode":"BCC","global_cc":null,
                 "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":null}},"senders":null}
                """));
        assertThat(copiesOf(answerFor(Caller.ADMIN))).isEqualTo(tree(COPIES_NEVER_FILLED));
    }

    @Test
    @DisplayName("minimal: a reduced answer changes nothing that is stored, and the next staff caller receives the whole answer")
    void reducedAnswerLeavesTheRowAsItIs() throws Exception {
        storedRow(COPIES);
        String storedBefore = mapper.writeValueAsString(row.getSettings());
        String ofTheService = answerOfTheService();
        answer("minimal");

        assertThat(answerFor(Caller.NO_TOKEN)).doesNotContain("@example.com");
        assertThat(answerFor(Caller.LEARNER)).doesNotContain("@example.com");

        assertThat(mapper.writeValueAsString(row.getSettings())).isEqualTo(storedBefore);
        assertThat(answerFor(Caller.ADMIN)).isEqualTo(ofTheService);
        assertThat(answerOfTheService()).isEqualTo(ofTheService);
        verify(repo, never()).save(any());
    }

    // ── the line ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a caller that sent a token and is not staff writes the line; with full it says applied=false")
    void lineOfACallerWithAToken() throws Exception {
        storedRow(COPIES);

        answer("full");
        answerFor(Caller.NO_TOKEN);
        answerFor(Caller.ADMIN);
        assertThat(lines()).isEmpty();
        answerFor(Caller.LEARNER);
        answerFor(Caller.ADMIN_OF_ANOTHER_INSTITUTE);
        answerFor(Caller.TOKEN_NOT_ACCEPTED);
        assertThat(lines()).containsExactly(
                "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=not_staff institute=inst-1 applied=false",
                "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=other_institute institute=inst-1 applied=false",
                "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=token_not_accepted institute=inst-1 applied=false");
        assertThat(logs.list).allMatch(event -> event.getLevel() == Level.WARN);
    }

    @Test
    @DisplayName("minimal: the same callers write the line with applied=true, and a caller without a token writes none")
    void lineWithMinimal() throws Exception {
        storedRow(COPIES);
        answer("minimal");

        answerFor(Caller.NO_TOKEN);
        answerFor(Caller.ADMIN);
        answerFor(Caller.TEACHER);
        assertThat(lines()).isEmpty();
        answerFor(Caller.LEARNER);
        answerFor(Caller.ADMIN_OF_ANOTHER_INSTITUTE);
        answerFor(Caller.TOKEN_NOT_ACCEPTED);
        assertThat(lines()).containsExactly(
                "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=not_staff institute=inst-1 applied=true",
                "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=other_institute institute=inst-1 applied=true",
                "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=token_not_accepted institute=inst-1 applied=true");
        assertThat(String.join("\n", lines())).doesNotContain("@").doesNotContain("learner-1").doesNotContain("admin-2");
    }

    // ── the save with full ────────────────────────────────────────────────────

    @Test
    @DisplayName("full: a save stores the copy block as it was sent, also when it carries no addresses")
    void fullStoresTheBlockAsSent() throws Exception {
        for (String value : new String[] {"full", "anything-else"}) {
            storedRow(COPIES);
            answer(value);

            save(bodyWithCopies("{\"enabled\":true,\"mode\":\"CC\",\"triggers\":{\"LEARNER_ENROLL\":{\"enabled\":true}}}"));

            assertThat(savedCopies()).as(value).isEqualTo(tree("""
                    {"enabled":true,"mode":"CC","global_cc":null,
                     "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":null}},"senders":null}
                    """));
        }
    }

    @Test
    @DisplayName("full: the save stores and answers what the service stores and answers for the same request")
    void fullSaveIsTheSaveOfTheService() throws Exception {
        String copies = "{\"enabled\":false,\"mode\":\"BCC\",\"global_cc\":null,\"triggers\":{},\"senders\":null}";
        storedRow(COPIES);
        InstituteAnnouncementSettingsResponse ofTheService = service.createOrUpdateSettings(bodyWithCopies(copies));
        String storedToday = mapper.writeValueAsString(row.getSettings());

        storedRow(COPIES);
        answer("full");
        ResponseEntity<InstituteAnnouncementSettingsResponse> given = save(bodyWithCopies(copies));

        assertThat(given.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(mapper.writeValueAsString(row.getSettings())).isEqualTo(storedToday);
        // The answer carries the time of the save; the rest is compared.
        ofTheService.setUpdatedAt(null);
        given.getBody().setUpdatedAt(null);
        assertThat(mapper.writeValueAsString(given.getBody())).isEqualTo(mapper.writeValueAsString(ofTheService));
    }

    // ── the save with minimal ─────────────────────────────────────────────────

    @Test
    @DisplayName("minimal: a save keeps the stored value of each address part that the request does not carry")
    void minimalKeepsWhatTheRequestDoesNotCarry() throws Exception {
        String sent = "{\"enabled\":false,\"mode\":\"BCC\",\"triggers\":{\"LEARNER_ENROLL\":{\"enabled\":false},"
                + "\"INVOICE\":{\"enabled\":true,\"cc\":null}}}";

        // The same request with full: stored as sent, the addresses are gone.
        storedRow(COPIES);
        answer("full");
        save(bodyWithCopies(sent));
        assertThat(savedCopies().toString()).doesNotContain("@example.com");
        assertThat(savedCopies().get("global_cc").isNull()).isTrue();

        storedRow(COPIES);
        answer("minimal");
        ResponseEntity<InstituteAnnouncementSettingsResponse> given = save(bodyWithCopies(sent));

        JsonNode expected = tree("""
                {"enabled":false,"mode":"BCC","global_cc":["office@example.com"],
                 "triggers":{"LEARNER_ENROLL":{"enabled":false,"cc":["admissions@example.com"]},
                             "INVOICE":{"enabled":true,"cc":["accounts@example.com","owner@example.com"]}},
                 "senders":{"INVOICE":"accounts"}}
                """);
        assertThat(savedCopies()).isEqualTo(expected);
        // The answer of the save is the stored block; its caller is an admin of the institute.
        assertThat(copiesOf(given)).isEqualTo(expected);
        // The other part of the request is stored as sent.
        assertThat(mapper.valueToTree(saved().get("chat")).get("enabled").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("minimal: an empty list or map in the request clears the stored one")
    void minimalStillClears() throws Exception {
        String cleared = "{\"enabled\":true,\"mode\":\"CC\",\"global_cc\":[],"
                + "\"triggers\":{\"LEARNER_ENROLL\":{\"enabled\":true,\"cc\":[]},\"INVOICE\":{\"enabled\":false,\"cc\":[]}},"
                + "\"senders\":{}}";
        for (String value : new String[] {"full", "minimal"}) {
            storedRow(COPIES);
            answer(value);

            save(bodyWithCopies(cleared));

            assertThat(savedCopies()).as(value).isEqualTo(tree(cleared));
            assertThat(savedCopies().toString()).as(value).doesNotContain("@example.com").doesNotContain("accounts");
        }
    }

    @Test
    @DisplayName("minimal: addresses in the request replace the stored ones, and a kind that is not sent is not stored")
    void minimalReplaces() throws Exception {
        String replaced = "{\"enabled\":true,\"mode\":\"BCC\",\"global_cc\":[\"new-office@example.com\"],"
                + "\"triggers\":{\"TEAM_INVITE\":{\"enabled\":true,\"cc\":[\"people@example.com\"]}},"
                + "\"senders\":{\"TEAM_INVITE\":\"people\"}}";
        for (String value : new String[] {"full", "minimal"}) {
            storedRow(COPIES);
            answer(value);

            save(bodyWithCopies(replaced));

            assertThat(savedCopies()).as(value).isEqualTo(tree(replaced));
        }
    }

    @Test
    @DisplayName("a request that carries every address part is stored and answered the same way with both values")
    void requestWithEveryPartIsStoredTheSameWay() throws Exception {
        String everyPart = "{" + OTHER_PARTS + ",\"emailCc\":{\"enabled\":true,\"mode\":\"CC\","
                + "\"global_cc\":[\"new-office@example.com\"],"
                + "\"triggers\":{\"LEARNER_ENROLL\":{\"enabled\":true,\"cc\":[]},"
                + "\"INVOICE\":{\"enabled\":true,\"cc\":[\"new-accounts@example.com\"]}},\"senders\":{}}}";

        storedRow(COPIES);
        answer("full");
        InstituteAnnouncementSettingsResponse answeredWithFull = save(body(everyPart)).getBody();
        String storedWithFull = mapper.writeValueAsString(saved());

        storedRow(COPIES);
        answer("minimal");
        InstituteAnnouncementSettingsResponse answeredWithMinimal = save(body(everyPart)).getBody();

        assertThat(mapper.writeValueAsString(saved())).isEqualTo(storedWithFull);
        assertThat(storedWithFull).contains("new-office@example.com", "new-accounts@example.com")
                .doesNotContain("\"office@example.com\"");
        // The answer of the save carries the time of the save; the rest is compared.
        answeredWithFull.setUpdatedAt(null);
        answeredWithMinimal.setUpdatedAt(null);
        assertThat(mapper.writeValueAsString(answeredWithMinimal)).isEqualTo(mapper.writeValueAsString(answeredWithFull))
                .contains("new-office@example.com");
    }

    @Test
    @DisplayName("minimal: a request without a copy block, and a first save, are stored as sent")
    void minimalWithoutABlockOrWithoutARow() throws Exception {
        for (String value : new String[] {"full", "minimal"}) {
            storedRow(COPIES);
            answer(value);
            save(body("{\"chat\":{\"enabled\":false}}"));
            assertThat(saved().get("emailCc")).as(value).isNull();
            assertThat(saved()).as(value).containsKey("emailCc");
        }

        when(repo.findByInstituteId(INSTITUTE)).thenReturn(Optional.empty());
        answer("minimal");
        save(bodyWithCopies("{\"enabled\":true}"));
        assertThat(savedCopies()).isEqualTo(tree("""
                {"enabled":true,"mode":"BCC","global_cc":null,"triggers":null,"senders":null}
                """));
    }

    @Test
    @DisplayName("minimal: a stored block of another form is replaced by what was sent, as with full")
    void minimalOverAStoredBlockOfAnotherForm() throws Exception {
        for (String value : new String[] {"full", "minimal"}) {
            storedRow(null);
            row.getSettings().put("emailCc", "not-a-block");
            answer(value);

            save(bodyWithCopies("{\"enabled\":true,\"mode\":\"CC\"}"));

            assertThat(savedCopies()).as(value).isEqualTo(tree("""
                    {"enabled":true,"mode":"CC","global_cc":null,"triggers":null,"senders":null}
                    """));
        }
    }

    // ── an answer sent back as a save ─────────────────────────────────────────

    @Test
    @DisplayName("minimal: the answer without the addresses, sent back as a save, leaves the stored addresses as they are")
    void reducedAnswerSentBack() throws Exception {
        storedRow(COPIES);
        answer("minimal");
        String reduced = answerFor(Caller.NO_TOKEN);
        assertThat(reduced).doesNotContain("@example.com");

        ResponseEntity<InstituteAnnouncementSettingsResponse> given = save(sentBack(reduced));

        assertThat(savedCopies()).isEqualTo(tree(COPIES));
        assertThat(copiesOf(given)).isEqualTo(tree(COPIES));
        // The next staff caller reads the addresses that were stored before.
        assertThat(copiesOf(answerFor(Caller.ADMIN))).isEqualTo(tree(COPIES));
    }

    @Test
    @DisplayName("minimal: the same answer sent back with another part changed stores that change and keeps the addresses")
    void reducedAnswerSentBackWithAChange() throws Exception {
        storedRow(COPIES);
        answer("minimal");
        ObjectNode settings = (ObjectNode) tree(answerFor(Caller.TOKEN_NOT_ACCEPTED)).get("settings");
        ((ObjectNode) settings.get("chat")).put("enabled", false);
        ((ObjectNode) settings.get("emailCc")).put("enabled", false);

        save(body(settings.toString()));

        ObjectNode expected = (ObjectNode) tree(COPIES);
        expected.put("enabled", false);
        assertThat(savedCopies()).isEqualTo(expected);
        assertThat(mapper.valueToTree(saved().get("chat")).get("enabled").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("the whole answer, sent back as a save, stores the same addresses with both values")
    void wholeAnswerSentBack() throws Exception {
        for (String value : new String[] {"full", "minimal"}) {
            for (String copies : new String[] {COPIES, COPIES_NEVER_FILLED}) {
                storedRow(copies);
                answer(value);

                save(sentBack(answerFor(Caller.ADMIN)));

                assertThat(savedCopies()).as("%s, block %s", value, copies).isEqualTo(tree(copies));
            }
        }
    }

    @Test
    @DisplayName("staff who received the whole answer and empty every list clear the stored addresses with both values")
    void staffClearTheAddresses() throws Exception {
        for (String value : new String[] {"full", "minimal"}) {
            storedRow(COPIES);
            answer(value);
            ObjectNode settings = (ObjectNode) tree(answerFor(Caller.ADMIN)).get("settings");
            ObjectNode copies = (ObjectNode) settings.get("emailCc");
            copies.putArray("global_cc");
            copies.putObject("senders");
            copies.get("triggers").forEach(kind -> ((ObjectNode) kind).putArray("cc"));

            save(body(settings.toString()));

            assertThat(savedCopies()).as(value).isEqualTo(tree("""
                    {"enabled":true,"mode":"CC","global_cc":[],
                     "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":[]},"INVOICE":{"enabled":false,"cc":[]}},
                     "senders":{}}
                    """));
        }
    }

    @Test
    @DisplayName("minimal: an empty list or map clears also when the request was built from an answer without the addresses")
    void emptyPartsFromAReducedAnswerClear() throws Exception {
        storedRow(COPIES);
        answer("minimal");
        ObjectNode settings = (ObjectNode) tree(answerFor(Caller.NO_TOKEN)).get("settings");
        ObjectNode copies = (ObjectNode) settings.get("emailCc");
        // A screen that fills in an empty list and an empty map for the two parts it did not receive.
        copies.putArray("global_cc");
        copies.putObject("senders");

        save(body(settings.toString()));

        // The two parts that were sent empty are cleared; the lists of each kind were not sent and stay.
        assertThat(savedCopies()).isEqualTo(tree("""
                {"enabled":true,"mode":"CC","global_cc":[],
                 "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":["admissions@example.com"]},
                             "INVOICE":{"enabled":false,"cc":["accounts@example.com","owner@example.com"]}},
                 "senders":{}}
                """));
    }

    // ── who may save ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("the save is refused for the same callers with both values")
    void saveIsRefusedAsBefore() throws Exception {
        for (String value : new String[] {"full", "minimal"}) {
            storedRow(COPIES);
            answer(value);
            InstituteAnnouncementSettingsRequest request = bodyWithCopies("{\"enabled\":true}");

            assertThatThrownBy(() -> controller.createOrUpdateSettings(request, null, INSTITUTE))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("UNAUTHENTICATED");
            assertThatThrownBy(() -> controller.createOrUpdateSettings(request, account("teacher-1", "TEACHER"), INSTITUTE))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ADMIN_REQUIRED");
            assertThatThrownBy(() -> controller.createOrUpdateSettings(request, account("admin-2", "ADMIN"), OTHER))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("INSTITUTE_MISMATCH");
        }
        verify(repo, never()).save(any());
    }
}
