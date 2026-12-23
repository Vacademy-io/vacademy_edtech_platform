package vacademy.io.auth_service.feature.vimotion.controller;

import ch.qos.logback.classic.Level;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.vimotion.dto.JoinWaitlistRequest;
import vacademy.io.auth_service.feature.vimotion.entity.WaitlistEntry;
import vacademy.io.auth_service.feature.vimotion.repository.WaitlistRepository;
import vacademy.io.auth_service.feature.vimotion.service.InviteCodeService;
import vacademy.io.auth_service.feature.vimotion.service.WaitlistService;
import vacademy.io.common.exceptions.VacademyException;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What joining the waitlist and its status check answer, for each value of
 * {@code open.extra-fields.answer}. The routes are started the way the service starts them, with
 * the value coming from the property.
 */
class VimotionWaitlistControllerAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String PROPERTY = "open.extra-fields.answer";

    private static final String EMAIL = "alex.sample@example.com";
    private static final String NEW_EMAIL = "blake.sample@example.com";

    /** The fields of a waitlist entry that the waitlist page does not read. */
    private static final List<String> NOT_READ = List.of("id", "full_name", "status");

    /** Someone already on the waitlist, two referrals in. */
    private static final String ON_THE_LIST_FULL = "{\"id\":\"entry-1\",\"full_name\":\"Alex Sample\","
            + "\"email\":\"alex.sample@example.com\",\"status\":\"pending\",\"referral_code\":\"VIM-ABC234\","
            + "\"referral_count\":2,\"position\":40,\"effective_position\":30,\"total_count\":57}";
    private static final String ON_THE_LIST_MINIMAL = "{\"id\":null,\"full_name\":null,"
            + "\"email\":\"alex.sample@example.com\",\"status\":null,\"referral_code\":\"VIM-ABC234\","
            + "\"referral_count\":2,\"position\":40,\"effective_position\":30,\"total_count\":57}";

    private static final String STARTUP_LINE =
            "Fields of waitlist answers that no page reads: open.extra-fields.answer=";

    private WaitlistRepository waitlist;
    /** The service the routes call; it is the same code with either value. */
    private WaitlistService service;
    /** The routes built with nothing handed to them but the service: no value is set. */
    private VimotionWaitlistController controller;

    private final List<AnnotationConfigApplicationContext> contexts = new ArrayList<>();
    private final Logger controllerLog = (Logger) LoggerFactory.getLogger(VimotionWaitlistController.class);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        waitlist = mock(WaitlistRepository.class);
        service = new WaitlistService();
        ReflectionTestUtils.setField(service, "waitlistRepository", waitlist);
        ReflectionTestUtils.setField(service, "inviteCodeService", mock(InviteCodeService.class));
        ReflectionTestUtils.setField(service, "notificationService", mock(NotificationService.class));
        ReflectionTestUtils.setField(service, "bumpPerReferral", 5);
        controller = new VimotionWaitlistController();
        ReflectionTestUtils.setField(controller, "waitlistService", service);

        when(waitlist.count()).thenReturn(57L);
        when(waitlist.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(waitlist.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(onTheList()));
        when(waitlist.findByReferralCode(anyString())).thenReturn(Optional.empty());
        when(waitlist.nextPosition()).thenReturn(58);
        // A new entry is stored with the id the database gives it.
        when(waitlist.save(any(WaitlistEntry.class))).thenAnswer(call -> {
            WaitlistEntry stored = call.getArgument(0);
            stored.setId("entry-new");
            return stored;
        });

        logs = new ListAppender<>();
        logs.start();
        controllerLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        controllerLog.detachAppender(logs);
        contexts.forEach(AnnotationConfigApplicationContext::close);
    }

    private static WaitlistEntry onTheList() {
        return WaitlistEntry.builder()
                .id("entry-1")
                .fullName("Alex Sample")
                .email(EMAIL)
                .phoneNumber("5550100")
                .status(WaitlistEntry.STATUS_PENDING)
                .referralCode("VIM-ABC234")
                .referralCount(2)
                .position(40)
                .build();
    }

    private static JoinWaitlistRequest joining(String fullName, String email) {
        return JoinWaitlistRequest.builder().fullName(fullName).email(email).phoneNumber("5550101").build();
    }

    private static Properties declared() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = VimotionWaitlistControllerAnswerTest.class
                .getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        return declared;
    }

    /**
     * The routes started the way the service starts them: the property file of the service (when
     * {@code withPropertyFile}) under what the deployment sets.
     */
    private VimotionWaitlistController started(boolean withPropertyFile, Map<String, Object> deployment)
            throws Exception {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        contexts.add(context);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("deployment", deployment));
        if (withPropertyFile) {
            context.getEnvironment().getPropertySources()
                    .addLast(new PropertiesPropertySource("application", declared()));
        }
        context.getBeanFactory().registerSingleton("waitlistService", service);
        context.register(VimotionWaitlistController.class);
        context.refresh();
        return context.getBean(VimotionWaitlistController.class);
    }

    /** The routes started with the property on {@code value}; null = the property is not set. */
    private VimotionWaitlistController routes(String value) throws Exception {
        return started(false, value == null ? Map.of() : Map.of(PROPERTY, value));
    }

    /** The status check as the route writes it out, with the switch on {@code value}. */
    private String statusCheck(String value) throws Exception {
        return JSON.writeValueAsString(routes(value).status(EMAIL));
    }

    /** Joining as the route writes it out, with the switch on {@code value}. */
    private String join(String value, String fullName, String email) throws Exception {
        return JSON.writeValueAsString(routes(value).join(joining(fullName, email)));
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    /** {@code entry} with the three fields empty, every other field as it is. */
    private static JsonNode withoutTheThree(JsonNode entry) {
        ObjectNode copy = entry.deepCopy();
        NOT_READ.forEach(copy::putNull);
        return copy;
    }

    private List<String> infoLines() {
        return logs.list.stream()
                .filter(event -> event.getLevel() == Level.INFO)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    @DisplayName("with no value set, the status check and joining are answered as the service builds them")
    void answersAreUnchangedWithNoValueSet() throws Exception {
        assertEquals(JSON.writeValueAsString(service.status(EMAIL)), JSON.writeValueAsString(controller.status(EMAIL)));
        assertEquals(ON_THE_LIST_FULL, JSON.writeValueAsString(controller.status(EMAIL)));
        assertEquals(ON_THE_LIST_FULL, JSON.writeValueAsString(controller.join(joining("Alex Sample", EMAIL))));

        // The same for the routes as the service starts them when the property is not there.
        assertEquals(ON_THE_LIST_FULL, statusCheck(null));
        assertEquals(ON_THE_LIST_FULL, join(null, "Alex Sample", EMAIL));
    }

    @Test
    @DisplayName("full: the status check is answered with the whole entry, as the service builds it")
    void fullStatus() throws Exception {
        String answer = statusCheck("full");

        assertEquals(JSON.writeValueAsString(service.status(EMAIL)), answer);
        assertEquals(ON_THE_LIST_FULL, answer);
    }

    @Test
    @DisplayName("minimal: the status check keeps its keys; id, full_name and status are empty, the rest is as with full")
    void minimalStatus() throws Exception {
        JsonNode full = json(statusCheck("full"));
        // The same entry carries the three when the value is full.
        assertEquals("entry-1", full.get("id").asText());
        assertEquals("Alex Sample", full.get("full_name").asText());
        assertEquals("pending", full.get("status").asText());

        String answer = statusCheck("minimal");

        assertEquals(ON_THE_LIST_MINIMAL, answer);
        JsonNode minimal = json(answer);
        for (String field : NOT_READ) {
            assertTrue(minimal.has(field), field);
            assertTrue(minimal.get(field).isNull(), field);
        }
        assertEquals(withoutTheThree(full), minimal);
        assertFalse(answer.contains("entry-1"), answer);
        assertFalse(answer.contains("Alex Sample"), answer);
        assertFalse(answer.contains("pending"), answer);
        // What the page shows is the same.
        for (String shown : List.of("email", "referral_code", "referral_count", "position", "effective_position",
                "total_count")) {
            assertEquals(full.get(shown), minimal.get(shown), shown);
        }
    }

    @Test
    @DisplayName("joining with an e-mail address already on the waitlist is answered like the status check, both ways")
    void joiningAgain() throws Exception {
        String full = join("full", "Someone Else", EMAIL);
        assertEquals(JSON.writeValueAsString(service.join("Someone Else", EMAIL, "5550101", null, null)), full);
        assertEquals(ON_THE_LIST_FULL, full);

        assertEquals(ON_THE_LIST_MINIMAL, join("minimal", "Someone Else", EMAIL));
    }

    @Test
    @DisplayName("joining for the first time is answered with the new entry: whole with full, without the three with minimal")
    void joiningForTheFirstTime() throws Exception {
        String full = join("full", " Blake Sample ", NEW_EMAIL);
        JsonNode entry = json(full);
        assertEquals("entry-new", entry.get("id").asText());
        assertEquals("Blake Sample", entry.get("full_name").asText());
        assertEquals("pending", entry.get("status").asText());
        assertEquals(NEW_EMAIL, entry.get("email").asText());
        assertEquals(58, entry.get("position").asInt());
        assertEquals(58, entry.get("effective_position").asInt());
        assertEquals(0, entry.get("referral_count").asInt());
        assertTrue(entry.get("referral_code").asText().startsWith("VIM-"));

        JsonNode minimal = json(join("minimal", " Blake Sample ", NEW_EMAIL));

        for (String field : NOT_READ) {
            assertTrue(minimal.has(field), field);
            assertTrue(minimal.get(field).isNull(), field);
        }
        // The referral code is drawn afresh for each new entry; every other field matches.
        ObjectNode expected = (ObjectNode) withoutTheThree(entry);
        expected.set("referral_code", minimal.get("referral_code"));
        assertEquals(expected, minimal);
        assertTrue(minimal.get("referral_code").asText().startsWith("VIM-"));
    }

    @Test
    @DisplayName("minimal: the answer is, character for character, the one an entry holding nothing in those fields gets")
    void minimalLooksLikeAnEntryThatNeverHeldTheThree() throws Exception {
        String minimal = statusCheck("minimal");
        assertEquals(ON_THE_LIST_MINIMAL, minimal);

        WaitlistEntry bare = onTheList();
        bare.setId(null);
        bare.setFullName(null);
        bare.setStatus(null);
        when(waitlist.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(bare));

        assertEquals(JSON.writeValueAsString(service.status(EMAIL)), minimal);
        // For such an entry the two values of the switch answer the same.
        assertEquals(minimal, statusCheck("full"));
        assertEquals(minimal, statusCheck("minimal"));
    }

    @Test
    @DisplayName("a request that is refused is refused the same way with either value")
    void refusals() throws Exception {
        for (String value : List.of("full", "minimal")) {
            VimotionWaitlistController routes = routes(value);

            VacademyException noEmail = assertThrows(VacademyException.class, () -> routes.status(" "));
            assertEquals(HttpStatus.BAD_REQUEST, noEmail.getStatus(), value);
            assertEquals("Email is required", noEmail.getMessage(), value);

            VacademyException unknown =
                    assertThrows(VacademyException.class, () -> routes.status("nobody@example.com"));
            assertEquals(HttpStatus.NOT_FOUND, unknown.getStatus(), value);
            assertEquals("No waitlist entry for that email", unknown.getMessage(), value);

            VacademyException noName =
                    assertThrows(VacademyException.class, () -> routes.join(joining(" ", NEW_EMAIL)));
            assertEquals("Full name is required", noName.getMessage(), value);
            VacademyException noBody = assertThrows(VacademyException.class, () -> routes.join(null));
            assertEquals("Full name is required", noBody.getMessage(), value);
        }
    }

    @Test
    @DisplayName("the count of the waitlist is answered the same with either value")
    void countIsNotTouched() throws Exception {
        for (String value : List.of("full", "minimal")) {
            assertEquals("{\"total\":57}", JSON.writeValueAsString(routes(value).count()), value);
        }
    }

    @Test
    @DisplayName("the requests the waitlist page sends, with no login, get the same two answers")
    void requestsOfTheWaitlistPage() throws Exception {
        String body = "{\"full_name\":\"Alex Sample\",\"email\":\"alex.sample@example.com\","
                + "\"phone_number\":\"5550101\",\"source\":\"landing\"}";

        for (String value : List.of("full", "minimal")) {
            MockMvc page = MockMvcBuilders.standaloneSetup(routes(value)).build();
            String expected = "full".equals(value) ? ON_THE_LIST_FULL : ON_THE_LIST_MINIMAL;

            String checked = page.perform(get("/auth-service/v1/vimotion/waitlist/status").param("email", EMAIL))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String joined = page.perform(post("/auth-service/v1/vimotion/waitlist/join")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();

            assertEquals(json(expected), json(checked), value);
            assertEquals(json(expected), json(joined), value);
            assertEquals("minimal".equals(value), checked.contains("\"full_name\":null"), checked);
            assertEquals("full".equals(value), checked.contains("\"full_name\":\"Alex Sample\""), checked);
        }
    }

    @Test
    @DisplayName("an entry built for the signed-in routes is whole, whatever the value and after an open answer")
    void signedInRoutesAreNotTouched() throws Exception {
        String first = JSON.writeValueAsString(service.toStatusResponse(onTheList()));
        assertEquals(ON_THE_LIST_FULL, first);

        for (String value : List.of("minimal", "full")) {
            statusCheck(value);
            join(value, "Alex Sample", EMAIL);
            assertEquals(first, JSON.writeValueAsString(service.toStatusResponse(onTheList())), value);
        }
    }

    @Test
    @DisplayName("only the value minimal changes the answer; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            assertEquals(ON_THE_LIST_FULL, statusCheck(value), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(ON_THE_LIST_MINIMAL, statusCheck(value), "value: " + value);
        }
    }

    @Test
    @DisplayName("a value that is not there at all is read as full")
    void noValueAtAllIsReadAsFull() throws Exception {
        ReflectionTestUtils.setField(controller, "extraFieldsAnswer", "minimal");
        assertEquals(ON_THE_LIST_MINIMAL, JSON.writeValueAsString(controller.status(EMAIL)));

        ReflectionTestUtils.setField(controller, "extraFieldsAnswer", null);
        assertEquals(ON_THE_LIST_FULL, JSON.writeValueAsString(controller.status(EMAIL)));
    }

    @Test
    @DisplayName("the value is full unless the deployment sets OPEN_EXTRA_FIELDS_ANSWER")
    void fullUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = declared();
        assertEquals("${OPEN_EXTRA_FIELDS_ANSWER:full}", declared.getProperty(PROPERTY));
        Value read = VimotionWaitlistController.class.getDeclaredField("extraFieldsAnswer")
                .getAnnotation(Value.class);
        assertEquals("${open.extra-fields.answer:full}", read.value());
        assertEquals("full", ReflectionTestUtils.getField(new VimotionWaitlistController(), "extraFieldsAnswer"));

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("full", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("OPEN_EXTRA_FIELDS_ANSWER", "minimal");
        assertEquals("minimal", deployment.resolveRequiredPlaceholders(read.value()));
    }

    @Test
    @DisplayName("the line written at startup names the property and the value in use")
    void startupLine() throws Exception {
        // A value that is not one of the two is read as full, and the line says so.
        for (String value : Arrays.asList("full", "minimal", " MINIMAL ", "on", null)) {
            routes(value);
        }

        assertEquals(List.of(
                STARTUP_LINE + "full.",
                STARTUP_LINE + "minimal.",
                STARTUP_LINE + "minimal.",
                STARTUP_LINE + "full.",
                STARTUP_LINE + "full."), infoLines());
    }

    @Test
    @DisplayName("without the property the service starts, answers the whole entry and writes one line")
    void startsWithoutTheProperty() throws Exception {
        VimotionWaitlistController started = started(false, Map.of());

        assertEquals("full", ReflectionTestUtils.getField(started, "extraFieldsAnswer"));
        assertEquals(ON_THE_LIST_FULL, JSON.writeValueAsString(started.status(EMAIL)));
        assertEquals(List.of(STARTUP_LINE + "full."), infoLines());
    }

    @Test
    @DisplayName("with the property file and nothing set by the deployment, the whole entry is answered")
    void fullWithThePropertyFileAlone() throws Exception {
        VimotionWaitlistController started = started(true, Map.of());

        assertEquals("full", ReflectionTestUtils.getField(started, "extraFieldsAnswer"));
        assertEquals(ON_THE_LIST_FULL, JSON.writeValueAsString(started.status(EMAIL)));
        assertEquals(List.of(STARTUP_LINE + "full."), infoLines());
    }

    @Test
    @DisplayName("OPEN_EXTRA_FIELDS_ANSWER=minimal reaches the routes, and the startup line says minimal")
    void minimalReachesTheRoutes() throws Exception {
        VimotionWaitlistController started = started(true, Map.of("OPEN_EXTRA_FIELDS_ANSWER", "minimal"));

        assertEquals("minimal", ReflectionTestUtils.getField(started, "extraFieldsAnswer"));
        assertEquals(ON_THE_LIST_MINIMAL, JSON.writeValueAsString(started.status(EMAIL)));
        assertEquals(ON_THE_LIST_MINIMAL, JSON.writeValueAsString(started.join(joining("Alex Sample", EMAIL))));
        assertEquals(List.of(STARTUP_LINE + "minimal."), infoLines());
    }

    @Test
    @DisplayName("a value the deployment sets that is not minimal leaves the whole entry answered")
    void anotherValueLeavesTheAnswerWhole() throws Exception {
        VimotionWaitlistController started = started(true, Map.of("OPEN_EXTRA_FIELDS_ANSWER", "reduced"));

        assertEquals("reduced", ReflectionTestUtils.getField(started, "extraFieldsAnswer"));
        assertEquals(ON_THE_LIST_FULL, JSON.writeValueAsString(started.status(EMAIL)));
        assertEquals(List.of(STARTUP_LINE + "full."), infoLines());
    }
}
