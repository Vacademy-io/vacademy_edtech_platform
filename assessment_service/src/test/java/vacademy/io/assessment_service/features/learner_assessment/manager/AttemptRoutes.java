package vacademy.io.assessment_service.features.learner_assessment.manager;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import org.mockito.invocation.Invocation;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.assessment_service.core.config.AssessmentInternalUserDetailsService;
import vacademy.io.assessment_service.core.filter.AssessmentJwtAuthFilter;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.features.announcement.service.AnnouncementService;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentInstituteMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentSetMapping;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentInstituteMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentSetMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.assessment.service.AttemptDataParserService;
import vacademy.io.assessment_service.features.assessment.service.StudentAttemptService;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.AiEvaluationSubmissionEnqueuer;
import vacademy.io.assessment_service.features.assessment.service.evaluation_ai.TypedAnswerEvaluation;
import vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService;
import vacademy.io.assessment_service.features.learner_assessment.dto.AssessmentAttemptUpdateRequest;
import vacademy.io.assessment_service.features.learner_assessment.dto.StartAssessmentRequest;
import vacademy.io.assessment_service.features.learner_assessment.dto.response.AssessmentRestartResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.response.LearnerUpdateStatusResponse;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.LearnerManualAttemptDataDto;
import vacademy.io.assessment_service.features.learner_assessment.dto.status_json.manual.ManualAssessmentAttemptDto;
import vacademy.io.assessment_service.features.learner_assessment.service.AssessmentLLMAnalyticsService;
import vacademy.io.assessment_service.features.learner_assessment.service.AttemptOwnerRule;
import vacademy.io.assessment_service.features.learner_assessment.service.LaterStarts;
import vacademy.io.assessment_service.features.learner_assessment.service.QuestionWiseMarksService;
import vacademy.io.assessment_service.features.learner_assessment.service.RestartAssessmentService;
import vacademy.io.assessment_service.features.learner_assessment.service.StoredPaperMarksJob;
import vacademy.io.assessment_service.features.translation.service.TranslationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.UserActivityRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.UserActivityTrackingService;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * The attempt routes as the service runs them, for tests. The real filter builds the caller of a
 * request from registration rows and accounts held in memory, and the real managers answer it;
 * everything behind them (repositories, services, clients) is a mock, so every call can be
 * counted. Collections the persistence layer would load on first use fail when they are read.
 */
final class AttemptRoutes {

    static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    static final String B = "bbbbbbbb-0000-4000-8000-00000000000b";
    static final String TEST = "test-1";
    static final String SAVED = "{\"answers\":\"saved earlier\"}";
    static final String SENT = "{\"answers\":\"sent now\"}";
    static final String FORBIDDEN = "ForbiddenException: Not allowed to access this attempt";
    static final String EVERY_MAPPING = "every mapping";

    private static final String BASE = "/assessment-service/assessment/learner/";

    final Assessment assessment = new Assessment();
    final List<AssessmentUserRegistration> rows = new ArrayList<>();
    final Map<String, StudentAttempt> attempts = new LinkedHashMap<>();
    final Map<String, CustomUserDetails> accounts = new HashMap<>();
    final Map<String, AssessmentSetMapping> sets = new HashMap<>();
    /** The test's mappings by institute, the oldest first. */
    final Map<String, AssessmentInstituteMapping> mappings = new LinkedHashMap<>();

    final AssessmentUserRegistrationRepository registrations = mock(AssessmentUserRegistrationRepository.class);
    final StudentAttemptRepository attemptRepository = mock(StudentAttemptRepository.class);
    final AnnouncementService announcements = mock(AnnouncementService.class);
    final StudentAttemptService attemptService = mock(StudentAttemptService.class);
    final AttemptDataParserService parser = mock(AttemptDataParserService.class);
    final LearnerAssessmentAttemptStartManager sections = mock(LearnerAssessmentAttemptStartManager.class);
    final RestartAssessmentService restartService = mock(RestartAssessmentService.class);
    final ExamInterfaceService examInterface = mock(ExamInterfaceService.class);
    final AiEvaluationSubmissionEnqueuer aiEvaluation = mock(AiEvaluationSubmissionEnqueuer.class);
    final TypedAnswerEvaluation answers = mock(TypedAnswerEvaluation.class);
    final StoredPaperMarksJob storedMarks = mock(StoredPaperMarksJob.class);
    final AssessmentLLMAnalyticsService analytics = mock(AssessmentLLMAnalyticsService.class);
    final AssessmentWorkflowEventPublisher events = mock(AssessmentWorkflowEventPublisher.class);
    final QuestionWiseMarksService questionMarks = mock(QuestionWiseMarksService.class);
    final AssessmentSetMappingRepository setRepository = mock(AssessmentSetMappingRepository.class);
    final AssessmentInstituteMappingRepository mappingRepository = mock(AssessmentInstituteMappingRepository.class);
    final TranslationService translation = mock(TranslationService.class);
    final RecordInstituteChecks records = mock(RecordInstituteChecks.class);
    final InstituteRoleLookup roles = mock(InstituteRoleLookup.class);
    final UserActivityTrackingService activity = mock(UserActivityTrackingService.class);
    final UserActivityRepository activityRepository = mock(UserActivityRepository.class);
    final JwtService tokens = spy(new JwtService());
    /** The clock of the hand-in rule, and what that rule leaves for later: it starts when a test says so. */
    final LaterStarts later = new LaterStarts();

    final LearnerAssessmentAttemptStatusManager status = new LearnerAssessmentAttemptStatusManager();
    final LearnerAssessmentManualStatusManager manual = new LearnerAssessmentManualStatusManager();
    final LearnerAssessmentAttemptStartManager starting = new LearnerAssessmentAttemptStartManager();
    final AssessmentJwtAuthFilter filter = new AssessmentJwtAuthFilter();

    /** Every mock a request can reach, by the name its calls are counted under. */
    private final Map<String, Object> collaborators = new LinkedHashMap<>();
    private final AttemptOwnerRule ruleBefore = AttemptOwnerRule.current();
    private long created = 1_000;

    AttemptRoutes() {
        assessment.setId(TEST);
        assessment.setName("Term test");
        assessment.setPlayMode("EXAM");
        assessment.setEvaluationType("AUTO");
        assessment.setAssessmentType("ASSESSMENT");
        assessment.setDuration(60);
        assessment.setSections(notLoaded());
        assessment.setUserRegistrations(notLoaded());
        assessment.setAssessmentCustomFields(notLoaded());
        assessment.setAssessmentInstituteMappings(notLoaded());

        // The newest row with exactly this username in exactly this institute, as the query reads it.
        when(registrations.findTopByUserNameAndInstituteId(any(), any())).thenAnswer(call -> rows.stream()
                .filter(row -> row.getUsername() != null && row.getUsername().equals(call.getArgument(0))
                        && row.getInstituteId() != null && row.getInstituteId().equals(call.getArgument(1)))
                .max(Comparator.comparing(AssessmentUserRegistration::getCreatedAt)));
        when(attemptRepository.findById(any())).thenAnswer(call -> Optional.ofNullable(attempts.get(call.<String>getArgument(0))));
        when(attemptRepository.save(any())).thenAnswer(returnsFirstArg());
        when(attemptService.getStudentAttemptById(any()))
                .thenAnswer(call -> Optional.ofNullable(attempts.get(call.<String>getArgument(0))));
        when(attemptService.updateStudentAttempt(any())).thenAnswer(returnsFirstArg());
        // The attempt is as the request has read it: a save finds it running, or not handed in.
        when(attemptService.saveRunningAttempt(any())).thenReturn(true);
        when(attemptService.saveUntilHandedIn(any())).thenReturn(true);
        when(attemptService.updateStudentAttemptWithTotalAfterMarksCalculationAsync(any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(attemptService.updateStudentAttemptResultAfterMarksCalculationAsync(any()))
                .thenReturn(CompletableFuture.completedFuture(null));
        when(attemptService.validateAndCreateManualAttemptJsonObject(any())).thenAnswer(call -> {
            LearnerManualAttemptDataDto sheet = new LearnerManualAttemptDataDto();
            sheet.setFileId("file-1");
            sheet.setAssessment(new ManualAssessmentAttemptDto());
            return sheet;
        });
        when(setRepository.findById(any())).thenAnswer(call -> Optional.ofNullable(sets.get(call.<String>getArgument(0))));
        when(mappingRepository.findByAssessmentIdAndInstituteId(any(), any()))
                .thenAnswer(call -> Optional.ofNullable(TEST.equals(call.getArgument(0))
                        ? mappings.get(call.<String>getArgument(1)) : null));
        when(mappingRepository.findByAssessmentIdOrderByCreatedAtAscIdAsc(any()))
                .thenAnswer(call -> TEST.equals(call.getArgument(0)) ? List.copyOf(mappings.values()) : List.of());
        // An attempt is an institute's by its registration or by the test's mapping; unknown ids are ignored.
        when(records.refusal(any(), any(), any())).thenAnswer(call -> {
            String institute = call.getArgument(0);
            AssessmentInstituteGuard.Claim named = call.getArgument(2);
            boolean foreign = named.attempts().stream().map(attempts::get).filter(Objects::nonNull)
                    .anyMatch(attempt -> !Objects.equals(attempt.getRegistration().getInstituteId(), institute)
                            && !mappings.containsKey(institute));
            return foreign ? "attempt_not_in_institute" : null;
        });

        status.studentAttemptRepository = attemptRepository;
        status.announcementService = announcements;
        status.studentAttemptService = attemptService;
        status.attemptDataParserService = parser;
        status.learnerAssessmentAttemptStartManager = sections;
        status.restartAssessmentService = restartService;
        status.examInterfaceService = examInterface;
        status.aiEvaluationSubmissionEnqueuer = aiEvaluation;
        status.assessmentLLMAnalyticsService = analytics;
        status.assessmentWorkflowEventPublisher = events;
        status.typedAnswerEvaluation = answers;
        status.storedPaperMarksJob = storedMarks;

        manual.studentAttemptService = attemptService;
        manual.questionWiseMarksService = questionMarks;
        manual.assessmentSetMappingRepository = setRepository;
        manual.assessmentInstituteMappingRepository = mappingRepository;

        starting.studentAttemptRepository = attemptRepository;
        starting.translationService = translation;

        AssessmentInternalUserDetailsService fromRegistrations = new AssessmentInternalUserDetailsService();
        ReflectionTestUtils.setField(fromRegistrations, "assessmentUserRegistrationRepository", registrations);
        UserDetailsService fromAccounts = name -> {
            CustomUserDetails account = accounts.get(name);
            if (account == null) {
                throw new UsernameNotFoundException("User not found");
            }
            return account;
        };
        ReflectionTestUtils.setField(filter, "assessmentInternalUserDetailsService", fromRegistrations);
        ReflectionTestUtils.setField(filter, "userDetailsService", fromAccounts);
        ReflectionTestUtils.setField(filter, "jwtService", tokens);
        ReflectionTestUtils.setField(filter, "userActivityTrackingService", activity);
        ReflectionTestUtils.setField(filter, "userActivityRepository", activityRepository);

        collaborators.put("registrations", registrations);
        collaborators.put("attempts", attemptRepository);
        collaborators.put("announcements", announcements);
        collaborators.put("attemptService", attemptService);
        collaborators.put("parser", parser);
        collaborators.put("sections", sections);
        collaborators.put("restart", restartService);
        collaborators.put("examInterface", examInterface);
        collaborators.put("aiEvaluation", aiEvaluation);
        collaborators.put("answers", answers);
        collaborators.put("storedMarks", storedMarks);
        collaborators.put("analytics", analytics);
        collaborators.put("events", events);
        collaborators.put("questionMarks", questionMarks);
        collaborators.put("sets", setRepository);
        collaborators.put("mappings", mappingRepository);
        collaborators.put("translation", translation);
        collaborators.put("records", records);
        collaborators.put("roles", roles);
        collaborators.put("activity", activity);
        collaborators.put("activityRepository", activityRepository);
        collaborators.put("token", tokens);
    }

    /** A collection the persistence layer loads on first use: reading it here is an error. */
    @SuppressWarnings("unchecked")
    private static <T> Set<T> notLoaded() {
        return (Set<T>) Proxy.newProxyInstance(AttemptRoutes.class.getClassLoader(), new Class<?>[] {Set.class},
                (proxy, method, arguments) -> {
                    throw new AssertionError("a collection that is not loaded was read: " + method.getName());
                });
    }

    /** Puts things back the way the next test class expects them. */
    void close() {
        ruleBefore.install();
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    // ---- the rules ----

    void ownerRule(String mode) {
        ownerRule(mode, "allow");
    }

    void ownerRule(String mode, String nameOnOwnRow) {
        new AttemptOwnerRule(mode, nameOnOwnRow, new AssessmentInstituteGuard("enforce", roles, records), records)
                .install();
    }

    void afterHandIn(String mode) {
        ReflectionTestUtils.setField(status, "attemptAfterHandIn", later.rule(mode));
    }

    // ---- what the database holds ----

    /** A registration row for the test; each one is newer than the rows before it. */
    AssessmentUserRegistration row(String id, String username, String userId, String institute) {
        AssessmentUserRegistration row = new AssessmentUserRegistration();
        row.setId(id);
        row.setUsername(username);
        row.setUserId(userId);
        row.setInstituteId(institute);
        row.setAssessment(assessment);
        row.setCreatedAt(new Date(created++));
        row.setStudentAttempts(notLoaded());
        row.setAssessmentRegistrationCustomFieldResponseList(notLoaded());
        rows.add(row);
        return row;
    }

    /** An attempt of a row: started ten minutes ago with sixty minutes, holding {@link #SAVED}. */
    StudentAttempt attempt(String id, AssessmentUserRegistration own, String status) {
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId(id);
        attempt.setRegistration(own);
        attempt.setStatus(status);
        attempt.setAttemptData(SAVED);
        attempt.setStartTime(new Date(System.currentTimeMillis() - 600_000));
        attempt.setMaxTime(60);
        attempts.put(id, attempt);
        return attempt;
    }

    /** An account as the user lookup finds it for the institute of the header, with its authorities there. */
    void account(String institute, String username, String userId, String... authorities) {
        User user = new User();
        user.setId(userId);
        user.setUsername(username);
        accounts.put(institute + "@" + username, new CustomUserDetails(user, institute, List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
            }
        });
    }

    AssessmentSetMapping set(String id, Assessment of) {
        AssessmentSetMapping set = new AssessmentSetMapping();
        set.setId(id);
        set.setAssessment(of);
        sets.put(id, set);
        return set;
    }

    /** The test's mapping to an institute, with the evaluation setting given as JSON. */
    void mapping(String institute, String evaluationSetting) {
        AssessmentInstituteMapping mapping = new AssessmentInstituteMapping();
        mapping.setId("mapping-" + institute);
        mapping.setAssessment(assessment);
        mapping.setInstituteId(institute);
        mapping.setEvaluationSetting(evaluationSetting);
        mappings.put(institute, mapping);
    }

    /** What the database would hold of an attempt after the request. */
    static String stored(StudentAttempt attempt) {
        return "status=" + attempt.getStatus() + " attempt_data=" + attempt.getAttemptData() + " submit_data="
                + attempt.getSubmitData() + " handed_in=" + (attempt.getSubmitTime() != null) + " result="
                + attempt.getResultStatus() + " set="
                + (attempt.getAssessmentSetMapping() == null ? null : attempt.getAssessmentSetMapping().getId())
                + " evaluators=" + attempt.getCommaSeparatedEvaluatorUserIds();
    }

    // ---- a request ----

    /** A token signed by the service for this user id and username; a null id leaves the claim out. */
    static String token(String userId, String username) {
        long now = System.currentTimeMillis();
        Map<String, Object> claims = userId == null ? Map.of() : Map.of("user", userId);
        return Jwts.builder().setClaims(claims).setSubject(username).setIssuedAt(new Date(now))
                .setExpiration(new Date(now + 600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(JwtService.secretKey)), SignatureAlgorithm.HS256)
                .compact();
    }

    String update(String token, String clientId, String attemptId) {
        return send("status/update", token, clientId, user -> answer(status.updateLearnerStatus(user, TEST, attemptId,
                new AssessmentAttemptUpdateRequest(SENT, null))));
    }

    String submit(String token, String clientId, String attemptId) {
        return send("status/submit", token, clientId, user -> answer(status.submitAssessment(user, TEST, attemptId,
                new AssessmentAttemptUpdateRequest(SENT, null))));
    }

    String restart(String token, String clientId, String attemptId) {
        return send("status/restart", token, clientId, user -> answer(status.restartAssessment(user, TEST, attemptId,
                new AssessmentAttemptUpdateRequest(SENT, null))));
    }

    String start(String token, String clientId, String attemptId) {
        StartAssessmentRequest request = new StartAssessmentRequest();
        request.setAssessmentId(TEST);
        request.setAttemptId(attemptId);
        return send("assessment-start-assessment", token, clientId,
                user -> "200 started " + starting.startAssessment(user, request).getBody().getAttemptId());
    }

    String submitSheet(String token, String clientId, String attemptId, String institute, String setId) {
        return send("manual-status/submit", token, clientId, user -> answer(manual.submitManualAssessment(user, TEST,
                attemptId, new AssessmentAttemptUpdateRequest(SENT, setId), institute)));
    }

    private static String answer(ResponseEntity<?> response) {
        Object body = response.getBody();
        if (body instanceof LearnerUpdateStatusResponse saved) {
            return response.getStatusCode().value() + " saved max_time_minutes=" + saved.getMaxTimeMinutes()
                    + " announcements=" + saved.getAnnouncements() + " duration=" + saved.getDuration() + " control="
                    + saved.getControl();
        }
        if (body instanceof AssessmentRestartResponse reopened) {
            return response.getStatusCode().value() + " reopened attempt_data=" + reopened.getAttemptDataJson();
        }
        return response.getStatusCode().value() + " " + body;
    }

    /**
     * One request: through the filter, then to the route as the caller the filter built. The answer
     * is the status and body, or the error the route ends with, or what the filter did instead.
     */
    private String send(String path, String token, String clientId, Function<CustomUserDetails, String> route) {
        collaborators.values().forEach(mock -> clearInvocations(mock));
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", BASE + path);
        request.setServletPath(BASE + path);
        request.addHeader("Authorization", "Bearer " + token);
        if (clientId != null) {
            request.addHeader("clientId", clientId);
        }
        // What the app also sends, and what nothing may be decided on: it is not signed.
        request.addHeader("X-User-Id", "u-bob");
        String[] answer = new String[1];
        FilterChain chain = (servletRequest, servletResponse) -> {
            CustomUserDetails user = (CustomUserDetails) servletRequest.getAttribute("user");
            if (user == null) {
                answer[0] = "filter: not signed in";
                return;
            }
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes((HttpServletRequest) servletRequest));
            try {
                answer[0] = route.apply(user);
            } catch (RuntimeException e) {
                answer[0] = e.getClass().getSimpleName() + ": " + e.getMessage();
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
        };
        try {
            filter.doFilter(request, new MockHttpServletResponse(), chain);
        } catch (Exception e) {
            answer[0] = "filter: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        return answer[0];
    }

    // ---- what the last request reached ----

    /** Every call the last request made behind the filter and the managers, counted by collaborator and method. */
    Map<String, Integer> calls() {
        Map<String, Integer> counted = new TreeMap<>();
        collaborators.forEach((name, mock) -> {
            for (Invocation invocation : mockingDetails(mock).getInvocations()) {
                String method = invocation.getMethod().getName();
                if (mock == tokens) {
                    // One reading of the token's claims is one check of its signature.
                    if (method.equals("extractClaim")) {
                        counted.merge("token.read", 1, Integer::sum);
                    }
                } else {
                    counted.merge(name + "." + method, 1, Integer::sum);
                }
            }
        });
        return counted;
    }

    /**
     * What the last request read of the test's mappings, in the order it was read: the institute
     * whose mapping was asked for, or {@link #EVERY_MAPPING}.
     */
    List<String> mappingReads() {
        return mockingDetails(mappingRepository).getInvocations().stream()
                .sorted(Comparator.comparingInt(Invocation::getSequenceNumber))
                .map(invocation -> invocation.getArguments().length == 2
                        ? String.valueOf(invocation.<Object>getArgument(1)) : EVERY_MAPPING).toList();
    }

    /** The calls of the last request that store or queue something, in the order they were made. */
    List<String> effects() {
        Map<String, Object> writers = new LinkedHashMap<>();
        for (String name : List.of("attempts", "attemptService", "storedMarks", "restart", "events", "analytics",
                "aiEvaluation", "questionMarks")) {
            writers.put(name, collaborators.get(name));
        }
        Map<Integer, String> ordered = new TreeMap<>();
        writers.forEach((name, mock) -> {
            for (Invocation invocation : mockingDetails(mock).getInvocations()) {
                String method = invocation.getMethod().getName();
                if (!Objects.equals(method, "findById") && !Objects.equals(method, "getStudentAttemptById")
                        && !Objects.equals(method, "validateAndCreateManualAttemptJsonObject")) {
                    ordered.put(invocation.getSequenceNumber(), name + "." + method);
                }
            }
        });
        return new ArrayList<>(ordered.values());
    }
}
