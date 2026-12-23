package vacademy.io.admin_core_service.features.ai_content;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import vacademy.io.admin_core_service.core.security.CallerRouteRules;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.ai_content.controller.RecordingAiController;
import vacademy.io.admin_core_service.features.ai_content.entity.AiContentExtraction;
import vacademy.io.admin_core_service.features.ai_content.entity.AiContentSource;
import vacademy.io.admin_core_service.features.ai_content.entity.AiGeneratedArtifact;
import vacademy.io.admin_core_service.features.ai_content.repository.AiContentExtractionRepository;
import vacademy.io.admin_core_service.features.ai_content.repository.AiContentSourceRepository;
import vacademy.io.admin_core_service.features.ai_content.repository.AiGeneratedArtifactRepository;
import vacademy.io.admin_core_service.features.ai_content.service.RecordingAssessmentService;
import vacademy.io.admin_core_service.features.ai_content.service.RecordingRouteGuard;
import vacademy.io.admin_core_service.features.ai_content.service.RecordingTranscriptionService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSessionParticipants;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionParticipantRepository;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionScheduleRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.media.service.FileService;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Two institutes with their class dates and recordings, and the six routes over them: the real
 * controller, services, guard, staff route list and validator; the repositories, the services this
 * one calls and the look-ups by id are stand-ins over the same rows. Each fixture is one state of
 * the rows: a request that changes something is asked of a fixture of its own.
 *
 * <pre>
 *  institute  date     its recordings            stored with the recording        tests made from it
 *  inst-a     date-1   rec-1, rec-new, rec-old   rec-1: inst-a, date-1            art-1 (ready), art-live (published)
 *  inst-a     date-2   rec-1 (the same meeting)
 *  inst-a     date-3   rec-3                     rec-3: inst-a, date-3            art-3 (ready)
 *  inst-b     date-b   rec-b, rec-b-new          rec-b: inst-b, date-b            art-b (ready), art-b-live (published)
 * </pre>
 * rec-new and rec-b-new have nothing stored. rec-old is stored with date-0, a date of inst-a whose
 * list does not hold it.
 */
final class RecordingRoutesFixture implements AutoCloseable {

    static final String A = "inst-a";
    static final String B = "inst-b";
    static final List<String> MODES = List.of("off", "log", "enforce");

    static final String WOULD_REFUSE = "RECORDING_ROUTE_WOULD_REFUSE";
    static final String LOOKUP_FAILED = "RECORDING_ROUTE_LOOKUP_FAILED";

    private static final String BASE = "/admin-core-service/live-sessions";
    static final String CREATE_BODY = "{\"numQuestions\":2,\"durationMinutes\":30}";

    /** The six routes; {@code body} is what the admin app sends. */
    enum Route {
        TRANSCRIBE(HttpMethod.POST, "/schedule/{date}/recording/{recording}/transcribe", null,
                RecordingRouteGuard.TRANSCRIBE),
        GET_TRANSCRIPT(HttpMethod.GET, "/schedule/{date}/recording/{recording}/transcribe", null,
                RecordingRouteGuard.GET_TRANSCRIPT),
        SAVE_STUDY_NOTES(HttpMethod.POST, "/schedule/{date}/recording/{recording}/study-notes",
                "{\"markdown\":\"# Notes\"}", RecordingRouteGuard.SAVE_STUDY_NOTES),
        CREATE_ASSESSMENT(HttpMethod.POST, "/schedule/{date}/recording/{recording}/create-assessment",
                CREATE_BODY, RecordingRouteGuard.CREATE_ASSESSMENT),
        LIST_ASSESSMENTS(HttpMethod.GET, "/schedule/{date}/recording/{recording}/assessments", null,
                RecordingRouteGuard.LIST_ASSESSMENTS),
        PUBLISH_ASSESSMENT(HttpMethod.POST, "/recording/{recording}/assessment/{artifact}/publish",
                "{\"title\":\"Test one\"}", RecordingRouteGuard.PUBLISH_ASSESSMENT);

        final HttpMethod method;
        final String path;
        final String body;
        final String name;

        Route(HttpMethod method, String path, String body, String name) {
            this.method = method;
            this.path = path;
            this.body = body;
            this.name = name;
        }
    }

    /** What a request names. A route uses the parts its path has. */
    record Named(String date, String recording, String artifact) {
    }

    static final Named OF_A = new Named("date-1", "rec-1", "art-1");
    static final Named OF_B = new Named("date-b", "rec-b", "art-b");

    /**
     * A signed-in person as their requests show them: {@code token} holds the roles of every
     * institute, {@code loaded} the names loaded for the institute the {@code clientId} header names.
     */
    record Caller(String userId, String clientId, Map<String, List<String>> token, List<String> loaded) {

        /** Signed in to {@code clientId}, with the roles the token lists for it loaded. */
        static Caller of(String userId, String clientId, Map<String, List<String>> token) {
            return new Caller(userId, clientId, token, token.getOrDefault(clientId, List.of()));
        }
    }

    /** One answer, with everything that was stored or asked of another service for it. */
    record Answer(int status, String body, List<String> done) {
    }

    final Map<String, LiveSession> classes = new LinkedHashMap<>();
    final Map<String, SessionSchedule> dates = new LinkedHashMap<>();
    final Map<String, AiContentSource> sources = new LinkedHashMap<>();
    final Map<String, AiContentExtraction> transcripts = new LinkedHashMap<>();
    final Map<String, AiGeneratedArtifact> artifacts = new LinkedHashMap<>();

    /** What was stored, started or published, in order. */
    final List<String> done = new ArrayList<>();
    /** Every read of a source row, and every look-up of the guard, in order. */
    final List<String> reads = new ArrayList<>();
    /** The requests sent to auth-service for the roles of a person, by "institute person". */
    final List<String> rolesAsked = new ArrayList<>();
    /** The roles auth-service holds, by "institute person". */
    final Map<String, List<String>> rolesHeld = new LinkedHashMap<>();

    /** The value of security.caller-rules.mode for the staff route list. */
    String callerRules = "enforce";
    /** Set to let the guard's own look-ups by class date fail. */
    RuntimeException lookupFails;
    /** Set to let the first read of a source row by its id fail; the one after it is answered. */
    RuntimeException sourceReadFails;

    final InstituteAccessValidator validator = new InstituteAccessValidator();
    final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
    private final AiContentSourceRepository sourceRepo = mock(AiContentSourceRepository.class);
    private final AiContentExtractionRepository extractionRepo = mock(AiContentExtractionRepository.class);
    private final AiGeneratedArtifactRepository artifactRepo = mock(AiGeneratedArtifactRepository.class);
    private final SessionScheduleRepository scheduleRepo = mock(SessionScheduleRepository.class);
    private final LiveSessionRepository sessionRepo = mock(LiveSessionRepository.class);
    private final LiveSessionParticipantRepository participantRepo = mock(LiveSessionParticipantRepository.class);
    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final InternalClientUtils internalClient = mock(InternalClientUtils.class);

    private final Logger guardLogger = (Logger) LoggerFactory.getLogger(RecordingRouteGuard.class);
    private final Logger staffLogger = (Logger) LoggerFactory.getLogger(CallerRouteRules.class);
    private final Level guardLevel = guardLogger.getLevel();
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final ListAppender<ILoggingEvent> staffLines = new ListAppender<>();

    RecordingRoutesFixture() {
        rows();
        repositories();
        authService();
        otherServices();
        guardLogger.setLevel(Level.INFO);
        lines.start();
        guardLogger.addAppender(lines);
        staffLines.start();
        staffLogger.addAppender(staffLines);
    }

    @Override
    public void close() {
        guardLogger.detachAppender(lines);
        guardLogger.setLevel(guardLevel);
        staffLogger.detachAppender(staffLines);
    }

    private void rows() {
        aClass("class-a", A);
        aClass("class-b", B);
        date("date-0", "class-a");
        date("date-1", "class-a", "rec-1", "rec-new", "rec-old");
        date("date-2", "class-a", "rec-1");
        date("date-3", "class-a", "rec-3");
        date("date-b", "class-b", "rec-b", "rec-b-new");
        stored("rec-1", A, "date-1", "class-a");
        stored("rec-old", A, "date-0", "class-a");
        stored("rec-3", A, "date-3", "class-a");
        stored("rec-b", B, "date-b", "class-b");
        artifact("art-1", "rec-1", null);
        artifact("art-live", "rec-1", "assessment-1");
        artifact("art-3", "rec-3", null);
        artifact("art-b", "rec-b", null);
        artifact("art-b-live", "rec-b", "assessment-b");
    }

    private void aClass(String id, String institute) {
        LiveSession session = new LiveSession();
        session.setId(id);
        session.setInstituteId(institute);
        classes.put(id, session);
    }

    private void date(String id, String session, String... recordings) {
        SessionSchedule date = new SessionSchedule();
        date.setId(id);
        date.setSessionId(session);
        date.setProviderRecordingsJson(list(recordings));
        dates.put(id, date);
    }

    /** The list of recordings of a class date as it is stored. */
    static String list(String... recordings) {
        List<String> entries = new ArrayList<>();
        for (String recording : recordings) {
            entries.add("{\"recordingId\":\"" + recording + "\",\"downloadUrl\":\"https://files.example.com/"
                    + recording + ".mp4\",\"durationSeconds\":60,\"type\":\"content\"}");
        }
        return "[" + String.join(",", entries) + "]";
    }

    private void stored(String recording, String institute, String date, String session) {
        String id = "source-" + recording;
        sources.put(id, AiContentSource.builder().id(id).sourceType("BBB_RECORDING").sourceId(recording)
                .instituteId(institute).metadataJson("{\"session_schedule_id\":\"" + date + "\",\"session_id\":\""
                        + session + "\"}").build());
        transcripts.put(id, AiContentExtraction.builder().id("transcript-" + recording).sourceId(id)
                .extractionType("WHISPER_TRANSCRIBE_TRANSLATE").status("COMPLETED").detectedLanguage("en")
                .sourceTextUrl("https://files.example.com/" + recording + "/source.txt")
                .englishTextUrl("https://files.example.com/" + recording + "/english.txt")
                .englishTextContent("Transcript of " + recording).build());
    }

    private void artifact(String id, String recording, String assessmentId) {
        artifacts.put(id, AiGeneratedArtifact.builder().id(id).sourceId("source-" + recording)
                .artifactType("ASSESSMENT").status(assessmentId == null ? "COMPLETED" : "PUBLISHED")
                .artifactId(assessmentId)
                .generatedContentJson("{\"title\":\"Test of " + recording + "\",\"questions\":[{\"id\":\"q1\","
                        + "\"question\":\"Which one?\",\"options\":[\"One\",\"Two\"],\"correct_answer_index\":1,"
                        + "\"explanation\":\"It is the second.\"}]}").build());
    }

    private void repositories() {
        when(sourceRepo.findBySourceTypeAndSourceId(anyString(), anyString())).thenAnswer(inv -> {
            reads.add("source by recording " + inv.getArgument(1));
            return sources.values().stream().filter(s -> s.getSourceType().equals(inv.getArgument(0))
                    && s.getSourceId().equals(inv.getArgument(1))).findFirst();
        });
        when(sourceRepo.findById(anyString())).thenAnswer(inv -> {
            reads.add("source by id " + inv.getArgument(0));
            if (sourceReadFails != null) {
                RuntimeException failure = sourceReadFails;
                sourceReadFails = null;
                throw failure;
            }
            return Optional.ofNullable(sources.get(inv.<String>getArgument(0)));
        });
        when(sourceRepo.save(any())).thenAnswer(inv -> {
            AiContentSource source = inv.getArgument(0);
            if (source.getId() == null) {
                source.setId("source-" + source.getSourceId());
            }
            sources.put(source.getId(), source);
            done.add("stored source " + source.getSourceId() + " institute=" + source.getInstituteId() + " "
                    + source.getMetadataJson());
            return source;
        });
        when(extractionRepo.findBySourceIdAndExtractionType(anyString(), anyString()))
                .thenAnswer(inv -> Optional.ofNullable(transcripts.get(inv.<String>getArgument(0))));
        when(extractionRepo.findByJobId(anyString())).thenAnswer(inv -> transcripts.values().stream()
                .filter(row -> inv.getArgument(0).equals(row.getJobId())).findFirst());
        when(extractionRepo.save(any())).thenAnswer(inv -> {
            AiContentExtraction row = inv.getArgument(0);
            transcripts.put(row.getSourceId(), row);
            done.add("stored transcript of " + row.getSourceId() + " status=" + row.getStatus() + " notes="
                    + row.getStudyNotesMarkdown());
            // The time of saving differs from one run to the next.
            if (row.getStudyNotesGeneratedAt() != null) {
                row.setStudyNotesGeneratedAt(new Date(0));
            }
            return row;
        });
        when(artifactRepo.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(artifacts.get(inv.<String>getArgument(0))));
        when(artifactRepo.findBySourceIdOrderByCreatedAtDesc(anyString())).thenAnswer(inv -> artifacts.values().stream()
                .filter(a -> a.getSourceId().equals(inv.getArgument(0))).toList());
        when(artifactRepo.save(any())).thenAnswer(inv -> {
            AiGeneratedArtifact row = inv.getArgument(0);
            if (row.getId() == null) {
                row.setId("art-made");
            }
            artifacts.put(row.getId(), row);
            done.add("stored artifact " + row.getId() + " status=" + row.getStatus());
            return row;
        });
        when(scheduleRepo.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(dates.get(inv.<String>getArgument(0))));
        when(sessionRepo.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(classes.get(inv.<String>getArgument(0))));
        when(participantRepo.findBySessionId(anyString())).thenAnswer(inv -> {
            LiveSessionParticipants batch = new LiveSessionParticipants();
            batch.setSourceType("BATCH");
            batch.setSourceId("batch-of-" + inv.getArgument(0));
            return List.of(batch);
        });
        when(records.ofLiveSessionSchedule(anyString())).thenAnswer(inv -> {
            reads.add("institute of date " + inv.getArgument(0));
            if (lookupFails != null) {
                throw lookupFails;
            }
            SessionSchedule date = dates.get(inv.<String>getArgument(0));
            String institute = date == null ? null : classes.get(date.getSessionId()).getInstituteId();
            return institute == null ? List.of() : List.of(institute);
        });
        when(records.recordingsOfLiveSessionSchedule(anyString())).thenAnswer(inv -> {
            reads.add("recordings of date " + inv.getArgument(0));
            if (lookupFails != null) {
                throw lookupFails;
            }
            SessionSchedule date = dates.get(inv.<String>getArgument(0));
            return date == null ? null : date.getProviderRecordingsJson();
        });
    }

    /** The validator asks for the roles of a person through the real client, which keeps an answer for a minute. */
    private void authService() {
        InternalClientUtils authClient = mock(InternalClientUtils.class);
        when(authClient.makeHmacRequestWithEncodedRoute(any(), anyString(), any(), anyString(), any())).thenAnswer(inv -> {
            MultiValueMap<String, String> asked = UriComponentsBuilder.fromUriString(inv.getArgument(3)).build()
                    .getQueryParams();
            String person = asked.getFirst("userIds");
            String at = asked.getFirst("instituteId") + " " + person;
            rolesAsked.add(at);
            return ResponseEntity.ok(json.writeValueAsString(Map.of(person, rolesHeld.getOrDefault(at, List.of()))));
        });
        ReflectionTestUtils.setField(validator, "instituteRoleUserClient", new InstituteRoleUserClient(authClient));
    }

    private void otherServices() {
        when(restTemplate.exchange(anyString(), eq(HttpMethod.POST), any(), eq(Map.class))).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            Map<?, ?> body = (Map<?, ?>) inv.<HttpEntity<?>>getArgument(2).getBody();
            done.add("asked ai-service " + url.substring(url.lastIndexOf('/') + 1) + " institute="
                    + body.get("institute_id"));
            return url.endsWith("/submit") ? ResponseEntity.ok(Map.of("job_id", "job-1"))
                    : ResponseEntity.ok(Map.of("title", "A new test", "model_used", "model-1", "questions", List.of(
                            Map.of("id", "q1", "question", "Which one?", "options", List.of("One", "Two"),
                                    "correct_answer_index", 1, "explanation", "It is the second."))));
        });
        when(internalClient.makeHmacRequest(any(), anyString(), any(), anyString(), any())).thenAnswer(inv -> {
            JsonNode body = inv.getArgument(4);
            done.add("published '" + body.path("name").asText() + "' institute=" + body.path("instituteId").asText()
                    + " batches=" + body.path("batchIds"));
            return ResponseEntity.ok("{\"assessmentId\":\"assessment-new\"}");
        });
    }

    /** The guard as the service builds it, with the given value of the switch. */
    RecordingRouteGuard guard(String mode) {
        return new RecordingRouteGuard(validator, records, json, mode);
    }

    private RecordingAiController controller(String mode) {
        RecordingRouteGuard guard = guard(mode);
        RecordingTranscriptionService transcription = new RecordingTranscriptionService(sourceRepo, extractionRepo,
                scheduleRepo, sessionRepo, json, restTemplate, mock(FileService.class), mock(NotificationService.class),
                guard);
        ReflectionTestUtils.setField(transcription, "aiServiceUrl", "https://ai.example.com");
        ReflectionTestUtils.setField(transcription, "callbackBaseUrl", "https://core.example.com");
        ReflectionTestUtils.setField(transcription, "callbackSecret", "callback-token");
        RecordingAssessmentService assessments = new RecordingAssessmentService(sourceRepo, extractionRepo,
                artifactRepo, sessionRepo, participantRepo, json, restTemplate, internalClient, guard);
        ReflectionTestUtils.setField(assessments, "clientName", "admin_core_service");
        ReflectionTestUtils.setField(assessments, "aiServiceUrl", "https://ai.example.com");
        ReflectionTestUtils.setField(assessments, "assessmentServiceUrl", "https://assessment.example.com");
        return new RecordingAiController(transcription, assessments);
    }

    /** The answer of the service with the given value of security.recording-routes.mode. */
    Answer ask(String mode, Route route, Caller caller, Named named) {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(route.method, BASE + route.path
                .replace("{date}", named.date()).replace("{recording}", named.recording())
                .replace("{artifact}", named.artifact()));
        if (route.body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(route.body);
        }
        return ask(mode, request, caller);
    }

    /** The answer to any request; a null caller is one the sign-in filter put no person on. */
    Answer ask(String mode, MockHttpServletRequestBuilder request, Caller caller) {
        int before = done.size();
        if (caller != null) {
            request.requestAttr("user", principal(caller)).header("Authorization", "Bearer " + token(caller));
            if (caller.clientId() != null) {
                request.header("clientId", caller.clientId());
            }
        }
        try {
            MockHttpServletResponse response = MockMvcBuilders.standaloneSetup(controller(mode))
                    .setControllerAdvice(new GlobalExceptionHandler())
                    .addMappedInterceptors(new String[]{"/admin-core-service/**"}, new CallerRouteRules(validator,
                            records, mock(GuardianAccessGuard.class), callerRules))
                    .build().perform(request).andReturn().getResponse();
            // The body of a refusal carries the time of the answer.
            return new Answer(response.getStatus(),
                    response.getContentAsString().replaceAll("\"date\":[^,}]+", "\"date\":0"),
                    List.copyOf(done.subList(before, done.size())));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static CustomUserDetails principal(Caller caller) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(caller.userId());
        dto.setUsername("name-" + caller.userId());
        dto.setFullName("Test User");
        // Learners and staff alike carry the flag; nothing here is decided by it.
        dto.setRootUser(true);
        dto.setAuthorities(caller.loaded());
        return new CustomUserDetails(dto);
    }

    /** An access token as auth-service signs it: the roles of every institute under {@code authorities}. */
    static String token(Caller caller) {
        Map<String, Object> authorities = new LinkedHashMap<>();
        caller.token().forEach((institute, roles) ->
                authorities.put(institute, Map.of("roles", roles, "permissions", List.of())));
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("user", caller.userId());
        claims.put("authorities", authorities);
        long now = System.currentTimeMillis();
        return Jwts.builder().setClaims(claims).setSubject("name-" + caller.userId()).setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 600_000)).signWith(JwtService.signingKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    /** The lines of the guard written so far, the start-up line left out. */
    List<String> written() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("RECORDING_ROUTE_")).toList();
    }

    /** Every message of the guard's logger, with its level. */
    List<String> everyMessage() {
        return lines.list.stream().map(e -> e.getLevel() + " " + e.getFormattedMessage()).toList();
    }

    /** The lines of the staff route list. */
    List<String> staffLines() {
        return staffLines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    void clearLines() {
        lines.list.clear();
        staffLines.list.clear();
    }

    static String refusedLine(Route route, String reason, String user, String institute, String recording, String mode) {
        return WOULD_REFUSE + " route=" + route.name + " reason=" + reason + " user=" + user + " institute=" + institute
                + " recording=" + recording + " mode=" + mode;
    }

    static String failedLine(Route route, String user, String institute, String recording, String error, String mode) {
        return LOOKUP_FAILED + " route=" + route.name + " reason=unknown user=" + user + " institute=" + institute
                + " recording=" + recording + " error=" + error + " mode=" + mode;
    }
}
