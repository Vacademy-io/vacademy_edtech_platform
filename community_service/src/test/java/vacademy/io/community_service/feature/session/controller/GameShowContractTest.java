package vacademy.io.community_service.feature.session.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.community_service.feature.presentation.controller.PresentationReadAccess;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.manager.PresentationCrudManager;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;
import vacademy.io.community_service.feature.presentation.util.AnswerKeySanitizer;
import vacademy.io.community_service.feature.session.dto.admin.LeaderboardEntryDto;
import vacademy.io.community_service.feature.session.dto.admin.LiveSessionDto;
import vacademy.io.community_service.feature.session.dto.participant.ParticipantResponseDto;
import vacademy.io.community_service.feature.session.game.AvatarImageStore;
import vacademy.io.community_service.feature.session.game.FinishedGameBoards;
import vacademy.io.community_service.feature.session.game.GameShowScoring;
import vacademy.io.community_service.feature.session.game.GameShowSettings;
import vacademy.io.community_service.feature.session.manager.LiveSessionPersistenceService;
import vacademy.io.community_service.feature.session.manager.LiveSessionService;
import vacademy.io.community_service.feature.session.manager.LiveSessionSummaryAiService;
import vacademy.io.community_service.feature.session.manager.NotificationService;
import vacademy.io.community_service.feature.session.manager.PresenterKeyService;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Game Show contract (settings, get-ready, close / reveal / podium / theme, scoring, learner
 * game_event payloads, answered counter, avatars and photo avatars), over the real controllers
 * and service with storage, AI and email faked. CLASSIC sessions must keep their payloads.
 */
class GameShowContractTest {

    private static final String ADMIN = "/community-service/engage/admin";
    private static final String LEARNER = "/community-service/engage/learner";
    private static final String KEY_HEADER = "X-Presenter-Token";
    private static final String NOT_JOINED = "You are not part of this session. Please join again.";

    /**
     * 0 content, 1 g1 MCQS (o1), 2 g2 poll, 3 g3 NUMERIC (5), 4 g4 MCQM (m1+m2), 5 g5 LONG_ANSWER,
     * 6 g6 MCQS (x1), 7 g7 ONE_WORD (Paris).
     */
    private static final String DECK = """
            {"id":"deck-1","title":"Quiz","added_slides":[
             {"id":"intro","source":"excalidraw"},
             {"id":"g1","source":"question","added_question":{"id":"q1","question_type":"MCQS",
               "auto_evaluation_json":"{\\"type\\":\\"MCQS\\",\\"data\\":{\\"correct_option_ids\\":[\\"o1\\"]}}",
               "options":[{"id":"o1","text":{"content":"Paris"}},{"id":"o2","text":{"content":"Rome"}},
                          {"id":"o3","text":{"content":"Oslo"}}]}},
             {"id":"g2","source":"question","added_question":{"id":"q2","question_type":"MCQS",
               "auto_evaluation_json":"{\\"type\\":\\"MCQS\\",\\"data\\":{\\"correct_option_ids\\":[]}}",
               "options":[{"id":"p1","text":{"content":"A"}},{"id":"p2","text":{"content":"B"}}]}},
             {"id":"g3","source":"question","added_question":{"id":"q3","question_type":"NUMERIC",
               "auto_evaluation_json":"{\\"type\\":\\"NUMERIC\\",\\"data\\":{\\"validAnswers\\":[5.0]}}"}},
             {"id":"g4","source":"question","added_question":{"id":"q4","question_type":"MCQM",
               "auto_evaluation_json":"{\\"type\\":\\"MCQM\\",\\"data\\":{\\"correct_option_ids\\":[\\"m1\\",\\"m2\\"]}}",
               "options":[{"id":"m1","text":{"content":"2"}},{"id":"m2","text":{"content":"3"}},
                          {"id":"m3","text":{"content":"4"}}]}},
             {"id":"g5","source":"question","added_question":{"id":"q5","question_type":"LONG_ANSWER"}},
             {"id":"g6","source":"question","added_question":{"id":"q6","question_type":"MCQS",
               "auto_evaluation_json":"{\\"type\\":\\"MCQS\\",\\"data\\":{\\"correct_option_ids\\":[\\"x1\\"]}}",
               "options":[{"id":"x1","text":{"content":"Yes"}},{"id":"x2","text":{"content":"No"}}]}},
             {"id":"g7","source":"question","added_question":{"id":"q7","question_type":"ONE_WORD",
               "auto_evaluation_json":"{\\"type\\":\\"ONE_WORD\\",\\"data\\":{\\"answer\\":\\"Paris\\"}}"}}
            ]}""";

    private static final String GAME = "{\"game_mode\":\"GAME_SHOW\",\"get_ready_seconds\":0,"
            + "\"default_seconds_for_question\":20";

    private final ObjectMapper json = new ObjectMapper();
    private final ScheduledExecutorService heartbeats = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService broadcasts = Executors.newSingleThreadExecutor();

    private MockMvc mvc;
    private LiveSessionService service;

    @BeforeEach
    void setUp() {
        PresentationCrudManager presentations = mock(PresentationCrudManager.class);
        when(presentations.getPresentation(anyString())).thenAnswer(
                inv -> ResponseEntity.ok(AnswerKeySanitizer.MAPPER.readValue(DECK, AddPresentationDto.class)));
        when(presentations.getPresentationInstituteId(anyString())).thenReturn("INST_1");

        service = new LiveSessionService();
        ReflectionTestUtils.setField(service, "presentationCrudManager", presentations);
        ReflectionTestUtils.setField(service, "notificationService", mock(NotificationService.class));
        ReflectionTestUtils.setField(service, "liveSessionSummaryAiService", mock(LiveSessionSummaryAiService.class));
        ReflectionTestUtils.setField(service, "persistenceService", mock(LiveSessionPersistenceService.class));
        ReflectionTestUtils.setField(service, "broadcastExecutor", broadcasts);

        AdminSessionController admin = new AdminSessionController();
        admin.unkeyedMode = "log";
        ReflectionTestUtils.setField(admin, "liveSessionService", service);
        ReflectionTestUtils.setField(admin, "presenterKeyService", new PresenterKeyService());
        ReflectionTestUtils.setField(admin, "persistenceService", mock(LiveSessionPersistenceService.class));
        ReflectionTestUtils.setField(admin, "presentationReadAccess",
                new PresentationReadAccess(mock(PresentationRepository.class), "log"));
        ReflectionTestUtils.setField(admin, "sseHeartbeatScheduler", heartbeats);

        ParticipantSessionController learner = new ParticipantSessionController();
        ReflectionTestUtils.setField(learner, "liveSessionService", service);
        ReflectionTestUtils.setField(learner, "sseHeartbeatScheduler", heartbeats);

        mvc = MockMvcBuilders.standaloneSetup(admin, learner)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        heartbeats.shutdownNow();
        broadcasts.shutdownNow();
    }

    // ---- 1.1 settings ----

    @Test
    void settingsDefaultToClassicAndUnknownValuesFallBack() throws Exception {
        JsonNode plain = session("{}").created;
        assertThat(plain.get("game_mode").asText()).isEqualTo("CLASSIC");
        assertThat(plain.get("theme_id").asText()).isEqualTo("prime_time");
        assertThat(plain.get("speed_scoring").asBoolean()).isTrue();
        assertThat(plain.get("streak_mode").asText()).isEqualTo("SMALL");
        assertThat(plain.get("get_ready_seconds").asInt()).isEqualTo(3);
        // Classic: no leaderboard between questions unless the host asks for it.
        assertThat(plain.get("scoreboard_each_question").asBoolean()).isFalse();
        assertThat(plain.get("leaderboard_auto_seconds").asInt()).isEqualTo(5);
        assertThat(plain.get("phone_sounds").asBoolean()).isFalse();
        assertThat(plain.get("phone_buttons_only").asBoolean()).isFalse();
        assertThat(plain.get("allow_custom_avatars").asBoolean()).isTrue();
        assertThat(plain.get("server_time").asLong()).isPositive();
        assertThat(plain.has("answer_open_at")).isTrue();
        assertThat(plain.get("answer_open_at").isNull()).isTrue();
        assertThat(plain.get("game_phase").isNull()).isTrue();

        JsonNode odd = session("{\"game_mode\":\"KAHOOT\",\"theme_id\":\"neon\",\"streak_mode\":\"HUGE\","
                + "\"get_ready_seconds\":25}").created;
        assertThat(odd.get("game_mode").asText()).isEqualTo("CLASSIC");
        assertThat(odd.get("theme_id").asText()).isEqualTo("prime_time");
        assertThat(session("{\"theme_id\":\"Arcade_Pop\"}").created.get("theme_id").asText()).isEqualTo("arcade_pop");
        assertThat(session("{\"theme_id\":\"block_party\"}").created.get("theme_id").asText()).isEqualTo("block_party");
        assertThat(odd.get("streak_mode").asText()).isEqualTo("SMALL");
        assertThat(odd.get("get_ready_seconds").asInt()).isEqualTo(10);
        assertThat(session("{\"get_ready_seconds\":-3}").created.get("get_ready_seconds").asInt()).isZero();

        // Game Show keeps the leaderboard on by default; Classic takes it when asked.
        assertThat(session(GAME + "}").created.get("scoreboard_each_question").asBoolean()).isTrue();
        JsonNode classicBoard = session("{\"scoreboard_each_question\":true,\"leaderboard_auto_seconds\":10}").created;
        assertThat(classicBoard.get("game_mode").asText()).isEqualTo("CLASSIC");
        assertThat(classicBoard.get("scoreboard_each_question").asBoolean()).isTrue();
        assertThat(classicBoard.get("leaderboard_auto_seconds").asInt()).isEqualTo(10);
        assertThat(session("{\"leaderboard_auto_seconds\":99}").created.get("leaderboard_auto_seconds").asInt())
                .isEqualTo(30);
        assertThat(session("{\"leaderboard_auto_seconds\":0}").created.get("leaderboard_auto_seconds").asInt())
                .isEqualTo(1);

        // The v1 /create takes them too.
        JsonNode v1 = tree(mvc.perform(post(ADMIN + "/create").contentType(MediaType.APPLICATION_JSON).content(
                "{\"source\":\"PRESENTATION\",\"source_id\":\"deck-1\",\"game_mode\":\"game_show\","
                        + "\"theme_id\":\"Clarity\",\"speed_scoring\":false,\"streak_mode\":\"spicy\","
                        + "\"get_ready_seconds\":5,\"scoreboard_each_question\":false,\"phone_sounds\":true,"
                        + "\"allow_custom_avatars\":false}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(v1.get("game_mode").asText()).isEqualTo("GAME_SHOW");
        assertThat(v1.get("theme_id").asText()).isEqualTo("clarity");
        assertThat(v1.get("speed_scoring").asBoolean()).isFalse();
        assertThat(v1.get("streak_mode").asText()).isEqualTo("SPICY");
        assertThat(v1.get("get_ready_seconds").asInt()).isEqualTo(5);
        assertThat(v1.get("scoreboard_each_question").asBoolean()).isFalse();
        assertThat(v1.get("phone_sounds").asBoolean()).isTrue();
        assertThat(v1.get("allow_custom_avatars").asBoolean()).isFalse();
    }

    @Test
    void joinPageCanReadOnlyTheLookOfAGameShowSession() throws Exception {
        Session game = session("{\"game_mode\":\"GAME_SHOW\",\"theme_id\":\"block_party\"}");
        JsonNode look = tree(mvc.perform(get(LEARNER + "/session-look/" + game.inviteCode.toLowerCase()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(look.toString()).isEqualTo("{\"game_mode\":\"GAME_SHOW\",\"theme_id\":\"block_party\"}");

        Session classic = session("{}");
        JsonNode plain = tree(mvc.perform(get(LEARNER + "/session-look/" + classic.inviteCode))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(plain.toString()).isEqualTo("{\"game_mode\":\"CLASSIC\",\"theme_id\":null}");

        JsonNode unknown = tree(mvc.perform(get(LEARNER + "/session-look/NOPE99"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(unknown.get("game_mode").asText()).isEqualTo("CLASSIC");

        finish(game);
        JsonNode finished = tree(mvc.perform(get(LEARNER + "/session-look/" + game.inviteCode))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(finished.get("game_mode").asText()).isEqualTo("CLASSIC");
    }

    @Test
    void learnersGetTheirSettingsButNotThePresenterOnes() throws Exception {
        Session s = session(GAME + ",\"phone_sounds\":true,\"phone_buttons_only\":true}");
        JsonNode joined = tree(join(s, "a", null, null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        JsonNode updated = tree(mvc.perform(get(LEARNER + "/get-updated-details/" + s.id))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        for (JsonNode view : List.of(joined, updated)) {
            assertThat(view.get("game_mode").asText()).isEqualTo("GAME_SHOW");
            assertThat(view.get("theme_id").asText()).isEqualTo("prime_time");
            assertThat(view.get("phone_sounds").asBoolean()).isTrue();
            assertThat(view.get("phone_buttons_only").asBoolean()).isTrue();
            assertThat(view.get("speed_scoring").asBoolean()).isTrue();
            assertThat(view.get("streak_mode").asText()).isEqualTo("SMALL");
            assertThat(view.get("get_ready_seconds").asInt()).isZero();
            assertThat(view.get("allow_custom_avatars").asBoolean()).isTrue();
            assertThat(view.has("scoreboard_each_question")).isFalse();
            assertThat(view.has("leaderboard_auto_seconds")).isFalse();
            assertThat(view.has("answer_open_at")).isFalse();
            assertThat(view.has("game_phase")).isFalse();
        }
    }

    // ---- 1.2 / 1.3 get ready + phases ----

    @Test
    void answersWaitForTheGetReadyCountdownAndTheSlideEventCarriesGameFields() throws Exception {
        Session s = session("{\"game_mode\":\"GAME_SHOW\",\"get_ready_seconds\":3}");
        String a = token(join(s, "a", null, null));
        MvcResult stream = stream(s, "a", a);
        start(s);
        JsonNode first = await(stream, "session_event_learner", e -> e.path("currentSlideIndex").asInt(-1) == 0);
        assertThat(first.has("game_phase")).isTrue();
        assertThat(first.get("game_phase").isNull()).isTrue(); // content slide
        assertThat(first.get("question_number").isNull()).isTrue();
        assertThat(first.get("total_questions").asInt()).isEqualTo(7);

        long before = System.currentTimeMillis();
        JsonNode moved = tree(move(s, 1));
        assertThat(moved.get("game_phase").asText()).isEqualTo("INTRO");
        assertThat(moved.get("answer_open_at").asLong()).isBetween(before + 3000, System.currentTimeMillis() + 3000);
        assertThat(moved.get("slide_start_timestamp").asLong()).isEqualTo(moved.get("answer_open_at").asLong());
        JsonNode slide = await(stream, "session_event_learner", e -> e.path("currentSlideIndex").asInt(-1) == 1);
        assertThat(slide.get("answer_open_at").asLong()).isEqualTo(moved.get("answer_open_at").asLong());
        assertThat(slide.get("question_number").asInt()).isEqualTo(1);
        assertThat(slide.get("total_questions").asInt()).isEqualTo(7);
        assertThat(slide.get("game_phase").asText()).isEqualTo("INTRO");

        expectError(respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}"),
                "Get ready\u2026 answers open in a moment.");

        openAnswersNow(s);
        assertThat(live(s).getGamePhase()).isEqualTo("OPEN");
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
    }

    // ---- 1.4 presenter endpoints ----

    @Test
    void gameCallsNeedThePresenterKeyAndGameShowMode() throws Exception {
        Session game = session(GAME + "}");
        for (String path : List.of("/game/close", "/game/reveal", "/game/podium", "/game/theme", "/avatar-reset")) {
            mvc.perform(post(ADMIN + "/" + game.id + path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(ADMIN + "/" + game.id + path).header(KEY_HEADER, "wrong")
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        }
        Session classic = session("{}");
        for (String path : List.of("/game/close", "/game/reveal", "/game/podium", "/game/theme")) {
            expectError(presenterPost(classic, path, "{\"theme_id\":\"clarity\"}"),
                    "Game Show mode is off for this session.");
        }

        expectError(presenterPost(game, "/game/close", "{}"), "Session is not live.");
        expectError(presenterPost(game, "/game/podium", "{}"), "The game has not started yet.");
        start(game);
        expectError(presenterPost(game, "/game/reveal", "{}"), "The current slide is not a question.");
    }

    @Test
    void closeEndsAnswersAndTheMoveGraceDoesNotReopenIt() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "a", null, null));
        String b = token(join(s, "b", null, null));
        String c = token(join(s, "c", null, null));
        MvcResult streamA = stream(s, "a", a);
        start(s);
        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());

        JsonNode closed = tree(presenterPost(s, "/game/close", "{}").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
        assertThat(closed.get("slide_id").asText()).isEqualTo("g1");
        assertThat(closed.get("game_phase").asText()).isEqualTo("CLOSED");
        JsonNode event = await(streamA, "game_event", e -> "QUESTION_CLOSED".equals(e.path("type").asText()));
        assertThat(event.get("slide_id").asText()).isEqualTo("g1");
        expectError(respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o1\"]}"), "Time's up for this question.");
        // Idempotent.
        assertThat(tree(presenterPost(s, "/game/close", "{}").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString())).isEqualTo(closed);

        // A reconnect while CLOSED gets QUESTION_CLOSED again.
        MvcResult again = stream(s, "a", a);
        assertThat(events(again, "game_event")).anyMatch(e -> "QUESTION_CLOSED".equals(e.path("type").asText()));

        // Closed before the move: the 3 s grace does not take it.
        move(s, 2);
        expectError(respond(s, "g1", "c", c, "{\"selected_option_ids\":[\"o1\"]}"), "Time's up for this question.");
        // Still open when the presenter moved on: the grace takes it, as in CLASSIC.
        respond(s, "g2", "a", a, "{\"selected_option_ids\":[\"p1\"]}").andExpect(status().isOk());
        move(s, 3);
        respond(s, "g2", "b", b, "{\"selected_option_ids\":[\"p2\"]}").andExpect(status().isOk());
        assertThat(live(s).getSlideResponses().get("g2")).hasSize(2);
    }

    @Test
    void afterThePodiumTheMoveGraceTakesNoMoreAnswers() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "a", null, null));
        String b = token(join(s, "b", null, null));
        start(s);
        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        move(s, 0); // on to a closing slide without a reveal, then straight to the podium
        JsonNode podium = tree(presenterPost(s, "/game/podium", "{}").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
        // b's answer to g1 is inside the 3 s move grace, but the final standings are already out.
        expectError(respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o1\"]}"), "Time's up for this question.");
        assertThat(live(s).getSlideResponses().get("g1")).hasSize(1);
        JsonNode board = tree(adminGet(s, "/leaderboard"));
        for (int i = 0; i < 2; i++) {
            assertThat(board.get(i).get("username").asText()).isEqualTo(podium.get("entries").get(i).get("name").asText());
            assertThat(board.get(i).get("total_score").asLong()).isEqualTo(podium.get("entries").get(i).get("score").asLong());
        }
    }

    @Test
    void closeOrRevealForASlideAlreadyLeftChangesNothing() throws Exception {
        Session s = session(GAME + "}");
        start(s);
        move(s, 1);
        move(s, 2); // the presenter's close / reveal for g1 lands after this move
        expectError(presenterPost(s, "/game/close", "{\"slide_id\":\"g1\"}"), "This question is no longer on screen.");
        expectError(presenterPost(s, "/game/reveal", "{\"slide_id\":\"g1\"}"), "This question is no longer on screen.");
        assertThat(live(s).getGameState().isClosed("g2")).isFalse();
        assertThat(live(s).getGameState().reveal("g2")).isNull();
        // The slide on screen (and no slide_id, as older presenters send) still works.
        assertThat(tree(presenterPost(s, "/game/close", "{\"slide_id\":\"g2\"}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("slide_id").asText()).isEqualTo("g2");
        assertThat(reveal(s).get("slide_id").asText()).isEqualTo("g2");
    }

    @Test
    void themeChangesLiveIncludingTheLobby() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "a", null, null));
        MvcResult stream = stream(s, "a", a);
        JsonNode result = tree(presenterPost(s, "/game/theme", "{\"theme_id\":\"utsav_lights\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(result.get("theme_id").asText()).isEqualTo("utsav_lights");
        JsonNode event = await(stream, "game_event", e -> "THEME_CHANGED".equals(e.path("type").asText()));
        assertThat(event.get("theme_id").asText()).isEqualTo("utsav_lights");
        assertThat(live(s).getThemeId()).isEqualTo("utsav_lights");
        assertThat(tree(presenterPost(s, "/game/theme", "{\"theme_id\":\"arcade_pop\"}").andReturn().getResponse()
                .getContentAsString()).get("theme_id").asText()).isEqualTo("arcade_pop");
        assertThat(tree(presenterPost(s, "/game/theme", "{\"theme_id\":\"nope\"}").andReturn().getResponse()
                .getContentAsString()).get("theme_id").asText()).isEqualTo("prime_time");
    }

    // ---- 1.5 scoring ----

    @Test
    void speedPointsFallFrom1000To500AcrossTheTimer() {
        assertThat(GameShowScoring.basePoints(1, 0, 20, true)).isEqualTo(1000);
        assertThat(GameShowScoring.basePoints(1, 500, 20, true)).isEqualTo(1000);
        assertThat(GameShowScoring.basePoints(1, 10_250, 20, true)).isEqualTo(750);
        assertThat(GameShowScoring.basePoints(1, 20_000, 20, true)).isEqualTo(500);
        assertThat(GameShowScoring.basePoints(1, 21_900, 20, true)).isEqualTo(500); // inside the 2 s grace
        assertThat(GameShowScoring.basePoints(1, 15_000, 20, false)).isEqualTo(1000); // accuracy mode
        assertThat(GameShowScoring.basePoints(1, 15_000, 0, true)).isEqualTo(1000); // no time limit
        assertThat(GameShowScoring.basePoints(0.5, 500, 20, true)).isEqualTo(500);
        assertThat(GameShowScoring.basePoints(0, 500, 20, true)).isZero();
        assertThat(GameShowScoring.speedFactor(10_250, 20, true)).isCloseTo(0.75, within(1e-9));
    }

    @Test
    void multiSelectGivesPartialCreditWithAPenalty() {
        Set<String> right = Set.of("m1", "m2");
        assertThat(GameShowScoring.multiSelectCredit(right, List.of("m1", "m2"))).isEqualTo(1.0);
        assertThat(GameShowScoring.multiSelectCredit(right, List.of("m1"))).isEqualTo(0.5);
        assertThat(GameShowScoring.multiSelectCredit(right, List.of("m1", "m1"))).isEqualTo(0.5);
        assertThat(GameShowScoring.multiSelectCredit(right, List.of("m1", "m3"))).isZero();
        assertThat(GameShowScoring.multiSelectCredit(right, List.of("m1", "m2", "m3"))).isEqualTo(0.5);
        assertThat(GameShowScoring.multiSelectCredit(right, List.of("m3"))).isZero();
        assertThat(GameShowScoring.multiSelectCredit(right, List.of())).isZero();
    }

    @Test
    void streakBonusSmallSpicyAndOff() {
        assertThat(List.of(1, 2, 3, 4, 7).stream().map(n -> GameShowScoring.streakBonus("SMALL", n)))
                .containsExactly(0, 50, 100, 150, 150);
        assertThat(List.of(1, 2, 3, 4, 7).stream().map(n -> GameShowScoring.streakBonus("SPICY", n)))
                .containsExactly(0, 100, 200, 300, 300);
        assertThat(List.of(1, 2, 3, 4, 7).stream().map(n -> GameShowScoring.streakBonus("OFF", n)))
                .containsExactly(0, 0, 0, 0, 0);
    }

    @Test
    void streaksGrowPauseOnUnscoredQuestionsAndResetOnMissesSmall() throws Exception {
        playStreakGame("SMALL", 4300, new int[] { 0, 50, 100, 150 });
    }

    @Test
    void streaksSpicy() throws Exception {
        playStreakGame("SPICY", 4600, new int[] { 0, 100, 200, 300 });
    }

    @Test
    void streaksOff() throws Exception {
        playStreakGame("OFF", 4000, new int[] { 0, 0, 0, 0 });
    }

    /**
     * Accuracy mode, so every right answer is 1000. A: g1 ✓, g2 poll, g3 ✓, g4 ✓✓, g5 long
     * answer, g6 ✓ (streak 1,1,2,3,3,4). B: g1 ✗, g3 ✓, g4 half, g6 ✓. C never answers.
     */
    private void playStreakGame(String mode, long totalA, int[] bonusesA) throws Exception {
        Session s = session(GAME + ",\"speed_scoring\":false,\"streak_mode\":\"" + mode + "\"}");
        String a = token(join(s, "a", null, "tiger"));
        String b = token(join(s, "b", null, null));
        token(join(s, "c", null, null));
        MvcResult streamA = stream(s, "a", a);
        MvcResult streamB = stream(s, "b", b);
        start(s);

        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o2\"]}").andExpect(status().isOk());
        reveal(s);
        JsonNode a1 = result(streamA, "g1");
        assertThat(a1.get("result").asText()).isEqualTo("CORRECT");
        assertThat(a1.get("streak_bonus").asInt()).isEqualTo(bonusesA[0]);
        assertThat(result(streamB, "g1").get("result").asText()).isEqualTo("WRONG");

        move(s, 2);
        respond(s, "g2", "a", a, "{\"selected_option_ids\":[\"p1\"]}").andExpect(status().isOk());
        respond(s, "g2", "b", b, "{\"selected_option_ids\":[\"p2\"]}").andExpect(status().isOk());
        JsonNode poll = reveal(s);
        assertThat(poll.get("scored").asBoolean()).isFalse();
        assertThat(poll.get("correct_count").asInt()).isZero();
        assertThat(poll.get("correct_option_ids")).isEmpty();
        assertThat(poll.get("distribution").toString())
                .isEqualTo("[{\"option_id\":\"p1\",\"count\":1},{\"option_id\":\"p2\",\"count\":1}]");
        JsonNode a2 = result(streamA, "g2");
        assertThat(a2.get("result").asText()).isEqualTo("UNSCORED");
        assertThat(a2.get("scored").asBoolean()).isFalse();
        assertThat(a2.get("points").asInt()).isZero();
        assertThat(a2.get("streak").asInt()).isEqualTo(1); // paused, not reset
        assertThat(a2.get("correct_answer_text").isNull()).isTrue();

        move(s, 3);
        respond(s, "g3", "a", a, "{\"text_answer\":\"5\"}").andExpect(status().isOk());
        respond(s, "g3", "b", b, "{\"text_answer\":\"5.0\"}").andExpect(status().isOk());
        reveal(s);
        JsonNode a3 = result(streamA, "g3");
        assertThat(a3.get("streak").asInt()).isEqualTo(2);
        assertThat(a3.get("streak_bonus").asInt()).isEqualTo(bonusesA[1]);
        assertThat(a3.get("points").asInt()).isEqualTo(1000 + bonusesA[1]);
        assertThat(a3.get("correct_answer_text").asText()).isEqualTo("5");

        move(s, 4);
        respond(s, "g4", "a", a, "{\"selected_option_ids\":[\"m1\",\"m2\"]}").andExpect(status().isOk());
        respond(s, "g4", "b", b, "{\"selected_option_ids\":[\"m1\"]}").andExpect(status().isOk());
        JsonNode multi = reveal(s);
        assertThat(multi.get("correct_option_ids").toString()).isEqualTo("[\"m1\",\"m2\"]");
        assertThat(multi.get("correct_count").asInt()).isEqualTo(1);
        assertThat(result(streamA, "g4").get("streak_bonus").asInt()).isEqualTo(bonusesA[2]);
        JsonNode b4 = result(streamB, "g4");
        assertThat(b4.get("result").asText()).isEqualTo("PARTIAL");
        assertThat(b4.get("base_points").asInt()).isEqualTo(500);
        assertThat(b4.get("points").asInt()).isEqualTo(500);
        assertThat(b4.get("streak").asInt()).isZero();

        move(s, 5);
        respond(s, "g5", "a", a, "{\"text_answer\":\"long thoughts\"}").andExpect(status().isOk());
        reveal(s);
        assertThat(result(streamA, "g5").get("result").asText()).isEqualTo("UNSCORED");
        assertThat(result(streamA, "g5").get("streak").asInt()).isEqualTo(3);

        move(s, 6);
        respond(s, "g6", "a", a, "{\"selected_option_ids\":[\"x1\"]}").andExpect(status().isOk());
        respond(s, "g6", "b", b, "{\"selected_option_ids\":[\"x1\"]}").andExpect(status().isOk());
        JsonNode last = reveal(s);
        JsonNode a6 = result(streamA, "g6");
        assertThat(a6.get("streak").asInt()).isEqualTo(4);
        assertThat(a6.get("streak_bonus").asInt()).isEqualTo(bonusesA[3]);
        assertThat(a6.get("base_points").asInt()).isEqualTo(1000);
        assertThat(a6.get("total_score").asLong()).isEqualTo(totalA);
        assertThat(a6.get("rank").asInt()).isEqualTo(1);
        assertThat(result(streamB, "g6").get("streak").asInt()).isEqualTo(1);
        assertThat(last.get("streak_3_plus_count").asInt()).isEqualTo(1);
        assertThat(last.get("top").get(0).get("avatar").asText()).isEqualTo("tiger");

        // GET leaderboard returns the game totals.
        JsonNode board = tree(adminGet(s, "/leaderboard"));
        assertThat(board).hasSize(3);
        JsonNode first = board.get(0);
        assertThat(first.get("username").asText()).isEqualTo("a");
        assertThat(first.get("total_score").asDouble()).isEqualTo((double) totalA);
        assertThat(first.get("best_streak").asInt()).isEqualTo(4);
        assertThat(first.get("scored_questions").asInt()).isEqualTo(4);
        assertThat(first.get("correct_count").asInt()).isEqualTo(4);
        assertThat(first.get("avatar").asText()).isEqualTo("tiger");
        JsonNode second = board.get(1);
        assertThat(second.get("username").asText()).isEqualTo("b");
        assertThat(second.get("total_score").asDouble()).isEqualTo(2500.0);
        assertThat(second.get("best_streak").asInt()).isEqualTo(1);
        assertThat(second.get("correct_count").asInt()).isEqualTo(2);
        assertThat(second.get("wrong_count").asInt()).isEqualTo(2); // one wrong, one partial
        assertThat(second.has("avatar")).isFalse();
        JsonNode third = board.get(2);
        assertThat(third.get("total_score").asDouble()).isZero();
        assertThat(third.get("unanswered_count").asInt()).isEqualTo(4);

        String csv = adminGet(s, "/leaderboard/csv");
        assertThat(csv).startsWith(
                "Rank,Username,Score,Total Time (ms),Correct,Wrong,Unanswered,Total MCQ Questions,Best Streak,Scored Questions\n");
        assertThat(csv).contains("\"a\"," + (double) totalA + ",");
    }

    @Test
    void tiesGoToTheFasterCorrectAnswersThenShareTheRank() {
        List<GameShowScoring.Question> asked = List.of(new GameShowScoring.Question("q", true, Map.of(
                "amit", new GameShowScoring.Answer(1, 1200),
                "bela", new GameShowScoring.Answer(1, 1200),
                "dev", new GameShowScoring.Answer(1, 800))));
        GameShowScoring.Board board = GameShowScoring.compute(asked, List.of("amit", "bela", "cara", "dev"), 20,
                false, "SMALL");
        assertThat(board.ranked()).extracting(GameShowScoring.Player::getUsername)
                .containsExactly("dev", "amit", "bela", "cara");
        assertThat(board.ranked()).extracting(GameShowScoring.Player::getRank).containsExactly(1, 2, 2, 4);

        GameShowScoring.Board even = GameShowScoring.compute(List.of(new GameShowScoring.Question("q", true,
                Map.of("amit", new GameShowScoring.Answer(1, 900), "bela", new GameShowScoring.Answer(1, 900)))),
                List.of("amit", "bela", "cara"), 20, true, "SMALL");
        assertThat(even.ranked()).extracting(GameShowScoring.Player::getRank).containsExactly(1, 1, 3);
    }

    @Test
    void aQuestionSkippedBeforeAnyoneAnsweredDoesNotBreakStreaks() throws Exception {
        Session s = session(GAME + ",\"speed_scoring\":false}");
        String a = token(join(s, "a", null, null));
        start(s);
        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        reveal(s);
        move(s, 3); // opened, nobody answers, presenter moves on
        move(s, 6);
        respond(s, "g6", "a", a, "{\"selected_option_ids\":[\"x1\"]}").andExpect(status().isOk());
        JsonNode top = reveal(s).get("top").get(0);
        assertThat(top.get("streak").asInt()).isEqualTo(2);
        assertThat(top.get("score").asLong()).isEqualTo(2050);
        assertThat(tree(adminGet(s, "/leaderboard")).get(0).get("scored_questions").asInt()).isEqualTo(2);
    }

    // ---- 1.6 / 1.7 / 1.8 results, reconnect, podium ----

    @Test
    void phonesGetNoRightOrWrongWhenTheHostHidesResults() throws Exception {
        Session s = session(GAME + ",\"phone_show_result\":false}");
        assertThat(s.created.get("phone_show_result").asBoolean()).isFalse();
        String a = token(join(s, "asha@example.com", null, null));
        String b = token(join(s, "bina@example.com", null, null));
        String c = token(join(s, "chetan", null, null));
        MvcResult streamA = stream(s, "asha@example.com", a);
        MvcResult streamB = stream(s, "bina@example.com", b);
        MvcResult streamC = stream(s, "chetan", c);
        start(s);
        move(s, 1);
        respond(s, "g1", "asha@example.com", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        respond(s, "g1", "bina@example.com", b, "{\"selected_option_ids\":[\"o2\"]}").andExpect(status().isOk());
        JsonNode presenter = reveal(s);
        // The big screen still has the full reveal
        assertThat(presenter.get("correct_option_ids").toString()).isEqualTo("[\"o1\"]");
        assertThat(presenter.get("correct_count").asInt()).isEqualTo(1);

        for (MvcResult stream : List.of(streamA, streamB)) {
            JsonNode mine = result(stream, "g1");
            assertThat(mine.get("results_hidden").asBoolean()).isTrue();
            assertThat(mine.get("result").asText()).isEqualTo("ANSWERED");
            assertThat(mine.get("correct_option_ids").size()).isZero();
            assertThat(mine.get("points").asInt()).isZero();
            assertThat(mine.get("total_score").isNull()).isTrue();
            assertThat(mine.get("rank").isNull()).isTrue();
        }
        assertThat(result(streamC, "g1").get("result").asText()).isEqualTo("NO_ANSWER");

        // An unscored (typed) question: an answer still comes back as saved
        move(s, 5);
        respond(s, "g5", "asha@example.com", a, "{\"text_answer\":\"long thoughts\"}").andExpect(status().isOk());
        reveal(s);
        assertThat(result(streamA, "g5").get("result").asText()).isEqualTo("ANSWERED");
        assertThat(result(streamB, "g5").get("result").asText()).isEqualTo("UNSCORED");
        // Default stays on: phones see their result
        assertThat(session(GAME + "}").created.get("phone_show_result").asBoolean()).isTrue();
    }

    @Test
    void revealSendsEachLearnerTheirResultAndThePodiumFinishesTheGame() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "asha@example.com", null, "peacock.sun"));
        String b = token(join(s, "bina@example.com", null, null));
        String c = token(join(s, "chetan", null, null));
        MvcResult streamA = stream(s, "asha@example.com", a);
        MvcResult streamB = stream(s, "bina@example.com", b);
        MvcResult streamC = stream(s, "chetan", c);
        start(s);

        // g1: asha right at 0.4 s (1000), bina wrong, chetan right at 10.25 s (750)
        move(s, 1);
        respond(s, "g1", "asha@example.com", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        respond(s, "g1", "bina@example.com", b, "{\"selected_option_ids\":[\"o2\"]}").andExpect(status().isOk());
        respond(s, "g1", "chetan", c, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        setTime(s, "g1", "asha@example.com", 400);
        setTime(s, "g1", "chetan", 10_250);
        JsonNode r1 = reveal(s);
        assertThat(r1.get("slide_id").asText()).isEqualTo("g1");
        assertThat(r1.get("question_number").asInt()).isEqualTo(1);
        assertThat(r1.get("total_questions").asInt()).isEqualTo(7);
        assertThat(r1.get("scored").asBoolean()).isTrue();
        assertThat(r1.get("correct_option_ids").toString()).isEqualTo("[\"o1\"]");
        assertThat(r1.get("distribution").toString()).isEqualTo("[{\"option_id\":\"o1\",\"count\":2},"
                + "{\"option_id\":\"o2\",\"count\":1},{\"option_id\":\"o3\",\"count\":0}]");
        assertThat(r1.get("answered_count").asInt()).isEqualTo(3);
        assertThat(r1.get("correct_count").asInt()).isEqualTo(2);
        assertThat(r1.get("total_players").asInt()).isEqualTo(3);
        assertThat(r1.get("fastest_correct").toString())
                .isEqualTo("{\"name\":\"asha@example.com\",\"avatar\":\"peacock.sun\",\"time_ms\":400}");
        assertThat(r1.get("top").get(0).toString()).isEqualTo("{\"rank\":1,\"name\":\"asha@example.com\","
                + "\"avatar\":\"peacock.sun\",\"score\":1000,\"points\":1000,\"rank_change\":0,\"streak\":1,"
                + "\"time_ms\":400,\"result\":\"CORRECT\"}");
        assertThat(r1.get("top").get(1).get("points").asInt()).isEqualTo(750);
        assertThat(r1.get("top").get(1).get("time_ms").asLong()).isEqualTo(10_250);
        // A wrong answer still shows how fast it came in
        JsonNode wrongRow = r1.get("top").get(2);
        assertThat(wrongRow.get("name").asText()).isEqualTo("bina@example.com");
        assertThat(wrongRow.get("result").asText()).isEqualTo("WRONG");
        assertThat(wrongRow.get("time_ms").isNumber()).isTrue();
        assertThat(r1.get("biggest_climb").isNull()).isTrue(); // first question: no change yet
        assertThat(r1.get("streak_3_plus_count").asInt()).isZero();
        assertThat(result(streamC, "g1").get("rank_change").asInt()).isZero();
        assertThat(live(s).getGamePhase()).isEqualTo("REVEALED");

        // g3 (g2 never opened): bina right at 0 s, asha wrong, chetan right at 0.4 s with a 2-streak
        move(s, 3);
        respond(s, "g3", "bina@example.com", b, "{\"text_answer\":\"5\"}").andExpect(status().isOk());
        respond(s, "g3", "asha@example.com", a, "{\"text_answer\":\"4\"}").andExpect(status().isOk());
        respond(s, "g3", "chetan", c, "{\"text_answer\":\"5\"}").andExpect(status().isOk());
        setTime(s, "g3", "bina@example.com", 0);
        setTime(s, "g3", "chetan", 400);
        presenterPost(s, "/game/close", "{}").andExpect(status().isOk());
        JsonNode r3 = reveal(s);
        assertThat(r3.get("question_number").asInt()).isEqualTo(3);
        assertThat(r3.get("distribution")).isEmpty();
        assertThat(r3.get("biggest_climb").toString())
                .isEqualTo("{\"name\":\"chetan\",\"avatar\":null,\"places\":1}");
        // Idempotent: the cached payload again.
        assertThat(reveal(s)).isEqualTo(r3);

        // chetan 1800 (1st), bina 1000 with 0 s on right answers (2nd), asha 1000 with 0.4 s (3rd)
        JsonNode resA = result(streamA, "g3");
        assertThat(resA.get("result").asText()).isEqualTo("WRONG");
        assertThat(resA.get("points").asInt()).isZero();
        assertThat(resA.get("streak").asInt()).isZero();
        assertThat(resA.get("total_score").asLong()).isEqualTo(1000);
        assertThat(resA.get("rank").asInt()).isEqualTo(3);
        assertThat(resA.get("rank_change").asInt()).isEqualTo(-2);
        assertThat(resA.get("total_players").asInt()).isEqualTo(3);
        assertThat(resA.get("ahead").toString()).isEqualTo("{\"name\":\"bina\",\"gap\":0}");
        assertThat(resA.get("behind").isNull()).isTrue();
        assertThat(resA.get("correct_answer_text").asText()).isEqualTo("5");
        assertThat(resA.get("correct_option_ids")).isEmpty();
        assertThat(resA.get("question_number").asInt()).isEqualTo(3);
        assertThat(resA.get("scored").asBoolean()).isTrue();

        JsonNode resB = result(streamB, "g3");
        assertThat(resB.get("result").asText()).isEqualTo("CORRECT");
        assertThat(resB.get("points").asInt()).isEqualTo(1000);
        assertThat(resB.get("rank").asInt()).isEqualTo(2);
        assertThat(resB.get("rank_change").asInt()).isEqualTo(1);
        assertThat(resB.get("ahead").toString()).isEqualTo("{\"name\":\"chetan\",\"gap\":800}");
        assertThat(resB.get("behind").toString()).isEqualTo("{\"name\":\"asha\",\"gap\":0}");

        JsonNode resC = result(streamC, "g3");
        assertThat(resC.get("base_points").asInt()).isEqualTo(1000);
        assertThat(resC.get("streak_bonus").asInt()).isEqualTo(50);
        assertThat(resC.get("points").asInt()).isEqualTo(1050);
        assertThat(resC.get("streak").asInt()).isEqualTo(2);
        assertThat(resC.get("total_score").asLong()).isEqualTo(1800);
        assertThat(resC.get("rank").asInt()).isEqualTo(1);
        assertThat(resC.get("ahead").isNull()).isTrue();
        assertThat(resC.get("behind").toString()).isEqualTo("{\"name\":\"bina\",\"gap\":800}");

        // Reconnect while REVEALED: the cached result comes again, right after the slide.
        MvcResult reconnect = stream(s, "asha@example.com", a);
        JsonNode resent = events(reconnect, "game_event").get(0);
        assertThat(resent).isEqualTo(resA);

        // Podium
        JsonNode podium = tree(presenterPost(s, "/game/podium", "{}").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
        assertThat(podium.get("players").asInt()).isEqualTo(3);
        assertThat(podium.get("questions").asInt()).isEqualTo(2);
        assertThat(podium.get("average_accuracy").asInt()).isEqualTo(67);
        assertThat(podium.get("entries").get(0).toString()).isEqualTo("{\"rank\":1,\"name\":\"chetan\","
                + "\"avatar\":null,\"score\":1800,\"correct_count\":2,\"scored_questions\":2,\"accuracy\":100,"
                + "\"best_streak\":2}");
        assertThat(podium.get("entries").get(2).get("name").asText()).isEqualTo("asha@example.com");
        assertThat(podium.get("entries").get(2).get("avatar").asText()).isEqualTo("peacock.sun");
        JsonNode finalA = await(reconnect, "game_event", e -> "GAME_FINAL".equals(e.path("type").asText()));
        assertThat(finalA.toString()).isEqualTo("{\"type\":\"GAME_FINAL\",\"slide_id\":\"g3\",\"ranks_shared\":true,\"rank\":3,\"total_players\":3,"
                + "\"score\":1000,\"correct_count\":1,\"scored_questions\":2,\"accuracy\":50,\"best_streak\":1,"
                + "\"medal\":\"BRONZE\"}");
        assertThat(await(streamC, "game_event", e -> "GAME_FINAL".equals(e.path("type").asText()))
                .get("medal").asText()).isEqualTo("GOLD");
        assertThat(await(streamB, "game_event", e -> "GAME_FINAL".equals(e.path("type").asText()))
                .get("medal").asText()).isEqualTo("SILVER");
        assertThat(live(s).getGamePhase()).isEqualTo("PODIUM");
        assertThat(tree(presenterPost(s, "/game/podium", "{}").andReturn().getResponse().getContentAsString()))
                .isEqualTo(podium);
        expectError(respond(s, "g3", "chetan", c, "{\"text_answer\":\"5\"}"), "Time's up for this question.");
        // Reconnect at the podium: the final card again.
        assertThat(events(stream(s, "chetan", c), "game_event").get(0).get("type").asText()).isEqualTo("GAME_FINAL");

        // After the end, the learner leaderboard has the game totals with emails masked.
        finish(s);
        JsonNode learnerBoard = tree(mvc.perform(get(LEARNER + "/" + s.id + "/leaderboard"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(learnerBoard.get(0).get("username").asText()).isEqualTo("chetan");
        assertThat(learnerBoard.get(0).get("total_score").asDouble()).isEqualTo(1800.0);
        assertThat(learnerBoard.get(0).get("best_streak").asInt()).isEqualTo(2);
        assertThat(learnerBoard.get(2).get("username").asText()).isEqualTo("asha");
        assertThat(learnerBoard.get(2).get("avatar").asText()).isEqualTo("peacock.sun");
    }

    @Test
    void revisitingAQuestionReopensIt() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "a", null, null));
        String b = token(join(s, "b", null, null));
        start(s);
        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        reveal(s);
        move(s, 2);
        move(s, 1);
        assertThat(live(s).getGamePhase()).isEqualTo("OPEN");
        respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        assertThat(reveal(s).get("correct_count").asInt()).isEqualTo(2);
    }

    @Test
    void aRepeatedMoveToTheSameQuestionDoesNotReopenItsRevealedAnswer() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "a", null, null));
        String b = token(join(s, "b", null, null));
        start(s);
        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        reveal(s);
        move(s, 1); // double click / clicker repeat / resume
        assertThat(live(s).getGamePhase()).isEqualTo("REVEALED");
        assertThat(respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o1\"]}").andReturn().getResponse()
                .getStatus()).isNotEqualTo(200);
    }

    @Test
    void avatarChangesNeedTheParticipantToken() throws Exception {
        Session s = session("{}");
        String a = token(join(s, "a", null, "tiger"));
        expectError(avatar(s, "a", null, "owl"), "You are not part of this session. Please join again.");
        expectError(upload(s, "a", "", "data:image/png;base64,AAAA"),
                "You are not part of this session. Please join again.");
        assertThat(participant(s, "a").getAvatar()).isEqualTo("tiger");
        avatar(s, "a", a, "owl").andExpect(status().isOk());
        assertThat(participant(s, "a").getAvatar()).isEqualTo("owl");
    }

    @Test
    void doNotShowTheLeaderboardHidesRanksAndNamesFromPhones() throws Exception {
        Session s = session(GAME + ",\"show_results_at_last_slide\":false}");
        String a = token(join(s, "a", null, null));
        String b = token(join(s, "b", null, null));
        MvcResult streamA = stream(s, "a", a);
        start(s);
        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        reveal(s);
        JsonNode mine = result(streamA, "g1");
        assertThat(mine.get("result").asText()).isEqualTo("CORRECT");
        assertThat(mine.get("points").asInt()).isPositive();
        assertThat(mine.get("total_score").asInt()).isPositive();
        assertThat(mine.get("ranks_shared").asBoolean()).isFalse();
        for (String hidden : List.of("rank", "rank_change", "total_players", "ahead", "behind")) {
            assertThat(mine.get(hidden).isNull()).as(hidden).isTrue();
        }
        JsonNode podium = tree(presenterPost(s, "/game/podium", "{}").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
        assertThat(podium.get("ranks_shared").asBoolean()).isFalse();
        JsonNode fin = await(streamA, "game_event", e -> "GAME_FINAL".equals(e.path("type").asText()));
        assertThat(fin.get("score").asInt()).isPositive();
        assertThat(fin.get("rank").isNull()).isTrue();
        assertThat(fin.get("medal").isNull()).isTrue();
        assertThat(fin.get("total_players").isNull()).isTrue();
    }

    // ---- 1.9 answered counter ----

    @Test
    void presenterGetsTheAnsweredCount() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "a", null, null));
        token(join(s, "b", null, null));
        start(s);
        move(s, 1);
        MvcResult presenter = mvc.perform(get(ADMIN + "/" + s.id).header(KEY_HEADER, s.key))
                .andExpect(request().asyncStarted()).andReturn();
        JsonNode initial = events(presenter, "game_answer_count").get(0);
        assertThat(initial.toString()).isEqualTo("{\"slide_id\":\"g1\",\"answered\":0,\"players\":2}");
        JsonNode state = events(presenter, "session_state_presenter").get(0);
        assertThat(state.get("game_phase").asText()).isEqualTo("OPEN");

        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        JsonNode after = await(presenter, "game_answer_count", e -> e.path("answered").asInt() == 1);
        assertThat(after.get("players").asInt()).isEqualTo(2);
    }

    @Test
    void theAnsweredCountLeavesOutPlayersWhoLeft() throws Exception {
        Session s = session(GAME + "}");
        String a = token(join(s, "a", null, null));
        String b = token(join(s, "b", null, null));
        token(join(s, "c", null, null));
        start(s);
        move(s, 1);
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o2\"]}").andExpect(status().isOk());
        participant(s, "a").setStatus("INACTIVE"); // answered, then left (heartbeat timed out)
        MvcResult presenter = mvc.perform(get(ADMIN + "/" + s.id).header(KEY_HEADER, s.key))
                .andExpect(request().asyncStarted()).andReturn();
        // b answered of b and c: "everyone answered" must not fire yet, and never 2 of 2 / 3 of 2.
        assertThat(events(presenter, "game_answer_count").get(0).toString())
                .isEqualTo("{\"slide_id\":\"g1\",\"answered\":1,\"players\":2}");
        // The answer still counts for scoring.
        assertThat(reveal(s).get("answered_count").asInt()).isEqualTo(2);
    }

    // ---- 1.10 avatars ----

    @Test
    void builtInAvatarsAtJoinAndChangeAnyTime() throws Exception {
        Session s = session("{}"); // CLASSIC: avatars work in any mode
        String a = token(join(s, "a", null, "tiger.sky"));
        token(join(s, "b", null, "Tiger!"));
        token(join(s, "c", null, "img_abcdefghijkl")); // photo ids are server-made only
        assertThat(participant(s, "a").getAvatar()).isEqualTo("tiger.sky");
        assertThat(participant(s, "b").getAvatar()).isNull();
        assertThat(participant(s, "c").getAvatar()).isNull();

        join(s, "a", a, null).andExpect(status().isOk());
        assertThat(participant(s, "a").getAvatar()).isEqualTo("tiger.sky"); // kept
        join(s, "a", a, "owl").andExpect(status().isOk());
        assertThat(participant(s, "a").getAvatar()).isEqualTo("owl");

        JsonNode changed = tree(avatar(s, "a", a, "peacock").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        assertThat(changed.toString()).isEqualTo("{\"avatar\":\"peacock\"}");
        expectError(avatar(s, "a", "wrong", "kite"), NOT_JOINED);
        expectError(avatar(s, "a", a, "img_abcdefghijkl"), "Choose one of the avatars.");
        expectError(avatar(s, "a", a, "Bad Id"), "Choose one of the avatars.");
        expectError(avatar(s, "a", a, "tiger.verylongbackground"), "Choose one of the avatars.");

        MvcResult presenter = mvc.perform(get(ADMIN + "/" + s.id).header(KEY_HEADER, s.key))
                .andExpect(request().asyncStarted()).andReturn();
        JsonNode participants = events(presenter, "participants").get(0);
        assertThat(participants.get(0).get("avatar").asText()).isEqualTo("peacock");
        assertThat(participants.get(1).has("avatar")).isFalse();
        // CLASSIC presenter stream has no game events.
        assertThat(events(presenter, "game_answer_count")).isEmpty();
    }

    @Test
    void photoAvatarsAreCheckedKeptInMemoryAndServed() throws Exception {
        Session s = session("{}");
        String a = token(join(s, "a", null, null));
        byte[] png = image(new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A }, 100);

        String first = uploaded(upload(s, "a", a, dataUrl("image/png", png)));
        assertThat(first).matches("^img_[a-z0-9]{12}$");
        assertThat(participant(s, "a").getAvatar()).isEqualTo(first);
        MvcResult served = mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + first))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Cache-Control", "private, max-age=3600"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();
        assertThat(served.getResponse().getContentAsByteArray()).isEqualTo(png);

        // A new upload gets a new id and frees the old photo.
        byte[] jpeg = image(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF }, 60);
        String second = uploaded(upload(s, "a", a, dataUrl("image/jpeg", jpeg)));
        assertThat(second).isNotEqualTo(first);
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + first)).andExpect(status().isNotFound());
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + second)).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"));

        // Picking a built-in avatar deletes the photo.
        avatar(s, "a", a, "kite").andExpect(status().isOk());
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + second)).andExpect(status().isNotFound());
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/kite")).andExpect(status().isNotFound());
        mvc.perform(get(LEARNER + "/nope/avatar-image/" + second)).andExpect(status().isNotFound());

        // Only real WebP / JPEG / PNG, at most 48 KB.
        byte[] gif = image("GIF89a".getBytes(StandardCharsets.US_ASCII), 20);
        expectError(upload(s, "a", a, dataUrl("image/png", gif)), GameShowSettings.PHOTO_TYPE);
        expectError(upload(s, "a", a, dataUrl("image/gif", png)), GameShowSettings.PHOTO_TYPE);
        expectError(upload(s, "a", a, "data:image/png;base64,***"), GameShowSettings.PHOTO_TYPE);
        expectError(upload(s, "a", a, "https://example.com/me.png"), GameShowSettings.PHOTO_TYPE);
        byte[] tooBig = image(new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A }, 48 * 1024 + 1);
        expectError(upload(s, "a", a, dataUrl("image/png", tooBig)), GameShowSettings.PHOTO_TOO_BIG);
        expectError(upload(s, "a", "wrong", dataUrl("image/png", png)), NOT_JOINED);
        byte[] webp = image(new byte[] { 'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P' }, 48 * 1024);
        String third = uploaded(upload(s, "a", a, dataUrl("image/webp", webp)));
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + third)).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/webp"));

        // 10 uploads per participant per session (3 so far).
        for (int i = 0; i < 7; i++) {
            upload(s, "a", a, dataUrl("image/png", png)).andExpect(status().isOk());
        }
        expectError(upload(s, "a", a, dataUrl("image/png", png)), GameShowSettings.PHOTO_LIMIT);

        Session off = session("{\"allow_custom_avatars\":false}");
        String o = token(join(off, "o", null, null));
        expectError(upload(off, "o", o, dataUrl("image/png", png)), "Photo avatars are turned off for this session.");
    }

    @Test
    void photoBytesPerSessionAreCapped() {
        AvatarImageStore store = new AvatarImageStore();
        AvatarImageStore.Image photo = new AvatarImageStore.Image(new byte[48 * 1024], "image/png");
        int fits = (int) (GameShowSettings.MAX_SESSION_AVATAR_IMAGE_BYTES / (48 * 1024));
        for (int i = 0; i < fits; i++) {
            store.add("learner" + i, null, photo);
        }
        assertThatThrownBy(() -> store.add("one-more", null, photo)).isInstanceOf(VacademyException.class)
                .hasMessage(GameShowSettings.PHOTO_STORE_FULL);
        // Replacing your own photo frees its bytes first, so it still fits.
        String mine = store.add("replacer", null, new AvatarImageStore.Image(new byte[10], "image/png"));
        store.add("replacer", mine, new AvatarImageStore.Image(new byte[20], "image/png"));
        assertThat(store.get(mine)).isNull();
    }

    @Test
    void photosThatDeclareAHugeCanvasAreRefused() throws Exception {
        assertThat(AvatarImageStore.parseDataUrl(dataUrl("image/png", encoded("png", 128, 128))).contentType())
                .isEqualTo("image/png");
        assertThat(AvatarImageStore.parseDataUrl(dataUrl("image/jpeg", encoded("jpg", 128, 128))).contentType())
                .isEqualTo("image/jpeg");
        // A few KB each, but far too many pixels for the presenter's screen.
        assertThatThrownBy(() -> AvatarImageStore.parseDataUrl(dataUrl("image/png", encoded("png", 4000, 8))))
                .hasMessage(GameShowSettings.PHOTO_TOO_BIG);
        assertThatThrownBy(() -> AvatarImageStore.parseDataUrl(dataUrl("image/jpeg", encoded("jpg", 8, 3000))))
                .hasMessage(GameShowSettings.PHOTO_TOO_BIG);
        // Lossless WebP header declaring 16383 x 16383, and an extended (VP8X) 5000 x 5000 canvas.
        byte[] vp8l = image(new byte[] { 'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', 'L', 5, 0,
                0, 0, 0x2F, (byte) 0xFE, (byte) 0xFF, (byte) 0xFF, 0x0F, 0 }, 64);
        assertThatThrownBy(() -> AvatarImageStore.parseDataUrl(dataUrl("image/webp", vp8l)))
                .hasMessage(GameShowSettings.PHOTO_TOO_BIG);
        byte[] vp8x = new byte[64];
        System.arraycopy(new byte[] { 'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', 'X', 10, 0,
                0, 0, 0, 0, 0, 0, (byte) 0x87, 0x13, 0, (byte) 0x87, 0x13, 0 }, 0, vp8x, 0, 30);
        assertThatThrownBy(() -> AvatarImageStore.parseDataUrl(dataUrl("image/webp", vp8x)))
                .hasMessage(GameShowSettings.PHOTO_TOO_BIG);
        vp8x[24] = 127; // 128 x 5000
        vp8x[25] = 0;
        assertThatThrownBy(() -> AvatarImageStore.parseDataUrl(dataUrl("image/webp", vp8x)))
                .hasMessage(GameShowSettings.PHOTO_TOO_BIG);
        vp8x[27] = 127; // 128 x 128
        vp8x[28] = 0;
        assertThat(AvatarImageStore.parseDataUrl(dataUrl("image/webp", vp8x)).contentType()).isEqualTo("image/webp");
    }

    private static byte[] encoded(String format, int width, int height) throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(width, height,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        assertThat(javax.imageio.ImageIO.write(img, format, out)).isTrue();
        return out.toByteArray();
    }

    @Test
    void presenterCanResetAnAvatar() throws Exception {
        Session s = session("{}");
        String a = token(join(s, "asha", null, null));
        byte[] png = image(new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A }, 50);
        String photo = uploaded(upload(s, "asha", a, dataUrl("image/png", png)));
        MvcResult stream = stream(s, "asha", a);

        mvc.perform(post(ADMIN + "/" + s.id + "/avatar-reset").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"asha\"}")).andExpect(status().isForbidden());
        JsonNode reset = tree(presenterPost(s, "/avatar-reset", "{\"username\":\" ASHA \"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(reset.get("username").asText()).isEqualTo("asha");
        String avatar = reset.get("avatar").asText();
        assertThat(GameShowSettings.RESET_AVATARS).contains(avatar);
        assertThat(participant(s, "asha").getAvatar()).isEqualTo(avatar);
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + photo)).andExpect(status().isNotFound());
        JsonNode event = await(stream, "game_event", e -> "AVATAR_RESET".equals(e.path("type").asText()));
        assertThat(event.get("avatar").asText()).isEqualTo(avatar);

        expectError(presenterPost(s, "/avatar-reset", "{\"username\":\"nobody\"}"),
                "That learner is not in this session.");
    }

    @Test
    void rejoinWithAPresetNeverReplacesAnUploadedPhoto() throws Exception {
        Session s = session("{}");
        String a = token(join(s, "a", null, "tiger"));
        byte[] png = image(new byte[] { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A }, 80);
        String photo = uploaded(upload(s, "a", a, dataUrl("image/png", png)));

        // A new phone (no token) sends its form's random preset: the photo stays and comes back.
        JsonNode rejoined = tree(join(s, "a", null, "owl").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        assertThat(rejoined.get("avatar").asText()).isEqualTo(photo);
        assertThat(participant(s, "a").getAvatar()).isEqualTo(photo);
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + photo)).andExpect(status().isOk());
        // The same phone with its token: still kept.
        String token = rejoined.get("participant_token").asText();
        join(s, "a", token, "kite").andExpect(status().isOk());
        assertThat(participant(s, "a").getAvatar()).isEqualTo(photo);

        // /avatar still replaces it (and frees the photo); after that a preset replaces a preset again.
        avatar(s, "a", token, "panda").andExpect(status().isOk());
        mvc.perform(get(LEARNER + "/" + s.id + "/avatar-image/" + photo)).andExpect(status().isNotFound());
        join(s, "a", token, "lion").andExpect(status().isOk());
        assertThat(participant(s, "a").getAvatar()).isEqualTo("lion");
    }

    // ---- leaderboard after the sweep, slides added mid-game ----

    @Test
    void aSweptGameShowKeepsItsGameLeaderboardAndClassicDoesNot() throws Exception {
        Session s = session(GAME + ",\"speed_scoring\":false}");
        String a = token(join(s, "asha@example.com", null, "tiger"));
        String b = token(join(s, "b", null, null));
        start(s);
        move(s, 1);
        respond(s, "g1", "asha@example.com", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        respond(s, "g1", "b", b, "{\"selected_option_ids\":[\"o2\"]}").andExpect(status().isOk());
        reveal(s);
        presenterPost(s, "/game/podium", "{}").andExpect(status().isOk());
        finish(s);
        String board = adminGet(s, "/leaderboard");
        String csv = adminGet(s, "/leaderboard/csv");
        String learnerBoard = mvc.perform(get(LEARNER + "/" + s.id + "/leaderboard")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(tree(board).get(0).get("total_score").asDouble()).isEqualTo(1000.0);

        Session classic = session("{}");
        String c = token(join(classic, "c", null, null));
        start(classic);
        move(classic, 1);
        respond(classic, "g1", "c", c, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        finish(classic);

        service.cleanupExpiredSessions();
        assertThat(live(s)).isNull();
        assertThat(live(classic)).isNull();

        // The same game numbers as before the sweep (the DB only knows Classic scoring).
        assertThat(adminGet(s, "/leaderboard")).isEqualTo(board);
        assertThat(adminGet(s, "/leaderboard/csv")).isEqualTo(csv);
        assertThat(mvc.perform(get(LEARNER + "/" + s.id + "/leaderboard")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString()).isEqualTo(learnerBoard);
        // Classic is never kept: it reads the DB as before (empty in this fake).
        assertThat(tree(adminGet(classic, "/leaderboard"))).isEmpty();
        assertThat(((FinishedGameBoards) ReflectionTestUtils.getField(service, "finishedGameBoards")).size())
                .isEqualTo(1);
    }

    @Test
    void finishedGameBoardsExpireAndDropTheOldestPastTheCap() {
        assertThat(FinishedGameBoards.TTL_MS).isEqualTo(48L * 60 * 60 * 1000);
        assertThat(FinishedGameBoards.MAX_SESSIONS).isEqualTo(500);
        FinishedGameBoards boards = new FinishedGameBoards(1000, 2);
        List<LeaderboardEntryDto> rows = List.of(new LeaderboardEntryDto());
        boards.put("s1", rows, true, 0);
        boards.put("s2", rows, true, 10);
        boards.put("s3", rows, false, 20);
        assertThat(boards.get("s1", 30)).isNull(); // oldest dropped at the cap
        assertThat(boards.get("s2", 30).entries()).hasSize(1);
        assertThat(boards.get("s3", 30).showResultsAtLastSlide()).isFalse();
        assertThat(boards.get("s2", 1010)).isNull(); // expired
        boards.expire(1015);
        assertThat(boards.size()).isEqualTo(1);
        boards.expire(1020);
        assertThat(boards.size()).isZero();
    }

    @Test
    void aSlideAddedBeforeTheCurrentQuestionKeepsThatQuestionOnScreen() throws Exception {
        Session game = session(GAME + "}");
        String a = token(join(game, "a", null, null));
        String b = token(join(game, "b", null, null));
        Session classic = session("{}");
        for (Session s : List.of(game, classic)) {
            start(s);
            move(s, 1);
        }
        respond(game, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());

        // The deck now has a poll right after the intro, before g1.
        String withNew = DECK.replace("{\"id\":\"intro\",\"source\":\"excalidraw\"},",
                "{\"id\":\"intro\",\"source\":\"excalidraw\"},{\"id\":\"new1\",\"source\":\"question\","
                        + "\"added_question\":{\"id\":\"qn\",\"question_type\":\"MCQS\","
                        + "\"options\":[{\"id\":\"n1\",\"text\":{\"content\":\"Y\"}}]}},");
        assertThat(withNew).contains("new1");
        PresentationCrudManager presentations = (PresentationCrudManager) ReflectionTestUtils.getField(service,
                "presentationCrudManager");
        when(presentations.getPresentation(anyString())).thenAnswer(
                inv -> ResponseEntity.ok(AnswerKeySanitizer.MAPPER.readValue(withNew, AddPresentationDto.class)));
        for (Session s : List.of(game, classic)) {
            mvc.perform(post(ADMIN + "/add-slide-in-session").param("sessionId", s.id).param("afterSlideOrder", "0")
                    .header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON).content("{\"source\":\"question\"}"))
                    .andExpect(status().isOk());
        }

        // Game Show: still g1, still open, now at index 2; the new poll was never opened.
        assertThat(live(game).getCurrentSlideIndex()).isEqualTo(2);
        assertThat(live(game).getGamePhase()).isEqualTo("OPEN");
        respond(game, "g1", "b", b, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        JsonNode revealed = reveal(game);
        assertThat(revealed.get("slide_id").asText()).isEqualTo("g1");
        assertThat(revealed.get("correct_count").asInt()).isEqualTo(2);
        assertThat(revealed.get("question_number").asInt()).isEqualTo(2);
        assertThat(revealed.get("total_questions").asInt()).isEqualTo(8);
        // Phones re-fetch on update_slides and land on the same slide.
        assertThat(tree(mvc.perform(get(LEARNER + "/get-updated-details/" + game.id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("current_slide_index").asInt()).isEqualTo(2);
        // Moving to the next slide goes on from g1.
        move(game, 3);
        assertThat(live(game).getSlides().getAddedSlides().get(3).getId()).isEqualTo("g2");

        // Classic: exactly as before (the index stays where it was).
        assertThat(live(classic).getCurrentSlideIndex()).isEqualTo(1);
    }

    // ---- CLASSIC unchanged ----

    @Test
    void classicSessionsKeepTheirSlideEventsScoresAndLeaderboard() throws Exception {
        Session s = session("{}");
        String a = token(join(s, "a", null, "tiger"));
        MvcResult stream = stream(s, "a", a);
        start(s);
        JsonNode moved = tree(move(s, 1));
        assertThat(moved.get("game_phase").isNull()).isTrue();
        assertThat(moved.get("answer_open_at").isNull()).isTrue();
        JsonNode slide = await(stream, "session_event_learner", e -> e.path("currentSlideIndex").asInt(-1) == 1);
        assertThat(fieldNames(slide)).containsExactlyInAnyOrder("type", "currentSlideIndex", "totalSlides",
                "slideStartTimestamp", "defaultSecondsForQuestion", "seq", "serverTime");
        respond(s, "g1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());

        JsonNode board = tree(adminGet(s, "/leaderboard"));
        assertThat(fieldNames(board.get(0))).containsExactlyInAnyOrder("rank", "username", "total_score",
                "total_time_millis", "correct_count", "wrong_count", "unanswered_count", "total_mcq_questions");
        assertThat(board.get(0).get("total_score").asDouble()).isEqualTo(10.0);
        assertThat(board.get(0).get("total_mcq_questions").asInt()).isEqualTo(3); // g1, g4, g6; the poll is not graded
        assertThat(adminGet(s, "/leaderboard/csv"))
                .startsWith("Rank,Username,Score,Total Time (ms),Correct,Wrong,Unanswered,Total MCQ Questions\n");
        assertThat(events(stream, "game_event")).isEmpty();
    }

    // ---- helpers ----

    private record Session(String id, String key, String inviteCode, JsonNode created) {
    }

    private Session session(String options) throws Exception {
        ObjectNode base = (ObjectNode) tree(options);
        base.put("source", "PRESENTATION").put("source_id", "deck-1");
        JsonNode created = tree(mvc.perform(post(ADMIN + "/v2/create").contentType(MediaType.APPLICATION_JSON)
                .content(base.toString())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode session = created.get("session");
        return new Session(session.get("session_id").asText(), created.get("presenter_key").asText(),
                session.get("invite_code").asText(), session);
    }

    private LiveSessionDto live(Session s) {
        return (LiveSessionDto) ((Map<?, ?>) ReflectionTestUtils.getField(service, "sessions")).get(s.id);
    }

    private vacademy.io.community_service.feature.session.dto.admin.ParticipantDto participant(Session s,
            String name) {
        return live(s).getParticipants().stream().filter(p -> p.getUsername().equals(name)).findFirst()
                .orElseThrow();
    }

    /** Answers open now (skips the get-ready countdown). */
    private void openAnswersNow(Session s) {
        LiveSessionDto session = live(s);
        synchronized (session) {
            long now = System.currentTimeMillis() - 1;
            session.setAnswerOpenAt(now);
            session.setSlideStartTimestamp(now);
        }
    }

    /** Sets the server-measured response time of a learner's answers to a slide. */
    private void setTime(Session s, String slideId, String username, long ms) {
        List<ParticipantResponseDto> list = live(s).getSlideResponses().get(slideId);
        synchronized (list) {
            list.stream().filter(r -> r.getUsername().equals(username)).forEach(r -> r.setTimeToResponseMillis(ms));
        }
    }

    private ResultActions join(Session s, String username, String token, String avatar) throws Exception {
        ObjectNode body = json.createObjectNode().put("username", username);
        if (token != null) {
            body.put("participant_token", token);
        }
        if (avatar != null) {
            body.put("avatar", avatar);
        }
        return mvc.perform(post(LEARNER + "/get-details/" + s.inviteCode)
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    private String token(ResultActions joined) throws Exception {
        return tree(joined.andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("participant_token").asText();
    }

    private MvcResult stream(Session s, String username, String token) throws Exception {
        return mvc.perform(get(LEARNER + "/" + s.id).param("username", username).param("participant_token", token))
                .andExpect(request().asyncStarted()).andReturn();
    }

    private void start(Session s) throws Exception {
        mvc.perform(post(ADMIN + "/start").header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"session_id\":\"" + s.id + "\"}")).andExpect(status().isOk());
    }

    private String move(Session s, int to) throws Exception {
        return mvc.perform(post(ADMIN + "/move").header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"session_id\":\"" + s.id + "\",\"move_to\":" + to + "}")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private void finish(Session s) throws Exception {
        mvc.perform(post(ADMIN + "/finish").header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"session_id\":\"" + s.id + "\"}")).andExpect(status().isOk());
    }

    private ResultActions presenterPost(Session s, String path, String body) throws Exception {
        return mvc.perform(post(ADMIN + "/" + s.id + path).header(KEY_HEADER, s.key)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode reveal(Session s) throws Exception {
        return tree(presenterPost(s, "/game/reveal", "{}").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }

    private ResultActions respond(Session s, String slideId, String username, String token, String extra)
            throws Exception {
        ObjectNode body = (ObjectNode) tree(extra);
        body.put("username", username).put("participant_token", token);
        return mvc.perform(post(LEARNER + "/" + s.id + "/slide/" + slideId + "/respond")
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    private ResultActions avatar(Session s, String username, String token, String avatar) throws Exception {
        ObjectNode body = json.createObjectNode().put("username", username).put("participant_token", token)
                .put("avatar", avatar);
        return mvc.perform(post(LEARNER + "/" + s.id + "/avatar").contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private ResultActions upload(Session s, String username, String token, String image) throws Exception {
        ObjectNode body = json.createObjectNode().put("username", username).put("participant_token", token)
                .put("image", image);
        return mvc.perform(post(LEARNER + "/" + s.id + "/avatar-image").contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private String uploaded(ResultActions upload) throws Exception {
        return tree(upload.andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("avatar").asText();
    }

    private static byte[] image(byte[] magic, int length) {
        byte[] bytes = Arrays.copyOf(magic, Math.max(length, magic.length));
        for (int i = magic.length; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        return bytes;
    }

    private static String dataUrl(String type, byte[] bytes) {
        return "data:" + type + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    private String adminGet(Session s, String path) throws Exception {
        return mvc.perform(get(ADMIN + "/" + s.id + path).header(KEY_HEADER, s.key)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** This learner's QUESTION_RESULT for a slide, waiting for the broadcast thread. */
    private JsonNode result(MvcResult stream, String slideId) throws Exception {
        return await(stream, "game_event", e -> "QUESTION_RESULT".equals(e.path("type").asText())
                && slideId.equals(e.path("slide_id").asText()));
    }

    /** Parsed data of the SSE events with this name so far (half-written ones skipped). */
    private List<JsonNode> events(MvcResult stream, String name) throws Exception {
        String content = stream.getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<JsonNode> found = new ArrayList<>();
        for (String block : content.split("\n\n")) {
            String event = null;
            String data = null;
            for (String line : block.split("\n")) {
                if (line.startsWith("event:")) {
                    event = line.substring("event:".length());
                } else if (line.startsWith("data:")) {
                    data = line.substring("data:".length());
                }
            }
            if (name.equals(event) && data != null) {
                try {
                    found.add(json.readTree(data));
                } catch (Exception e) {
                    // still being written
                }
            }
        }
        return found;
    }

    private JsonNode await(MvcResult stream, String name, Predicate<JsonNode> match) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            for (JsonNode e : events(stream, name)) {
                if (match.test(e)) {
                    return e;
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("No matching " + name + " event in: "
                + stream.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private void expectError(ResultActions result, String message) throws Exception {
        result.andExpect(status().is(510)).andExpect(jsonPath("$.ex").value(message));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private JsonNode tree(String text) {
        try {
            return json.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
