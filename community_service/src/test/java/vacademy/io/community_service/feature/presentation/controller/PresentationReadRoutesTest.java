package vacademy.io.community_service.feature.presentation.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.community_service.config.Callers;
import vacademy.io.community_service.config.LogLines;
import vacademy.io.community_service.config.ServiceSettings;
import vacademy.io.community_service.feature.presentation.entity.Presentation;
import vacademy.io.community_service.feature.presentation.entity.PresentationSlide;
import vacademy.io.community_service.feature.presentation.entity.question.Question;
import vacademy.io.community_service.feature.presentation.manager.PresentationCrudManager;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;
import vacademy.io.community_service.feature.presentation.repository.PresentationSlideRepository;
import vacademy.io.community_service.feature.presentation.repository.QuestionRepository;
import vacademy.io.community_service.feature.session.controller.AdminSessionController;
import vacademy.io.community_service.feature.session.manager.LiveSessionPersistenceService;
import vacademy.io.community_service.feature.session.manager.LiveSessionService;
import vacademy.io.community_service.feature.session.manager.PresenterKeyService;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Starting a live session of a deck on both create routes, with the real controller, live session service and
 * deck manager over decks kept in memory. deck-1 belongs to institute-1, deck-2 to institute-2 and deck-3 to no
 * institute. Each deck has one question slide whose question is stored with its right answer.
 */
class PresentationReadRoutesTest {

    enum Route {
        CREATE("create", "/create", "$"), CREATE_V2("create_v2", "/v2/create", "$.session");

        /** The name the log line carries. */
        final String name;
        final String path;
        /** Where the answer holds the session. */
        final String session;

        Route(String name, String path, String session) {
            this.name = name;
            this.path = path;
            this.session = session;
        }
    }

    private static final String[] MODES = {"off", "log", "enforce"};
    private static final String ANSWER_KEY = "{\"type\":\"MCQS\",\"data\":{\"correct_option_ids\":[\"option-1\"]}}";

    private final PresentationRepository presentations = mock(PresentationRepository.class);
    private final PresentationSlideRepository slides = mock(PresentationSlideRepository.class);
    private final QuestionRepository questions = mock(QuestionRepository.class);
    private final LiveSessionPersistenceService records = mock(LiveSessionPersistenceService.class);
    private final PresenterKeyService presenterKeys = spy(new PresenterKeyService());
    private final LiveSessionService sessions = new LiveSessionService();
    private final Map<String, Presentation> decks = new HashMap<>();
    private final LogLines log = new LogLines(PresentationReadAccess.class);

    @BeforeEach
    void storedDecks() {
        PresentationCrudManager manager = new PresentationCrudManager();
        ReflectionTestUtils.setField(manager, "presentationRepository", presentations);
        ReflectionTestUtils.setField(manager, "presentationSlideRepository", slides);
        ReflectionTestUtils.setField(manager, "questionRepository", questions);
        ReflectionTestUtils.setField(sessions, "presentationCrudManager", manager);
        ReflectionTestUtils.setField(sessions, "persistenceService", records);
        when(presentations.findById(anyString()))
                .thenAnswer(call -> Optional.ofNullable(decks.get(call.<String>getArgument(0))));
        when(presentations.findInstituteOfDeck(anyString())).thenAnswer(call -> {
            Presentation deck = decks.get(call.<String>getArgument(0));
            return deck == null ? List.of() : Collections.singletonList(deck.getInstituteId());
        });
        deck("deck-1", "institute-1");
        deck("deck-2", "institute-2");
        deck("deck-3", null);
    }

    private void deck(String id, String instituteId) {
        Presentation deck = Presentation.builder().id(id).title("Title of " + id).instituteId(instituteId)
                .status("PUBLISHED").build();
        decks.put(id, deck);
        Question question = new Question("question-of-" + id);
        question.setQuestionType("MCQS");
        question.setQuestionResponseType("OPTION");
        question.setAutoEvaluationJson(ANSWER_KEY);
        when(questions.findById("question-of-" + id)).thenReturn(Optional.of(question));
        PresentationSlide slide = new PresentationSlide();
        slide.setId("slide-of-" + id);
        slide.setPresentation(deck);
        slide.setSource("question");
        slide.setSourceId("question-of-" + id);
        slide.setStatus("PUBLISHED");
        slide.setSlideOrder(0);
        when(slides.findAllByPresentationAndStatusNotOrderBySlideOrderAsc(deck, "DELETED")).thenReturn(List.of(slide));
    }

    @AfterEach
    void signOut() {
        Callers.signOut();
        log.close();
    }

    @SuppressWarnings("unchecked")
    private int sessionsInMemory() {
        return ((Map<String, ?>) ReflectionTestUtils.getField(sessions, "sessions")).size();
    }

    private ResultActions perform(String mode, MockHttpServletRequestBuilder request, String clientId) throws Exception {
        AdminSessionController presenter = new AdminSessionController();
        ReflectionTestUtils.setField(presenter, "liveSessionService", sessions);
        ReflectionTestUtils.setField(presenter, "presenterKeyService", presenterKeys);
        ReflectionTestUtils.setField(presenter, "persistenceService", records);
        ReflectionTestUtils.setField(presenter, "presentationReadAccess", new PresentationReadAccess(presentations, mode));
        clearInvocations(presentations, records, presenterKeys);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(presenter).setControllerAdvice(new GlobalExceptionHandler()).build();
        return mvc.perform(clientId == null ? request : request.header("clientId", clientId));
    }

    private static MockHttpServletRequestBuilder request(Route route, String body) {
        return post("/community-service/engage/admin" + route.path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** The request the presenter screens send for a deck. */
    private ResultActions start(Route route, String mode, String deckId, String clientId) throws Exception {
        return perform(mode, request(route, "{\"source\":\"PRESENTATION\",\"source_id\":\"" + deckId + "\"}"), clientId);
    }

    /** A session was made and the answer holds the deck with the right answer of its question. */
    private void assertServed(Route route, int sessionsBefore, ResultActions answer, String deckId) throws Exception {
        answer.andExpect(status().isOk())
                .andExpect(jsonPath(route.session + ".session_id").isNotEmpty())
                .andExpect(jsonPath(route.session + ".session_status").value("INIT"))
                .andExpect(jsonPath(route.session + ".slides.id").value(deckId))
                .andExpect(jsonPath(route.session + ".slides.added_slides[0].added_question.auto_evaluation_json")
                        .value(ANSWER_KEY));
        assertThat(sessionsInMemory()).isEqualTo(sessionsBefore + 1);
        verify(records).asyncSaveSession(any());
        if (route == Route.CREATE_V2) {
            answer.andExpect(jsonPath("$.presenter_key").isNotEmpty());
            verify(presenterKeys).issue(anyString());
        } else {
            answer.andExpect(jsonPath("$.presenter_key").doesNotExist());
            verify(presenterKeys, never()).issue(anyString());
        }
    }

    /** No session was made: nothing of the deck was read, nothing stored and no key issued. */
    private void assertRefused(int sessionsBefore, ResultActions answer) throws Exception {
        answer.andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Only staff of this institute can do this"))
                .andExpect(jsonPath("$.session_id").doesNotExist())
                .andExpect(jsonPath("$.session").doesNotExist())
                .andExpect(jsonPath("$.slides").doesNotExist())
                .andExpect(jsonPath("$.presenter_key").doesNotExist());
        assertThat(sessionsInMemory()).isEqualTo(sessionsBefore);
        verify(presentations, never()).findById(anyString());
        verifyNoInteractions(records);
        verify(presenterKeys, never()).issue(anyString());
    }

    private static String line(Route route, String reason, String user, String institute, String mode) {
        return "PRESENTATION_READ_WOULD_REFUSE route=" + route.name + " reason=" + reason + " user=" + user
                + " institute=" + institute + " mode=" + mode;
    }

    /**
     * Signs in who the case names, role@institute: the role is the one the caller holds in the institute of the
     * clientId header, which is returned. "nobody" signs nobody in.
     */
    private static String signIn(String caller) {
        Callers.signOut();
        if ("nobody".equals(caller)) {
            return null;
        }
        String[] parts = caller.split("@", -1);
        if (parts[0].isEmpty()) {
            Callers.signIn("user-1");
        } else {
            Callers.signIn("user-1", parts[0]);
        }
        return parts.length > 1 ? parts[1] : null;
    }

    @ParameterizedTest
    @CsvSource({"nobody, not_signed_in, null", "STUDENT@institute-1, not_staff, user-1",
            "PARENT@institute-1, not_staff, user-1", "GUARDIAN@institute-1, not_staff, user-1",
            "@institute-1, not_staff, user-1", "ADMIN@institute-2, another_institute, user-1",
            "TEACHER, another_institute, user-1"})
    void aCallerWhoIsNotStaffOfTheDecksInstituteIsRefusedInEnforceAndServedInLogAndOff(String caller, String reason,
            String user) throws Exception {
        String clientId = signIn(caller);
        for (Route route : Route.values()) {
            int before = sessionsInMemory();
            assertRefused(before, start(route, "enforce", "deck-1", clientId));
            assertThat(log.warnings()).containsExactly(line(route, reason, user, "institute-1", "enforce"));
            log.clear();

            assertServed(route, before, start(route, "log", "deck-1", clientId), "deck-1");
            assertThat(log.warnings()).containsExactly(line(route, reason, user, "institute-1", "log"));
            log.clear();

            assertServed(route, before + 1, start(route, "off", "deck-1", clientId), "deck-1");
            verify(presentations, never()).findInstituteOfDeck(anyString());
            assertThat(log.warnings()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "TEACHER", "EVALUATOR", "BRANCH HEAD"})
    void staffOfTheDecksInstituteStartASessionInEveryModeWithOneReadAndNoLine(String role) throws Exception {
        Callers.signIn("staff-1", role);
        for (String mode : MODES) {
            for (Route route : Route.values()) {
                int before = sessionsInMemory();
                assertServed(route, before, start(route, mode, "deck-1", "institute-1"), "deck-1");
                verify(presentations, times(mode.equals("off") ? 0 : 1)).findInstituteOfDeck("deck-1");
            }
        }
        assertThat(log.warnings()).isEmpty();
    }

    @Test
    void aPlatformSuperAdminStartsASessionInEveryModeWithoutAReadOrALine() throws Exception {
        Callers.signIn("super-1");
        try (MockedStatic<SuperAdminAuthUtil> platform = mockStatic(SuperAdminAuthUtil.class)) {
            platform.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("super-1")).thenReturn(true);
            for (String mode : MODES) {
                for (Route route : Route.values()) {
                    int before = sessionsInMemory();
                    assertServed(route, before, start(route, mode, "deck-2", "institute-1"), "deck-2");
                    verify(presentations, never()).findInstituteOfDeck(anyString());
                }
            }
        }
        assertThat(log.warnings()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"nobody, null", "STUDENT@institute-1, user-1", "TEACHER@institute-1, user-1"})
    void aDeckWithoutAnInstituteRefusesNobodyAndTheLineSaysUnknown(String caller, String user) throws Exception {
        deck("deck-4", " ");
        String clientId = signIn(caller);
        for (Route route : Route.values()) {
            for (String deckId : List.of("deck-3", "deck-4")) {
                for (String mode : List.of("enforce", "log")) {
                    int before = sessionsInMemory();
                    assertServed(route, before, start(route, mode, deckId, clientId), deckId);
                    assertThat(log.warnings()).containsExactly(line(route, "unknown", user, "null", mode));
                    log.clear();
                }
                assertServed(route, sessionsInMemory(), start(route, "off", deckId, clientId), deckId);
                assertThat(log.warnings()).isEmpty();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    void aDeckWhoseInstituteCannotBeReadRefusesNobodyAndTheLineSaysUnknown(Route route) throws Exception {
        Callers.signIn("learner-1", "STUDENT");
        doThrow(new DataAccessResourceFailureException("no connection")).when(presentations).findInstituteOfDeck(anyString());
        for (String mode : List.of("enforce", "log")) {
            int before = sessionsInMemory();
            assertServed(route, before, start(route, mode, "deck-1", "institute-1"), "deck-1");
            verify(presentations).findInstituteOfDeck("deck-1");
            assertThat(log.warnings()).containsExactly(line(route, "unknown", "learner-1", "null", mode));
            log.clear();
        }
    }

    @ParameterizedTest
    @EnumSource(Route.class)
    void aDeckThatIsNotStoredHasTheAnswerOfTheRouteInEveryMode(Route route) throws Exception {
        Callers.signIn("learner-1", "STUDENT");
        for (String mode : MODES) {
            int before = sessionsInMemory();
            start(route, mode, "no-such-deck", "institute-1").andExpect(status().is(510))
                    .andExpect(jsonPath("$.ex").value("Presentation not found"));
            assertThat(sessionsInMemory()).isEqualTo(before);
        }
        assertThat(log.warnings()).isEmpty();
    }

    /** The record of a session names the deck of source_id whatever its source is, and a session can do without a deck. */
    @ParameterizedTest
    @EnumSource(Route.class)
    void theDeckOfSourceIdIsAskedForWhateverTheSourceIs(Route route) throws Exception {
        Callers.signIn("staff-1", "TEACHER");
        String otherSource = "{\"source\":\"OTHER\",\"source_id\":\"deck-2\"}";
        int before = sessionsInMemory();
        assertRefused(before, perform("enforce", request(route, otherSource), "institute-1"));
        assertThat(log.warnings()).containsExactly(line(route, "another_institute", "staff-1", "institute-2", "enforce"));
        log.clear();

        perform("enforce", request(route, otherSource), "institute-2").andExpect(status().isOk())
                .andExpect(jsonPath(route.session + ".session_status").value("INIT"));
        assertThat(sessionsInMemory()).isEqualTo(before + 1);
        assertThat(log.warnings()).isEmpty();

        perform("enforce", request(route, "{\"source\":\"OTHER\"}"), "institute-1").andExpect(status().isOk())
                .andExpect(jsonPath(route.session + ".session_status").value("INIT"));
        verify(presentations, never()).findInstituteOfDeck(any());
        assertThat(sessionsInMemory()).isEqualTo(before + 2);
        assertThat(log.warnings()).isEmpty();
    }

    @Test
    void aStoredInstituteThatIsNotAnIdIsNotWritten() throws Exception {
        deck("deck-5", "institute 5\nline two");
        Callers.signIn("learner-1", "STUDENT");

        assertServed(Route.CREATE, sessionsInMemory(), start(Route.CREATE, "log", "deck-5", "institute-1"), "deck-5");

        assertThat(log.all()).containsExactly(
                "Starting a live session of a deck, for staff of its institute: security.presentation-reads.mode=log.",
                line(Route.CREATE, "not_staff", "learner-1", "invalid", "log"));
    }

    @ParameterizedTest
    @CsvSource(value = {"null,log", "off,off", "enforce,enforce", "ENFORCE,enforce", "log,log", "strict,log", "'',log"},
            nullValues = "null")
    void theDeploymentValueReachesTheRuleThroughThePropertiesFile(String deployed, String mode) throws Exception {
        Callers.signIn("learner-1", "STUDENT");
        try (var context = ServiceSettings.context(deployed == null ? Map.of() : Map.of("PRESENTATION_READS_MODE", deployed))) {
            context.registerBean(PresentationRepository.class, () -> presentations);
            context.register(PresentationReadAccess.class);
            context.refresh();
            assertThat(log.infos()).containsExactly(
                    "Starting a live session of a deck, for staff of its institute: security.presentation-reads.mode=" + mode + ".");

            PresentationReadAccess access = context.getBean(PresentationReadAccess.class);
            if (mode.equals("enforce")) {
                assertThatThrownBy(() -> access.toDeck("create", "deck-1", "institute-1")).hasMessageContaining("403");
            } else {
                access.toDeck("create", "deck-1", "institute-1");
            }
            assertThat(log.warnings()).hasSize(mode.equals("off") ? 0 : 1);
        }
    }

    @Test
    void withoutThePropertyTheModeIsLog() {
        Callers.signIn("learner-1", "STUDENT");
        try (var context = ServiceSettings.withoutProperties()) {
            context.registerBean(PresentationRepository.class, () -> presentations);
            context.register(PresentationReadAccess.class);
            context.refresh();
            assertThat(log.infos()).containsExactly(
                    "Starting a live session of a deck, for staff of its institute: security.presentation-reads.mode=log.");

            context.getBean(PresentationReadAccess.class).toDeck("create", "deck-1", "institute-1");

            assertThat(log.warnings()).containsExactly(line(Route.CREATE, "not_staff", "learner-1", "institute-1", "log"));
        }
    }
}
