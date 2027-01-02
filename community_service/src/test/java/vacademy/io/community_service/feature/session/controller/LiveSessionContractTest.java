package vacademy.io.community_service.feature.session.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.community_service.feature.presentation.controller.PresentationReadAccess;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.manager.PresentationCrudManager;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;
import vacademy.io.community_service.feature.presentation.util.AnswerKeySanitizer;
import vacademy.io.community_service.feature.session.dto.admin.EmailRequestDto;
import vacademy.io.community_service.feature.session.manager.LiveSessionPersistenceService;
import vacademy.io.community_service.feature.session.manager.LiveSessionService;
import vacademy.io.community_service.feature.session.manager.LiveSessionSummaryAiService;
import vacademy.io.community_service.feature.session.manager.NotificationService;
import vacademy.io.community_service.feature.session.manager.PresenterKeyService;
import vacademy.io.community_service.feature.session.manager.WordCloudAggregator;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The learner/presenter contract of the interactive class (join tokens, sanitised session JSON,
 * respond rules, grading, leaderboard, end detection, result emails), over the real controllers
 * and service with storage, AI and email faked.
 */
class LiveSessionContractTest {

    private static final String ADMIN = "/community-service/engage/admin";
    private static final String LEARNER = "/community-service/engage/learner";
    private static final String KEY_HEADER = "X-Presenter-Token";

    /** slide-1 graded MCQ (o1 right), slide-2 poll, slide-3 NUMERIC (5), slide-4 free text. */
    private static final String DECK = """
            {"id":"deck-1","title":"Deck <b>1</b>","added_slides":[
             {"id":"slide-1","source":"question","added_question":{"id":"q1","question_type":"MCQS",
               "auto_evaluation_json":"{\\"type\\":\\"MCQS\\",\\"data\\":{\\"correct_option_ids\\":[\\"o1\\"]}}",
               "parsed_evaluation_object":{"correctOptionIds":["o1"]},
               "explanation_text":{"content":"o1 is right"},
               "options":[{"id":"o1","text":{"content":"Paris"},"explanation_text":{"content":"correct"}},
                          {"id":"o2","text":{"content":"Rome"}}]}},
             {"id":"slide-2","source":"question","added_question":{"id":"q2","question_type":"MCQS",
               "auto_evaluation_json":"{\\"type\\":\\"MCQS\\",\\"data\\":{\\"correct_option_ids\\":[]}}",
               "options":[{"id":"p1","text":{"content":"A"}},{"id":"p2","text":{"content":"B"}}]}},
             {"id":"slide-3","source":"question","added_question":{"id":"q3","question_type":"NUMERIC",
               "auto_evaluation_json":"{\\"type\\":\\"NUMERIC\\",\\"data\\":{\\"validAnswers\\":[5.0]}}"}},
             {"id":"slide-4","source":"question","added_question":{"id":"q4","question_type":"LONG_ANSWER"}}
            ]}""";

    private static final String NAME_IN_USE = "This name is in use in this session right now. Choose a different name, or if it is you on another device, close it there and try again in a minute.";

    private final ObjectMapper json = new ObjectMapper();
    private final ScheduledExecutorService heartbeats = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService broadcasts = Executors.newSingleThreadExecutor();

    private PresentationCrudManager presentations;
    private LiveSessionSummaryAiService summaries;
    private NotificationService notifications;
    private MockMvc mvc;
    private LiveSessionService service;

    @BeforeEach
    void setUp() throws Exception {
        presentations = mock(PresentationCrudManager.class);
        when(presentations.getPresentation(anyString())).thenAnswer(
                inv -> ResponseEntity.ok(AnswerKeySanitizer.MAPPER.readValue(DECK, AddPresentationDto.class)));
        when(presentations.getPresentationInstituteId(anyString())).thenReturn("INST_1");
        summaries = mock(LiveSessionSummaryAiService.class);
        when(summaries.summarize(anyString()))
                .thenReturn("{\"htmlSummary\":\"<p>s</p>\",\"htmlActionPoints\":[\"<i>a</i>\"],\"adminComment\":\"c\"}");
        notifications = mock(NotificationService.class);

        LiveSessionService sessions = new LiveSessionService();
        service = sessions;
        ReflectionTestUtils.setField(sessions, "presentationCrudManager", presentations);
        ReflectionTestUtils.setField(sessions, "notificationService", notifications);
        ReflectionTestUtils.setField(sessions, "liveSessionSummaryAiService", summaries);
        ReflectionTestUtils.setField(sessions, "persistenceService", mock(LiveSessionPersistenceService.class));
        ReflectionTestUtils.setField(sessions, "broadcastExecutor", broadcasts);

        AdminSessionController admin = new AdminSessionController();
        // Lets the unknown-session case reach the service (enforce would answer 403 first).
        admin.unkeyedMode = "log";
        ReflectionTestUtils.setField(admin, "liveSessionService", sessions);
        ReflectionTestUtils.setField(admin, "presenterKeyService", new PresenterKeyService());
        ReflectionTestUtils.setField(admin, "persistenceService", mock(LiveSessionPersistenceService.class));
        ReflectionTestUtils.setField(admin, "presentationReadAccess",
                new PresentationReadAccess(mock(PresentationRepository.class), "log"));
        ReflectionTestUtils.setField(admin, "sseHeartbeatScheduler", heartbeats);

        ParticipantSessionController learner = new ParticipantSessionController();
        ReflectionTestUtils.setField(learner, "liveSessionService", sessions);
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

    // ---- C1 join ----

    @Test
    void namesAreTrimmedCaseInsensitiveAndNeedTheirToken() throws Exception {
        Session s = session("{}");
        JsonNode first = join(s, " Rahul ", null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString().transform(this::tree);
        String token = first.get("participant_token").asText();
        assertThat(token).hasSize(36);
        heartbeat(s, "rahul", token); // in use right now

        expectError(join(s, "rahul", null), NAME_IN_USE);
        expectError(join(s, "RAHUL", "wrong"), NAME_IN_USE);
        JsonNode again = tree(join(s, "RAHUL", token).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        assertThat(again.get("participant_token").asText()).isEqualTo(token);
        expectError(join(s, "x".repeat(61), null), "Name must be 60 characters or fewer.");
    }

    @Test
    void rejoinWorksWhenJoiningMidSessionIsOff() throws Exception {
        Session s = session("{\"can_join_in_between\":false}");
        String token = token(join(s, "a", null));
        start(s);

        expectError(join(s, "b", null), "Session is live and does not allow new participants.");
        join(s, "a", token).andExpect(status().isOk());
    }

    @Test
    void anIdleNameCanRejoinFromAnotherDeviceAndKeepsItsScore() throws Exception {
        Session s = session("{}");
        String oldToken = token(join(s, "Asha", null));
        start(s);
        respond(s, "slide-1", "Asha", oldToken, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());

        heartbeat(s, "Asha", oldToken);
        expectError(join(s, "asha", null), NAME_IN_USE); // in use right now

        // Phone died: nothing heard from the name for longer than the hold window.
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Long>> seen = (Map<String, Map<String, Long>>) ReflectionTestUtils
                .getField(service, "sessionParticipantHeartbeats");
        seen.get(s.id).put("Asha", System.currentTimeMillis() - 60_000);

        String newToken = token(join(s, "asha", null));
        assertThat(newToken).isNotEqualTo(oldToken);
        expectError(respond(s, "slide-1", "Asha", oldToken, "{\"selected_option_ids\":[\"o2\"]}"),
                "You are not part of this session. Please join again.");
        // Still one participant, so the score stays on one leaderboard row.
        assertThat(tree(adminGet(s, "/slide/slide-1/responses"))).hasSize(1);
    }

    // ---- C2 sanitised learner JSON ----

    @Test
    void learnerJsonHasNoAnswerKeysButThePresenterStillGrades() throws Exception {
        Session s = session("{}");
        String joined = join(s, "a", null).andReturn().getResponse().getContentAsString();
        String updated = mvc.perform(get(LEARNER + "/get-updated-details/" + s.id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        for (String body : List.of(joined, updated)) {
            assertThat(body).doesNotContain("auto_evaluation_json", "parsed_evaluation_object", "explanation_text",
                    "o1 is right", "correct_option_ids");
            assertThat(tree(body).get("server_time").asLong()).isPositive();
            assertThat(tree(body).at("/slides/added_slides/0/added_question/options/0/text/content").asText())
                    .isEqualTo("Paris");
        }
        // The in-memory session the presenter gets is untouched.
        assertThat(s.created.toString()).contains("auto_evaluation_json");
    }

    /** The audience's three answers name no file for a question slide; the presenter's session does. */
    @Test
    void learnerJsonHasNoContentForQuestionSlidesOnly() throws Exception {
        String deck = """
                {"id":"deck-1","title":"Deck","added_slides":[
                 {"id":"slide-1","source":"question","slide_order":0,"content":"file-1",
                  "added_question":{"id":"q1","question_type":"LONG_ANSWER"}},
                 {"id":"slide-2","source":"excalidraw","slide_order":1,"source_id":"file-2","content":"file-2"},
                 {"id":"slide-3","source":"Question","slide_order":2,"content":"file-3",
                  "added_question":{"id":"q3","question_type":"LONG_ANSWER"}}]}""";
        when(presentations.getPresentation(anyString())).thenAnswer(
                inv -> ResponseEntity.ok(AnswerKeySanitizer.MAPPER.readValue(deck, AddPresentationDto.class)));
        Session s = session("{}");
        String updatedDetails = LEARNER + "/get-updated-details/" + s.id;

        JsonNode joined = tree(join(s, "a", null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        JsonNode updated = tree(mvc.perform(get(updatedDetails)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
        start(s);
        finish(s);
        JsonNode ended = tree(mvc.perform(get(updatedDetails)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());

        assertThat(ended.get("session_status").asText()).isEqualTo("FINISHED");
        for (JsonNode body : List.of(joined, updated, ended)) {
            JsonNode slides = body.at("/slides/added_slides");
            assertThat(slides).hasSize(3);
            assertThat(slides.get(0).has("content")).isFalse();
            assertThat(slides.get(0).at("/added_question/id").asText()).isEqualTo("q1");
            assertThat(slides.get(1).get("content").asText()).isEqualTo("file-2");
            assertThat(slides.get(1).get("source_id").asText()).isEqualTo("file-2");
            assertThat(slides.get(2).has("content")).isFalse();
        }
        assertThat(s.created.at("/slides/added_slides/0/content").asText()).isEqualTo("file-1");
        assertThat(s.created.at("/slides/added_slides/2/content").asText()).isEqualTo("file-3");
    }

    // ---- C3 stream ----

    @Test
    void streamNeedsTheTokenAndSendsTimerFieldsAndReplacesOldTabs() throws Exception {
        Session s = session("{}");
        String token = token(join(s, "a", null));
        start(s);

        mvc.perform(get(LEARNER + "/" + s.id).param("username", "a").param("participant_token", "wrong"))
                .andExpect(request().asyncStarted());
        MvcResult first = mvc.perform(get(LEARNER + "/" + s.id).param("username", "A")
                .param("participant_token", token)).andExpect(request().asyncStarted()).andReturn();
        String events = first.getResponse().getContentAsString();
        assertThat(events).contains("CURRENT_SLIDE", "\"seq\":1", "serverTime", "slideStartTimestamp",
                "defaultSecondsForQuestion");

        mvc.perform(get(LEARNER + "/" + s.id).param("username", "a").param("participant_token", token))
                .andExpect(request().asyncStarted());
        assertThat(first.getResponse().getContentAsString()).contains("session_replaced",
                "You opened this session in another tab or device.");
    }

    /** A cached learner app from before the token never sends one: accepted; a wrong token is not. */
    @Test
    void noTokenIsAnOlderAppAndStillWorksButAWrongTokenIsRefused() throws Exception {
        Session s = session("{}");
        token(join(s, "old", null));
        String newToken = token(join(s, "new", null));
        start(s);
        String notJoined = "You are not part of this session. Please join again.";

        // stream
        MvcResult legacy = mvc.perform(get(LEARNER + "/" + s.id).param("username", "old"))
                .andExpect(request().asyncStarted()).andReturn();
        assertThat(legacy.getResponse().getContentAsString()).contains("CURRENT_SLIDE").doesNotContain("not_joined");
        MvcResult wrong = mvc.perform(get(LEARNER + "/" + s.id).param("username", "new")
                .param("participant_token", "wrong")).andReturn();
        assertThat(wrong.getResponse().getContentAsString()).contains("not_joined");
        MvcResult right = mvc.perform(get(LEARNER + "/" + s.id).param("username", "new")
                .param("participant_token", newToken)).andExpect(request().asyncStarted()).andReturn();
        assertThat(right.getResponse().getContentAsString()).contains("CURRENT_SLIDE").doesNotContain("not_joined");

        // heartbeat
        mvc.perform(post(LEARNER + "/" + s.id + "/heartbeat").param("username", "old")).andExpect(status().isOk());
        mvc.perform(post(LEARNER + "/" + s.id + "/heartbeat").param("username", "new")
                .param("participant_token", newToken)).andExpect(status().isOk());
        expectError(mvc.perform(post(LEARNER + "/" + s.id + "/heartbeat").param("username", "new")
                .param("participant_token", "wrong")), notJoined);

        // respond (old body shape: client time and type are sent and ignored)
        respond(s, "slide-1", "old", null,
                "{\"selected_option_ids\":[\"o1\"],\"time_to_response_millis\":1200,\"response_type\":\"MCQS\"}")
                .andExpect(status().isOk());
        expectError(respond(s, "slide-1", "new", "wrong", "{\"selected_option_ids\":[\"o1\"]}"), notJoined);
        respond(s, "slide-1", "new", newToken, "{\"selected_option_ids\":[\"o2\"]}").andExpect(status().isOk());
        assertThat(tree(adminGet(s, "/slide/slide-1/responses"))).hasSize(2);
    }

    // ---- C4 respond, C9 grading ----

    @Test
    void respondOnlyToTheCurrentSlideWithTheToken() throws Exception {
        Session s = session("{}");
        String token = token(join(s, "a", null));
        start(s);

        expectError(respond(s, "slide-1", "a", "wrong", "{\"selected_option_ids\":[\"o1\"]}"),
                "You are not part of this session. Please join again.");
        expectError(respond(s, "slide-3", "a", token, "{\"text_answer\":\"5\"}"), "This question is no longer open.");
        respond(s, "slide-1", "a", token,
                "{\"selected_option_ids\":[\"o1\"],\"time_to_response_millis\":0,\"response_type\":\"LONG_ANSWER\"}")
                .andExpect(status().isOk());
        // 400 from bean validation in the app; the service refuses it too (510) when validation is off.
        int tooLong = respond(s, "slide-1", "a", token, "{\"text_answer\":\"" + "x".repeat(2001) + "\"}")
                .andReturn().getResponse().getStatus();
        assertThat(tooLong).isIn(400, 510);
    }

    @Test
    void anAnswerSentJustBeforeTheMoveStillCountsButNotLater() throws Exception {
        Session s = session("{}");
        String a = token(join(s, "a", null));
        String b = token(join(s, "b", null));
        start(s);
        move(s, 1);

        // In flight when the presenter moved on: accepted, on its own slide.
        respond(s, "slide-1", "a", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        assertThat(tree(adminGet(s, "/slide/slide-1/responses"))).hasSize(1);

        // Well after the move: closed.
        ((vacademy.io.community_service.feature.session.dto.admin.LiveSessionDto) ((Map<?, ?>) ReflectionTestUtils
                .getField(service, "sessions")).get(s.id)).setPreviousSlideClosedAt(System.currentTimeMillis() - 10_000);
        expectError(respond(s, "slide-1", "b", b, "{\"selected_option_ids\":[\"o1\"]}"),
                "This question is no longer open.");
        // Two slides back is never open.
        move(s, 2);
        expectError(respond(s, "slide-1", "b", b, "{\"selected_option_ids\":[\"o1\"]}"),
                "This question is no longer open.");
    }

    @Test
    void pollsAreUngradedAndNumericComparesNumbers() throws Exception {
        Session s = session("{\"show_results_at_last_slide\":false,\"negative_marking_enabled\":true,"
                + "\"negative_marks_per_wrong_answer\":0.1,\"points_per_correct_answer\":1}");
        String a = token(join(s, "a@example.com", null));
        String b = token(join(s, "b", null));
        start(s);
        respond(s, "slide-1", "a@example.com", a, "{\"selected_option_ids\":[\"o1\"]}").andExpect(status().isOk());
        respond(s, "slide-1", "b", b, "{\"selected_option_ids\":[\"o2\"]}").andExpect(status().isOk());
        move(s, 1);
        respond(s, "slide-2", "b", b, "{\"selected_option_ids\":[\"p1\"]}").andExpect(status().isOk());
        move(s, 2);
        respond(s, "slide-3", "a@example.com", a, "{\"text_answer\":\" 5.00 \"}").andExpect(status().isOk());
        respond(s, "slide-3", "b", b, "{\"text_answer\":\"6\"}").andExpect(status().isOk());

        JsonNode poll = tree(adminGet(s, "/slide/slide-2/responses"));
        assertThat(poll.get(0).get("is_correct").isNull()).isTrue();
        assertThat(poll.get(0).at("/response_data/type").asText()).isEqualTo("MCQS");
        JsonNode numeric = tree(adminGet(s, "/slide/slide-3/responses"));
        assertThat(numeric.get(0).get("username").asText()).isEqualTo("a@example.com");
        assertThat(numeric.get(0).get("is_correct").asBoolean()).isTrue();
        assertThat(numeric.get(1).get("is_correct").asBoolean()).isFalse();
        JsonNode mcq = tree(adminGet(s, "/slide/slide-1/responses"));
        assertThat(mcq.get(0).at("/response_data/type").asText()).isEqualTo("MCQS");

        // ---- C6 learner leaderboard ----
        expectError(mvc.perform(get(LEARNER + "/" + s.id + "/leaderboard")),
                "Results are available after the session ends.");
        JsonNode board = tree(adminGet(s, "/leaderboard"));
        assertThat(board.get(0).get("total_mcq_questions").asInt()).isEqualTo(1); // poll not counted
        assertThat(board.get(1).get("total_score").asDouble()).isEqualTo(-0.1);
        finish(s);
        expectError(mvc.perform(get(LEARNER + "/" + s.id + "/leaderboard")),
                "Results are not shared for this session.");
    }

    @Test
    void learnerLeaderboardAfterTheEndMasksEmails() throws Exception {
        Session s = session("{}");
        String a = token(join(s, "first.last@example.com", null));
        start(s);
        respond(s, "slide-1", "first.last@example.com", a, "{\"selected_option_ids\":[\"o1\"]}")
                .andExpect(status().isOk());
        finish(s);

        JsonNode board = tree(mvc.perform(get(LEARNER + "/" + s.id + "/leaderboard")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(board.get(0).get("username").asText()).isEqualTo("first.last");
        assertThat(adminGet(s, "/leaderboard")).contains("first.last@example.com");
    }

    // ---- C8 end detection ----

    @Test
    void finishedSessionsAnswerFinishedAndUnknownOnesNotFound() throws Exception {
        Session s = session("{}");
        finish(s);
        mvc.perform(get(LEARNER + "/get-updated-details/" + s.id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.session_status").value("FINISHED"))
                .andExpect(jsonPath("$.session_id").value(s.id));
        expectError(mvc.perform(get(LEARNER + "/get-updated-details/nope")), "Session not found");
    }

    // ---- C11 add-slide ----

    @Test
    void addSlideUsesTheSessionsOwnDeck() throws Exception {
        Session s = session("{}");
        mvc.perform(post(ADMIN + "/add-slide-in-session").param("sessionId", s.id).param("afterSlideOrder", "0")
                        .header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"presentation_id\":\"someone-elses-deck\",\"source\":\"excalidraw\"}"))
                .andExpect(status().isOk());
        verify(presentations).addSlideAfterIndex(eq("deck-1"), eq(0), any());
        verify(presentations, never()).addSlideAfterIndex(eq("someone-elses-deck"), any(), any());
    }

    // ---- C12 summary emails ----

    @Test
    void blankTranscriptSkipsTheAiAndASecondCallDoesNotResend() throws Exception {
        Session s = session("{}");
        String token = token(join(s, "a@example.com", null));
        start(s);
        move(s, 3);
        respond(s, "slide-4", "a@example.com", token, "{\"text_answer\":\"<script>x</script>\"}")
                .andExpect(status().isOk());
        finish(s);

        notify(s, "").andExpect(status().isOk());
        notify(s, "").andExpect(status().isOk());

        verify(summaries, never()).summarize(anyString());
        ArgumentCaptor<EmailRequestDto> sent = ArgumentCaptor.forClass(EmailRequestDto.class);
        verify(notifications, times(1)).sendEmail(sent.capture());
        String body = json.writeValueAsString(sent.getValue());
        assertThat(body).doesNotContain("<script>").contains("&lt;script&gt;");
    }

    @Test
    void notificationsCheckTheSessionBeforeTheAi() throws Exception {
        expectError(mvc.perform(post(ADMIN + "/finish-send-notifications").contentType(MediaType.APPLICATION_JSON)
                .content("{\"session_id\":\"nope\",\"transcript\":\"hello\"}")), "Session not found: nope");
        verify(summaries, never()).summarize(anyString());
    }

    // ---- C10 word cloud ----

    @Test
    void wordCloudKeepsAnyScriptAndDropsNumbers() {
        Map<String, Object> cloud = WordCloudAggregator.build("s", List.of("नमस्ते दुनिया!", "Go 42 go, café", "नमस्ते"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> words = (List<Map<String, Object>>) cloud.get("words");
        assertThat(words).extracting(w -> w.get("text")).contains("नमस्ते", "दुनिया", "Go", "Café")
                .doesNotContain("42");
        assertThat(words.get(0).get("value")).isEqualTo(2);
        assertThat(cloud.get("total_responses")).isEqualTo(3);
    }

    // ---- helpers ----

    private record Session(String id, String key, String inviteCode, JsonNode created) {
    }

    private Session session(String options) throws Exception {
        JsonNode base = tree(options);
        ((com.fasterxml.jackson.databind.node.ObjectNode) base).put("source", "PRESENTATION").put("source_id", "deck-1");
        JsonNode created = tree(mvc.perform(post(ADMIN + "/v2/create").contentType(MediaType.APPLICATION_JSON)
                .content(base.toString())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode session = created.get("session");
        return new Session(session.get("session_id").asText(), created.get("presenter_key").asText(),
                session.get("invite_code").asText(), session);
    }

    private ResultActions join(Session s, String username, String token) throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode body = json.createObjectNode().put("username", username);
        if (token != null) {
            body.put("participant_token", token);
        }
        return mvc.perform(post(LEARNER + "/get-details/" + s.inviteCode.toLowerCase())
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    private void heartbeat(Session s, String username, String token) throws Exception {
        mvc.perform(post(LEARNER + "/" + s.id + "/heartbeat").param("username", username)
                .param("participant_token", token)).andExpect(status().isOk());
    }

    private String token(ResultActions joined) throws Exception {
        return tree(joined.andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .get("participant_token").asText();
    }

    private void start(Session s) throws Exception {
        mvc.perform(post(ADMIN + "/start").header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"session_id\":\"" + s.id + "\"}")).andExpect(status().isOk());
    }

    private void move(Session s, int to) throws Exception {
        mvc.perform(post(ADMIN + "/move").header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"session_id\":\"" + s.id + "\",\"move_to\":" + to + "}")).andExpect(status().isOk());
    }

    private void finish(Session s) throws Exception {
        mvc.perform(post(ADMIN + "/finish").header(KEY_HEADER, s.key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"session_id\":\"" + s.id + "\"}")).andExpect(status().isOk());
    }

    private ResultActions notify(Session s, String transcript) throws Exception {
        return mvc.perform(post(ADMIN + "/finish-send-notifications").header(KEY_HEADER, s.key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.createObjectNode().put("session_id", s.id).put("transcript", transcript).toString()));
    }

    private ResultActions respond(Session s, String slideId, String username, String token, String extra)
            throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode body = (com.fasterxml.jackson.databind.node.ObjectNode) tree(extra);
        body.put("username", username).put("participant_token", token);
        return mvc.perform(post(LEARNER + "/" + s.id + "/slide/" + slideId + "/respond")
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    private String adminGet(Session s, String path) throws Exception {
        return mvc.perform(get(ADMIN + "/" + s.id + path).header(KEY_HEADER, s.key)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private void expectError(ResultActions result, String message) throws Exception {
        result.andExpect(status().is(510)).andExpect(jsonPath("$.ex").value(message));
    }

    private JsonNode tree(String text) {
        try {
            return json.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
