package vacademy.io.notification_service.features.announcements;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.notification_service.config.OpenStaffAddresses;
import vacademy.io.notification_service.config.UserDetailsRestServiceImpl;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The institute settings answer and its save with {@code open.staff-addresses.answer=minimal},
 * through the service's own filter chain with signed tokens. Only the account lookup of the
 * token filter, which asks another service, is replaced.
 */
@SpringBootTest(properties = {
        "open.staff-addresses.answer=minimal",
        // The line of the start is written at INFO; the test profile keeps every logger at ERROR.
        "logging.level.vacademy.io.notification_service.config.OpenStaffAddresses=INFO"})
@ExtendWith(OutputCaptureExtension.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InstituteSettingsCopyAddressesMinimalApiTest {

    private static final String INSTITUTE = "INST_COPIES_MIN";
    private static final String OTHER = "INST_COPIES_MIN_2";
    private static final String SETTINGS = "/notification-service/v1/institute-settings";
    private static final String OTHER_KEY = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    private static final String COPIES = """
            {"enabled":true,"mode":"CC","global_cc":["office@example.com"],
             "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":["admissions@example.com"]},
                         "INVOICE":{"enabled":false,"cc":["accounts@example.com","owner@example.com"]}},
             "senders":{"INVOICE":"accounts"}}
            """;

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private OpenStaffAddresses staffAddresses;
    @Autowired private InstituteAnnouncementSettingsService settingsService;
    @MockBean private UserDetailsRestServiceImpl accounts;

    @BeforeEach
    void knownAccounts() {
        // The filter looks an account up as "<clientId header>@<token subject>"; the roles it
        // gets back are the account's roles in that institute.
        when(accounts.loadUserByUsername(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            return switch (key) {
                case INSTITUTE + "@admin@example.com", OTHER + "@admin@example.com" ->
                        account("admin-1", "admin@example.com", "ADMIN");
                case INSTITUTE + "@teacher@example.com" -> account("teacher-1", "teacher@example.com", "TEACHER");
                case INSTITUTE + "@learner@example.com" -> account("learner-1", "learner@example.com", "STUDENT");
                case INSTITUTE + "@visitor@example.com" -> account("visitor-1", "visitor@example.com");
                case "null@admin@example.com" -> account("admin-1", "admin@example.com");
                case INSTITUTE + "@ended@example.com" -> {
                    CustomUserDetails ended = account("ended-1", "ended@example.com", "ADMIN");
                    ended.setLoginCutoff(System.currentTimeMillis() + 3_600_000L, null);
                    yield ended;
                }
                default -> throw new UsernameNotFoundException("no such account");
            };
        });
    }

    private static CustomUserDetails account(String userId, String username, String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(username);
        dto.setFullName("Test User");
        dto.setAuthorities(List.of(roles));
        return new CustomUserDetails(dto);
    }

    private static String token(String userId, String username, String key, long expiresInMs) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setClaims(Map.of("user", userId))
                .setSubject(username)
                .setIssuedAt(new Date(now))
                .setExpiration(new Date(now + expiresInMs))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key)), SignatureAlgorithm.HS256)
                .compact();
    }

    private static String token(String userId, String username) {
        return token(userId, username, JwtService.secretKey, 600_000);
    }

    private static MockHttpServletRequestBuilder signedIn(MockHttpServletRequestBuilder request, String token,
                                                         String clientId) {
        request.header("Authorization", "Bearer " + token);
        return clientId == null ? request : request.header("clientId", clientId);
    }

    private static MockHttpServletRequestBuilder settingsOf(String instituteId) {
        return get(SETTINGS + "/institute/" + instituteId);
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    /** Saves {@code settings} as an admin of the institute and returns the answer of the save. */
    private String save(String settings) throws Exception {
        return body(signedIn(post(SETTINGS), token("admin-1", "admin@example.com"), INSTITUTE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"instituteId\":\"" + INSTITUTE + "\",\"settings\":" + settings + "}"));
    }

    private void storeCopies() throws Exception {
        save("{\"chat\":{\"enabled\":true},\"emailCc\":" + COPIES + "}");
    }

    /** The stored settings as the service answers them, in the JSON of this service. */
    private String answerOfTheService() throws Exception {
        return objectMapper.writeValueAsString(settingsService.getSettingsByInstituteId(INSTITUTE));
    }

    private String withoutAddresses(String answer) throws Exception {
        JsonNode whole = objectMapper.readTree(answer);
        ObjectNode copies = (ObjectNode) whole.get("settings").get("emailCc");
        copies.putNull("global_cc");
        copies.putNull("senders");
        copies.get("triggers").forEach(kind -> ((ObjectNode) kind).putNull("cc"));
        return objectMapper.writeValueAsString(whole);
    }

    private JsonNode copiesOf(String answer) throws Exception {
        return objectMapper.readTree(answer).get("settings").get("emailCc");
    }

    private JsonNode tree(String json) throws Exception {
        return objectMapper.readTree(json);
    }

    @Test
    @DisplayName("the value of the deployment is the one in force, and is written once when the service starts")
    void valueInForce(CapturedOutput output) {
        assertThat(staffAddresses.minimal()).isTrue();
        assertThat(output.getAll()).containsOnlyOnce(
                "Staff addresses in answers that need no sign-in: open.staff-addresses.answer=minimal.");
    }

    @Test
    @DisplayName("staff of the institute, signed in with a token, receive the answer of the service")
    void staffReceiveTheWholeAnswer() throws Exception {
        storeCopies();
        String whole = answerOfTheService();
        assertThat(copiesOf(whole)).isEqualTo(tree(COPIES));

        assertThat(body(signedIn(settingsOf(INSTITUTE), token("admin-1", "admin@example.com"), INSTITUTE)))
                .isEqualTo(whole);
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("teacher-1", "teacher@example.com"), INSTITUTE)))
                .isEqualTo(whole);
    }

    @Test
    @DisplayName("every other caller receives the answer without the addresses, and nothing else differs")
    void othersReceiveTheAnswerWithoutTheAddresses() throws Exception {
        storeCopies();
        String whole = answerOfTheService();
        String expected = withoutAddresses(whole);
        assertThat(expected).isNotEqualTo(whole).doesNotContain("@example.com");

        // No token.
        assertThat(body(settingsOf(INSTITUTE))).isEqualTo(expected);
        // A learner of the institute.
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("learner-1", "learner@example.com"), INSTITUTE)))
                .isEqualTo(expected);
        // An account with no role in the institute.
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("visitor-1", "visitor@example.com"), INSTITUTE)))
                .isEqualTo(expected);
        // Staff signed in for another institute, and staff who name no institute.
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("admin-1", "admin@example.com"), OTHER)))
                .isEqualTo(expected);
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("admin-1", "admin@example.com"), null)))
                .isEqualTo(expected);
        // Tokens from which the filter reads no caller: another signing key, not a token, an
        // account that is not found, a token issued to another account, a login that was ended.
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("admin-1", "admin@example.com", OTHER_KEY, 600_000), INSTITUTE)))
                .isEqualTo(expected);
        assertThat(body(signedIn(settingsOf(INSTITUTE), "undefined", INSTITUTE))).isEqualTo(expected);
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("nobody-1", "nobody@example.com"), INSTITUTE)))
                .isEqualTo(expected);
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("someone-else", "admin@example.com"), INSTITUTE)))
                .isEqualTo(expected);
        assertThat(body(signedIn(settingsOf(INSTITUTE), token("ended-1", "ended@example.com"), INSTITUTE)))
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("a token that has run out is answered by the token filter, before the handler, as for every route")
    void expiredTokenIsAnsweredBeforeTheHandler() throws Exception {
        storeCopies();
        for (String[] caller : new String[][] {{"admin-1", "admin@example.com"}, {"learner-1", "learner@example.com"}}) {
            String expired = token(caller[0], caller[1], JwtService.secretKey, -60_000);

            assertThatThrownBy(() -> mockMvc.perform(signedIn(settingsOf(INSTITUTE), expired, INSTITUTE)))
                    .isInstanceOf(VacademyException.class).hasMessage("Expired Token");
        }
    }

    @Test
    @DisplayName("the answer without the addresses, sent back as a save, leaves the stored addresses as they are")
    void reducedAnswerSentBack() throws Exception {
        storeCopies();
        JsonNode reduced = tree(body(settingsOf(INSTITUTE)));
        assertThat(reduced.toString()).doesNotContain("@example.com");
        ObjectNode settings = (ObjectNode) reduced.get("settings");
        ((ObjectNode) settings.get("chat")).put("enabled", false);

        String saved = save(settings.toString());

        assertThat(copiesOf(saved)).isEqualTo(tree(COPIES));
        JsonNode stored = tree(answerOfTheService());
        assertThat(stored.get("settings").get("emailCc")).isEqualTo(tree(COPIES));
        assertThat(stored.get("settings").get("chat").get("enabled").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("the whole answer sent back stores the same addresses, and empty lists in a save clear them")
    void wholeAnswerSentBackAndCleared() throws Exception {
        storeCopies();
        String whole = body(signedIn(settingsOf(INSTITUTE), token("admin-1", "admin@example.com"), INSTITUTE));

        save(tree(whole).get("settings").toString());
        assertThat(copiesOf(answerOfTheService())).isEqualTo(tree(COPIES));

        ObjectNode settings = (ObjectNode) tree(whole).get("settings");
        ObjectNode copies = (ObjectNode) settings.get("emailCc");
        copies.putArray("global_cc");
        copies.putObject("senders");
        copies.get("triggers").forEach(kind -> ((ObjectNode) kind).putArray("cc"));
        save(settings.toString());

        assertThat(copiesOf(answerOfTheService())).isEqualTo(tree("""
                {"enabled":true,"mode":"CC","global_cc":[],
                 "triggers":{"LEARNER_ENROLL":{"enabled":true,"cc":[]},"INVOICE":{"enabled":false,"cc":[]}},
                 "senders":{}}
                """));
    }

    @Test
    @DisplayName("a caller with a token who is not staff writes the line with applied=true; staff and callers without a token write none")
    void lines() throws Exception {
        storeCopies();
        Logger logger = (Logger) LoggerFactory.getLogger(OpenStaffAddresses.class);
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(logs);
        // Every line of this test falls into a minute of its own.
        Object clock = ReflectionTestUtils.getField(staffAddresses, "clock");
        AtomicLong now = new AtomicLong(System.currentTimeMillis() + 3_600_000L);
        ReflectionTestUtils.setField(staffAddresses, "clock", (LongSupplier) () -> now.addAndGet(60_000L));
        try {
            body(settingsOf(INSTITUTE));
            body(signedIn(settingsOf(INSTITUTE), token("admin-1", "admin@example.com"), INSTITUTE));
            assertThat(logs.list).isEmpty();

            body(signedIn(settingsOf(INSTITUTE), token("learner-1", "learner@example.com"), INSTITUTE));
            body(signedIn(settingsOf(INSTITUTE), token("admin-1", "admin@example.com"), OTHER));
            body(signedIn(settingsOf(INSTITUTE), token("visitor-1", "visitor@example.com"), INSTITUTE));
            body(signedIn(settingsOf(INSTITUTE), "undefined", INSTITUTE));

            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                    "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=not_staff institute=" + INSTITUTE + " applied=true",
                    "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=other_institute institute=" + INSTITUTE + " applied=true",
                    "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=other_institute institute=" + INSTITUTE + " applied=true",
                    "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=token_not_accepted institute=" + INSTITUTE + " applied=true");
            assertThat(logs.list).allMatch(event -> event.getLevel() == Level.WARN);
        } finally {
            ReflectionTestUtils.setField(staffAddresses, "clock", clock);
            logger.detachAppender(logs);
            logger.setLevel(before);
        }
    }

    @Test
    @DisplayName("the default template of the same controller is answered without an institute id and without a copy block")
    void defaultTemplate() throws Exception {
        JsonNode template = tree(body(get(SETTINGS + "/default-template")));

        assertThat(template.get("instituteId").isNull()).isTrue();
        assertThat(template.get("settings").get("emailCc").isNull()).isTrue();
        assertThat(template.get("settings").get("community").get("teachers_can_send").asBoolean()).isTrue();
    }
}
