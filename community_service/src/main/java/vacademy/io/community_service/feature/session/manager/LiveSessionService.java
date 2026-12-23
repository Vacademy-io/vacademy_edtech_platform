package vacademy.io.community_service.feature.session.manager;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.util.HtmlUtils;

import vacademy.io.common.core.utils.DateUtil;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.OptionDTO;
import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.presentation.dto.question.QuestionDTO;
import vacademy.io.community_service.feature.presentation.manager.PresentationCrudManager;
import vacademy.io.community_service.feature.presentation.util.AnswerKeySanitizer;
import vacademy.io.community_service.feature.session.dto.admin.*;
import vacademy.io.community_service.feature.session.dto.participant.MarkResponseRequestDto;
import vacademy.io.community_service.feature.session.dto.participant.ParticipantResponseDto;
import vacademy.io.community_service.feature.session.dto.participant.SubmittedResponseDataDto;
import vacademy.io.community_service.feature.session.entity.LiveSessionRecord;
import vacademy.io.community_service.feature.session.util.JsonUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class LiveSessionService {
    private static final Logger log = LoggerFactory.getLogger(LiveSessionService.class);
    /** One shared, thread-safe mapper (was a new ObjectMapper per call). */
    private static final ObjectMapper MAPPER = AnswerKeySanitizer.MAPPER;

    private static final long SESSION_EXPIRY_MS = 24 * 60 * 60 * 1000; // 24 hours
    private static final long HEARTBEAT_TIMEOUT_MS = 60000; // 60 seconds
    /** A name heard from this recently (client heartbeat every 30 s) is in use and can't be taken over. */
    static final long NAME_HOLD_MS = 45_000;
    /** Answers sent this long before the presenter moved on still count (network in flight). */
    static final long MOVE_GRACE_MS = 3_000;
    private static final long TEACHER_RESPONSE_UPDATE_DEBOUNCE_MS = 10000; // 10 seconds
    private static final long PARTICIPANT_WORD_CLOUD_DEBOUNCE_MS = 3000; // 3 seconds
    private static final long PARTICIPANT_LIST_DEBOUNCE_MS = 2000; // at most one list push per session per 2 s
    private static final long LEADERBOARD_LIVE_CACHE_MS = 3000;
    private static final long LEADERBOARD_DB_CACHE_MS = 60_000;
    static final int MAX_USERNAME_LENGTH = 60;
    static final int MAX_TRANSCRIPT_CHARS = 60_000;

    static final String NAME_TAKEN = "This name is in use in this session right now. Choose a different name, or if it is you on another device, close it there and try again in a minute.";
    static final String QUESTION_CLOSED = "This question is no longer open.";
    static final String RESULTS_AFTER_END = "Results are available after the session ends.";
    static final String SESSION_NOT_FOUND = "Session not found";
    static final String NOT_JOINED = "You are not part of this session. Please join again.";
    static final String SESSION_REPLACED_MESSAGE = "You opened this session in another tab or device.";

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,6}$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]*>");

    private final Map<String, LiveSessionDto> sessions = new ConcurrentHashMap<>();
    private final Map<String, String> inviteCodeToSessionId = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Long>> sessionParticipantHeartbeats = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeatMonitor = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledExecutorService sessionCleanupScheduler = Executors.newSingleThreadScheduledExecutor();

    private final ScheduledExecutorService teacherResponseUpdateNotifier = Executors.newSingleThreadScheduledExecutor();
    private final Map<String, Map<String, Long>> pendingTeacherNotifications = new ConcurrentHashMap<>(); // sessionId
                                                                                                          // -> slideId
                                                                                                          // ->
                                                                                                          // lastUpdateTime
    // sessionId -> slideIds whose participant word cloud changed since the last broadcast
    private final Map<String, Set<String>> pendingWordCloudBroadcasts = new ConcurrentHashMap<>();
    // sessionIds whose participant list changed since the last push to the presenter
    private final Set<String> pendingParticipantPushes = ConcurrentHashMap.newKeySet();
    // sessionId -> last computed leaderboard (dropped on every new response)
    private final Map<String, CachedLeaderboard> leaderboardCache = new ConcurrentHashMap<>();
    // sessionIds whose result emails were already started; a retry does not send them again
    private final Map<String, Boolean> notificationsStarted = new ConcurrentHashMap<>();

    private record CachedLeaderboard(List<LeaderboardEntryDto> entries, long computedAt, boolean fromDb,
            long responseVersion, boolean computedWhenFinished) {
    }

    /** A question's answer key, parsed once per evaluation pass. */
    private record AnswerKey(String type, Set<String> correctOptionIds, String answer, List<BigDecimal> numericAnswers) {
        boolean isMcq() {
            return "MCQS".equals(type) || "MCQM".equals(type);
        }

        /** An MCQ with no correct option is a poll: never graded. */
        boolean isGradedMcq() {
            return isMcq() && !correctOptionIds.isEmpty();
        }
    }

    @Autowired
    PresentationCrudManager presentationCrudManager;

    @Autowired
    NotificationService notificationService;

    @Autowired
    LiveSessionSummaryAiService liveSessionSummaryAiService;

    @Autowired
    LiveSessionPersistenceService persistenceService;

    @Autowired
    @Qualifier("broadcastExecutor")
    private ExecutorService broadcastExecutor;

    public LiveSessionService() {
        heartbeatMonitor.scheduleAtFixedRate(this::checkInactiveParticipants, 0, 15, TimeUnit.SECONDS);
        sessionCleanupScheduler.scheduleAtFixedRate(this::cleanupExpiredSessions, 0, 1, TimeUnit.HOURS);
        teacherResponseUpdateNotifier.scheduleAtFixedRate(this::processPendingTeacherNotifications,
                TEACHER_RESPONSE_UPDATE_DEBOUNCE_MS, // Initial delay
                TEACHER_RESPONSE_UPDATE_DEBOUNCE_MS, // Period
                TimeUnit.MILLISECONDS);
        teacherResponseUpdateNotifier.scheduleAtFixedRate(this::processPendingWordCloudBroadcasts,
                PARTICIPANT_WORD_CLOUD_DEBOUNCE_MS, PARTICIPANT_WORD_CLOUD_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        teacherResponseUpdateNotifier.scheduleAtFixedRate(this::processPendingParticipantPushes,
                PARTICIPANT_LIST_DEBOUNCE_MS, PARTICIPANT_LIST_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * Pushes the latest word cloud of each changed open-ended slide to all participants,
     * at most once per debounce window, so every response doesn't fan out to every student.
     */
    private void processPendingWordCloudBroadcasts() {
        try {
            for (Map.Entry<String, Set<String>> entry : pendingWordCloudBroadcasts.entrySet()) {
                String sessionId = entry.getKey();
                LiveSessionDto session = sessions.get(sessionId);
                if (session == null || session.getStudentEmitters() == null
                        || session.getStudentEmitters().isEmpty()) {
                    // Nobody to push to; late joiners load the cloud via the GET endpoint.
                    pendingWordCloudBroadcasts.remove(sessionId);
                    continue;
                }
                // Remove each slide id before building, so a response landing mid-build re-queues it
                // instead of being lost in a set that was already taken off the map.
                for (String slideId : new ArrayList<>(entry.getValue())) {
                    if (!entry.getValue().remove(slideId)) {
                        continue;
                    }
                    Map<String, Object> payload = buildWordCloud(session, slideId);
                    if (payload == null) {
                        continue;
                    }
                    final Map<String, SseEmitter> snapshot = new HashMap<>(session.getStudentEmitters());
                    broadcastExecutor.submit(() -> {
                        for (SseEmitter emitter : snapshot.values()) {
                            try {
                                emitter.send(SseEmitter.event().name("word_cloud_update")
                                        .id(UUID.randomUUID().toString()).data(payload));
                            } catch (IllegalStateException | IOException e) {
                                // Emitter already closed — its completion handler removes it.
                            }
                        }
                    });
                }
            }
        } catch (Exception e) {
            // Never let an exception kill the scheduled task.
            log.error("Error broadcasting participant word cloud", e);
        }
    }

    /**
     * Anonymous word cloud for an open-ended slide (LONG_ANSWER / ONE_WORD), or null when
     * the slide isn't one of those types or the session isn't in memory. One answer per
     * participant: their latest attempt.
     */
    private Map<String, Object> buildWordCloud(LiveSessionDto session, String slideId) {
        if (session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            return null;
        }
        PresentationSlideDto slide = session.getSlides().getAddedSlides().stream()
                .filter(s -> slideId.equals(s.getId())).findFirst().orElse(null);
        if (slide == null || slide.getAddedQuestion() == null
                || !WordCloudAggregator.isParticipantCloudType(slide.getAddedQuestion().getQuestionType())) {
            return null;
        }
        Map<String, String> latestByUser = new LinkedHashMap<>();
        for (ParticipantResponseDto r : responsesSnapshot(session, slideId)) {
            if (r.getResponseData() != null) {
                latestByUser.put(r.getUsername(), r.getResponseData().getTextAnswer());
            }
        }
        return WordCloudAggregator.build(slideId, new ArrayList<>(latestByUser.values()));
    }

    /** Current word cloud for participants who load or reload the slide mid-question. */
    public Map<String, Object> getParticipantWordCloud(String sessionId, String slideId) {
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        Map<String, Object> payload = buildWordCloud(session, slideId);
        return payload != null ? payload : WordCloudAggregator.build(slideId, Collections.emptyList());
    }

    private void processPendingTeacherNotifications() {
        try {
            pendingTeacherNotifications.forEach((sessionId, slideUpdates) -> {
                LiveSessionDto session = sessions.get(sessionId);
                if (session == null || session.getTeacherEmitter() == null || slideUpdates.isEmpty()) {
                    pendingTeacherNotifications.remove(sessionId); // Clean up if session gone or no updates
                    return;
                }

                slideUpdates.forEach((slideId, lastUpdateTime) -> {
                    SseEmitter teacher = session.getTeacherEmitter();
                    if (teacher != null) {
                        try {
                            SseEmitter.SseEventBuilder event = SseEmitter.event().name("slide_response_updated")
                                    .id(UUID.randomUUID().toString()).data(Map.of("session_id", sessionId, "slide_id",
                                            slideId, "last_updated_at", lastUpdateTime));
                            teacher.send(event);
                            log.debug("Sent slide_response_updated to presenter, session {} slide {}", sessionId,
                                    slideId);
                        } catch (Exception e) {
                            log.debug("Could not send slide_response_updated to presenter, session {}: {}", sessionId,
                                    e.getMessage());
                        }
                    }
                });
                slideUpdates.clear(); // Clear processed updates for this session
            });
            // Remove sessions that have no more pending updates
            pendingTeacherNotifications.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        } catch (Exception e) {
            log.error("Error notifying presenters about new responses", e);
        }
    }

    private void scheduleTeacherResponseUpdateNotification(String sessionId, String slideId) {
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null || session.getTeacherEmitter() == null) {
            return;
        }
        // Store the latest update time for this slide in this session
        pendingTeacherNotifications.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>()).put(slideId,
                System.currentTimeMillis());
    }

    private void checkInactiveParticipants() {
        try {
            long currentTime = System.currentTimeMillis();
            sessionParticipantHeartbeats.forEach((sessionId, participants) -> {
                LiveSessionDto session = sessions.get(sessionId);
                if (session == null) {
                    sessionParticipantHeartbeats.remove(sessionId);
                    return;
                }
                List<String> inactiveUsers = new ArrayList<>();
                participants.forEach((username, lastHeartbeat) -> {
                    if (currentTime - lastHeartbeat > HEARTBEAT_TIMEOUT_MS) {
                        inactiveUsers.add(username);
                    }
                });
                if (!inactiveUsers.isEmpty()) {
                    inactiveUsers.forEach(username -> updateParticipantStatus(session, username, "INACTIVE"));
                    inactiveUsers.forEach(participants::remove); // Remove from heartbeat tracking
                }
            });
        } catch (Exception e) {
            log.error("Error checking inactive participants", e);
        }
    }

    public void recordHeartbeat(String sessionId, String username, String participantToken) {
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            // Ended or unknown: the stream and get-updated-details report that.
            return;
        }
        ParticipantDto participant = authorizedParticipant(session, username, participantToken);
        if (participant == null) {
            if (!StringUtils.hasText(participantToken)) {
                return; // older app: a heartbeat for an unknown name was ignored before, not refused
            }
            throw new VacademyException(NOT_JOINED);
        }
        String name = participant.getUsername();
        sessionParticipantHeartbeats.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>()).put(name,
                System.currentTimeMillis());
        if (participant.getStatus() == null || "INACTIVE".equals(participant.getStatus())) {
            updateParticipantStatus(session, name, "ACTIVE");
        }
    }

    public LiveSessionDto createSession(CreateSessionDto createSessionDto) {
        LiveSessionDto session = new LiveSessionDto();
        session.setSessionId(UUID.randomUUID().toString());
        if (session.getStudentEmitters() == null) {
            session.setStudentEmitters(new ConcurrentHashMap<>());
        }
        session.setCanJoinInBetween(createSessionDto.getCanJoinInBetween());
        session.setAllowLearnerHandRaise(createSessionDto.getAllowLearnerHandRaise());
        session.setIsSessionRecorded(createSessionDto.getIsSessionRecorded());
        session.setAllowChat(createSessionDto.getAllowChat());
        session.setDefaultSecondsForQuestion(createSessionDto.getDefaultSecondsForQuestion());
        session.setShowResultsAtLastSlide(createSessionDto.getShowResultsAtLastSlide());
        session.setStudentAttempts(createSessionDto.getStudentAttempts());
        session.setPointsPerCorrectAnswer(createSessionDto.getPointsPerCorrectAnswer());
        session.setNegativeMarkingEnabled(createSessionDto.getNegativeMarkingEnabled());
        session.setNegativeMarksPerWrongAnswer(createSessionDto.getNegativeMarksPerWrongAnswer());
        session.setInviteCode(generateInviteCode());
        session.setCreateSessionDto(createSessionDto);
        session.setSessionStatus("INIT");
        session.setCreationTime(new Date(System.currentTimeMillis()));
        session.setSlides(getLinkedPresentation(createSessionDto));
        if ("PRESENTATION".equals(createSessionDto.getSource())) {
            session.setInstituteId(presentationCrudManager.getPresentationInstituteId(createSessionDto.getSourceId()));
        }
        sessions.put(session.getSessionId(), session);
        inviteCodeToSessionId.put(session.getInviteCode(), session.getSessionId());

        // Async DB persist
        LiveSessionRecord record = LiveSessionRecord.builder()
                .id(session.getSessionId())
                .presentationId(createSessionDto.getSourceId())
                .presentationTitle(session.getSlides() != null ? session.getSlides().getTitle() : null)
                .inviteCode(session.getInviteCode())
                .status(session.getSessionStatus())
                .canJoinInBetween(session.getCanJoinInBetween())
                .showResultsAtLastSlide(session.getShowResultsAtLastSlide())
                .defaultSecondsForQuestion(session.getDefaultSecondsForQuestion())
                .studentAttempts(session.getStudentAttempts())
                .pointsPerCorrectAnswer(session.getPointsPerCorrectAnswer())
                .negativeMarkingEnabled(session.getNegativeMarkingEnabled())
                .negativeMarksPerWrongAnswer(session.getNegativeMarksPerWrongAnswer())
                .totalMcqSlides(countGradedMcqSlides(session))
                .createdAt(session.getCreationTime())
                .build();
        persistenceService.asyncSaveSession(record);

        return session;
    }

    /** Institute of the session's deck, for the key-less (v1) presenter check. Null when unknown. */
    public String getSessionInstituteId(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        LiveSessionDto session = sessions.get(sessionId);
        String presentationId;
        if (session != null) {
            if (session.getInstituteId() != null) {
                return session.getInstituteId();
            }
            presentationId = session.getCreateSessionDto() != null ? session.getCreateSessionDto().getSourceId() : null;
        } else {
            presentationId = persistenceService.findSession(sessionId).map(LiveSessionRecord::getPresentationId)
                    .orElse(null);
        }
        return presentationCrudManager.getPresentationInstituteId(presentationId);
    }

    private int countGradedMcqSlides(LiveSessionDto session) {
        int count = 0;
        if (session.getSlides() != null && session.getSlides().getAddedSlides() != null) {
            for (PresentationSlideDto slide : session.getSlides().getAddedSlides()) {
                if (slide.getAddedQuestion() != null && answerKey(slide.getAddedQuestion()).isGradedMcq()) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int totalSlides(LiveSessionDto session) {
        return (session.getSlides() != null && session.getSlides().getAddedSlides() != null)
                ? session.getSlides().getAddedSlides().size()
                : 0;
    }

    /**
     * The CURRENT_SLIDE event body. Read under the session lock so index, start time and seq
     * always belong together. serverTime is set again at each send.
     */
    private Map<String, Object> currentSlidePayload(LiveSessionDto session) {
        Map<String, Object> payload = new HashMap<>();
        synchronized (session) {
            payload.put("type", "CURRENT_SLIDE");
            payload.put("currentSlideIndex", session.getCurrentSlideIndex());
            payload.put("totalSlides", totalSlides(session));
            payload.put("slideStartTimestamp",
                    session.getSlideStartTimestamp() != null ? session.getSlideStartTimestamp() : 0L);
            payload.put("defaultSecondsForQuestion",
                    session.getDefaultSecondsForQuestion() != null ? session.getDefaultSecondsForQuestion() : 0);
            payload.put("seq", session.getSlideSeq().get());
        }
        payload.put("serverTime", System.currentTimeMillis());
        return payload;
    }

    /**
     * Sends the current slide information to all active student emitters for a
     * session.
     * Handles potential errors when sending to individual emitters (e.g., if an
     * emitter is already completed).
     */
    private void sendSlideToStudents(LiveSessionDto session, Map<String, Object> payload) {
        if (!"LIVE".equals(session.getSessionStatus()) || session.getCurrentSlideIndex() == null
                || session.getStudentEmitters() == null || session.getStudentEmitters().isEmpty()) {
            return;
        }

        // Snapshot the current emitter map so the broadcast thread works on a stable
        // set even if students reconnect mid-broadcast.
        final Map<String, SseEmitter> snapshot = new HashMap<>(session.getStudentEmitters());

        // Dispatch to broadcastExecutor so the teacher's HTTP request thread returns
        // immediately (critical at 1000+ students where sequential iteration ≈ 1 sec).
        // Moves can still arrive out of order across pool threads; clients drop a lower seq.
        broadcastExecutor.submit(() -> {
            for (Map.Entry<String, SseEmitter> entry : snapshot.entrySet()) {
                try {
                    Map<String, Object> data = new HashMap<>(payload);
                    data.put("serverTime", System.currentTimeMillis());
                    entry.getValue().send(SseEmitter.event()
                            .name("session_event_learner")
                            .id(UUID.randomUUID().toString())
                            .data(data));
                } catch (IllegalStateException | IOException e) {
                    // Emitter already closed — its onCompletion/onError handler removes it from the map.
                }
            }
        });
    }

    private static void sendEndedAndComplete(SseEmitter emitter) {
        try {
            emitter.send(SseEmitter.event().name("session_event_learner").id(UUID.randomUUID().toString())
                    .data(Map.of("type", "SESSION_STATUS", "status", "ENDED", "message", "Session has ended.")));
        } catch (Exception ignored) {
            // emitter might be dead
        }
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // already completed
        }
    }

    /**
     * @param onClose extra work for the caller (e.g. cancel its heartbeat), run once when this
     *                emitter completes, times out or fails, or right away when it is refused.
     *                Spring keeps one callback per event, so both jobs share these callbacks.
     */
    public void addStudentEmitter(String sessionId, SseEmitter emitter, String username, String participantToken,
            Runnable onClose) {
        Runnable callerCleanup = onClose != null ? onClose : () -> {
        };
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            callerCleanup.run();
            if (persistenceService.findSession(sessionId).isPresent()) {
                // Known in the DB but gone from memory: it ended (or the pod restarted).
                sendEndedAndComplete(emitter);
            } else {
                emitter.completeWithError(new VacademyException(SESSION_NOT_FOUND));
            }
            return;
        }
        if ("FINISHED".equals(session.getSessionStatus())) {
            callerCleanup.run();
            sendEndedAndComplete(emitter);
            return;
        }

        ParticipantDto participant = authorizedParticipant(session, username, participantToken);
        if (participant == null) {
            callerCleanup.run();
            // A named event, not completeWithError: a browser EventSource cannot read an error
            // body, so it would just keep reconnecting.
            try {
                emitter.send(SseEmitter.event().name("not_joined").id(UUID.randomUUID().toString())
                        .data(Map.of("message", NOT_JOINED)));
            } catch (Exception ignored) {
                // emitter might be dead
            }
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // already completed
            }
            return;
        }
        final String name = participant.getUsername();

        if (session.getStudentEmitters() == null) {
            session.setStudentEmitters(new ConcurrentHashMap<>());
        }

        Runnable studentEmitterCleanup = () -> {
            callerCleanup.run();
            // Conditional remove: only remove if this exact emitter instance is still stored
            // (prevents removing a newer emitter placed by a reconnect).
            boolean removed = session.getStudentEmitters().remove(name, emitter);
            log.debug("Student emitter closed in session {} (removed={}, remaining={})", sessionId, removed,
                    session.getStudentEmitters().size());
            // Participant status to INACTIVE is handled by checkInactiveParticipants if no
            // new heartbeat/connection.
        };
        emitter.onCompletion(studentEmitterCleanup);
        emitter.onTimeout(studentEmitterCleanup);
        emitter.onError(e -> {
            log.debug("Student emitter error in session {}: {}", sessionId, e.getMessage());
            studentEmitterCleanup.run();
        });

        // Atomically replace old emitter. complete() is called OUTSIDE the map lock to
        // avoid re-entrant ConcurrentHashMap bucket locking when the onCompletion
        // callback fires synchronously and calls map.remove().
        SseEmitter previousEmitter = session.getStudentEmitters().put(name, emitter);
        if (previousEmitter != null && previousEmitter != emitter) {
            try {
                previousEmitter.send(SseEmitter.event().name("session_replaced").id(UUID.randomUUID().toString())
                        .data(Map.of("message", SESSION_REPLACED_MESSAGE)));
            } catch (Exception ignored) {
                // old connection already gone
            }
            try {
                previousEmitter.complete();
            } catch (Exception ignored) {
                // already completed
            }
        }
        log.debug("Student emitter added in session {}. Total emitters: {}", sessionId,
                session.getStudentEmitters().size());

        updateParticipantStatus(session, name, "ACTIVE");
        sessionParticipantHeartbeats.computeIfAbsent(sessionId, k -> new ConcurrentHashMap<>()).put(name,
                System.currentTimeMillis());

        // Send current state (read after the emitter is in the map, so a concurrent move is
        // either seen here or broadcast to this emitter).
        try {
            if ("LIVE".equals(session.getSessionStatus()) && session.getCurrentSlideIndex() != null) {
                emitter.send(SseEmitter.event().name("session_event_learner").id(UUID.randomUUID().toString())
                        .data(currentSlidePayload(session)));
            } else {
                emitter.send(SseEmitter.event().name("session_event_learner").id(UUID.randomUUID().toString())
                        .data(Map.of("type", "SESSION_STATUS", "status", session.getSessionStatus(), "message",
                                "Waiting for session.")));
            }
        } catch (IOException | IllegalStateException e) {
            log.debug("Error sending initial state to a student in session {}: {}", sessionId, e.getMessage());
        }
    }

    private void updateParticipantStatus(LiveSessionDto session, String username, String status) {
        session.getParticipants().stream().filter(p -> p.getUsername().equals(username)).findFirst()
                .ifPresent(participant -> {
                    String oldStatus = participant.getStatus();
                    participant.setStatus(status);
                    if ("ACTIVE".equals(status) && participant.getJoinedAt() == null) {
                        participant.setJoinedAt(new Date());
                    }
                    if (!Objects.equals(oldStatus, status)) {
                        log.debug("Participant status {} -> {} in session {}", oldStatus, status,
                                session.getSessionId());
                        notifyTeacherAboutParticipants(session);
                    }
                });
    }

    public void updateQuizStats(String sessionId, String answer) {
        LiveSessionDto session = sessions.get(sessionId);
        if (session != null) {
            sendStatsToTeacher(session);
        } else {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
    }

    private String generateInviteCode() {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        Random random = new Random();
        String code;
        do {
            StringBuilder sb = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                sb.append(chars.charAt(random.nextInt(chars.length())));
            }
            code = sb.toString();
        } while (inviteCodeToSessionId.containsKey(code));
        return code;
    }

    // ---- participant identity ----

    private static String normalizeUsername(String username) {
        return username == null ? null : username.trim();
    }

    /** Case-insensitive, trimmed name match. */
    private static ParticipantDto findParticipant(LiveSessionDto session, String username) {
        String name = normalizeUsername(username);
        if (!StringUtils.hasText(name)) {
            return null;
        }
        for (ParticipantDto p : session.getParticipants()) {
            if (p.getUsername() != null && p.getUsername().equalsIgnoreCase(name)) {
                return p;
            }
        }
        return null;
    }

    /** A stream open or client heartbeat for this name within {@link #NAME_HOLD_MS}. */
    private boolean recentlySeen(String sessionId, String name) {
        Map<String, Long> seen = sessionParticipantHeartbeats.get(sessionId);
        Long last = seen == null || name == null ? null : seen.get(name);
        return last != null && System.currentTimeMillis() - last < NAME_HOLD_MS;
    }

    private static boolean tokenMatches(ParticipantDto participant, String token) {
        if (participant.getParticipantToken() == null || token == null) {
            return false;
        }
        return MessageDigest.isEqual(participant.getParticipantToken().getBytes(StandardCharsets.UTF_8),
                token.trim().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The joined participant, or null. A blank token comes from an older (cached) learner app that
     * never had one and is accepted as before; a token that is given but wrong is refused.
     */
    private static ParticipantDto authorizedParticipant(LiveSessionDto session, String username, String token) {
        ParticipantDto participant = findParticipant(session, username);
        if (participant == null) {
            return null;
        }
        if (!StringUtils.hasText(token)) {
            log.debug("Learner call without participant_token in session {} (older app)", session.getSessionId());
            return participant;
        }
        return tokenMatches(participant, token) ? participant : null;
    }

    private static ParticipantDto requireParticipant(LiveSessionDto session, String username, String token) {
        ParticipantDto participant = authorizedParticipant(session, username, token);
        if (participant == null) {
            throw new VacademyException(NOT_JOINED);
        }
        return participant;
    }

    // ---- learner-facing JSON ----

    /** The session as learners see it: answer keys stripped, plus server_time. */
    public ObjectNode learnerView(LiveSessionDto session) {
        ObjectNode node = MAPPER.valueToTree(session);
        AnswerKeySanitizer.stripPresentation(node.get("slides"));
        node.put("server_time", System.currentTimeMillis());
        return node;
    }

    private ObjectNode endedView(String sessionId, LiveSessionDto session) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("session_id", sessionId);
        node.put("session_status", "FINISHED");
        if (session != null && session.getSlides() != null) {
            node.set("slides", AnswerKeySanitizer.sanitizedPresentation(session.getSlides()));
        }
        node.put("server_time", System.currentTimeMillis());
        return node;
    }

    /**
     * Join. Names are trimmed and matched case-insensitively. A new name gets a
     * participant_token; an existing name needs that token back (a rejoin, allowed even when
     * joining mid-session is off).
     */
    public ObjectNode getDetailsSession(String inviteCode, ParticipantDto participantDto) {
        if (!StringUtils.hasText(inviteCode) || participantDto == null) {
            throw new VacademyException("Invalid invite code or participant details.");
        }
        String username = normalizeUsername(participantDto.getUsername());
        if (!StringUtils.hasText(username)) {
            throw new VacademyException("Please enter your name.");
        }
        if (username.length() > MAX_USERNAME_LENGTH) {
            throw new VacademyException("Name must be " + MAX_USERNAME_LENGTH + " characters or fewer.");
        }
        String code = inviteCode.trim().toUpperCase(Locale.ROOT);
        String sessionId = inviteCodeToSessionId.get(code);
        if (sessionId == null) {
            throw new VacademyException("Invalid invite code: " + code);
        }
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            inviteCodeToSessionId.remove(code);
            throw new VacademyException("Session not found for invite code: " + code);
        }
        if ("FINISHED".equals(session.getSessionStatus())) {
            throw new VacademyException("Session has already finished.");
        }

        ParticipantDto stored;
        synchronized (session) {
            ParticipantDto existing = findParticipant(session, username);
            if (existing != null) {
                if (!tokenMatches(existing, participantDto.getParticipantToken())) {
                    // Without the token: a learner on a new phone, a cleared browser or a dead
                    // phone. Same name = same person (and score), as before tokens existed, unless
                    // that name was heard from recently, which is someone else using it right now.
                    if (recentlySeen(sessionId, existing.getUsername())) {
                        throw new VacademyException(NAME_TAKEN);
                    }
                    existing.setParticipantToken(UUID.randomUUID().toString()); // old device's token stops working
                    log.debug("Participant {} rejoining session {} without its token (name was idle)",
                            existing.getUsername(), sessionId);
                }
                log.debug("Participant rejoining session {}. Old status: {}", sessionId, existing.getStatus());
                existing.setStatus("INIT"); // Will become ACTIVE on SSE stream
                stored = existing;
            } else {
                if (Boolean.FALSE.equals(session.getCanJoinInBetween()) && "LIVE".equals(session.getSessionStatus())) {
                    throw new VacademyException("Session is live and does not allow new participants.");
                }
                participantDto.setUsername(username);
                participantDto.setParticipantToken(UUID.randomUUID().toString());
                participantDto.setStatus("INIT");
                participantDto.setJoinedAt(new Date()); // Set initial join time
                session.getParticipants().add(participantDto);
                stored = participantDto;
                log.debug("New participant added to session {}", sessionId);
            }
        }
        notifyTeacherAboutParticipants(session); // Notify teacher about new/rejoining participant

        // Persist participant asynchronously (upsert handles rejoin case)
        persistenceService.asyncUpsertParticipant(session.getSessionId(), stored);

        ObjectNode view = learnerView(session);
        view.put("participant_token", stored.getParticipantToken());
        return view;
    }

    /** Debounced: the list goes out at most once per {@link #PARTICIPANT_LIST_DEBOUNCE_MS}. */
    private void notifyTeacherAboutParticipants(LiveSessionDto session) {
        if (session.getTeacherEmitter() != null) {
            pendingParticipantPushes.add(session.getSessionId());
        }
    }

    private void processPendingParticipantPushes() {
        try {
            for (String sessionId : new ArrayList<>(pendingParticipantPushes)) {
                pendingParticipantPushes.remove(sessionId);
                LiveSessionDto session = sessions.get(sessionId);
                if (session != null) {
                    sendParticipantsToTeacher(session);
                }
            }
        } catch (Exception e) {
            log.error("Error pushing participant lists to presenters", e);
        }
    }

    private void sendParticipantsToTeacher(LiveSessionDto session) {
        SseEmitter teacher = session.getTeacherEmitter();
        if (teacher != null) {
            try {
                SseEmitter.SseEventBuilder event = SseEmitter.event().name("participants")
                        .id(UUID.randomUUID().toString()).data(new ArrayList<>(session.getParticipants()));
                teacher.send(event);
            } catch (Exception e) { // Catch broadly as teacher emitter can also be stale
                log.debug("Error notifying presenter about participants for session {}: {}", session.getSessionId(),
                        e.getMessage());
            }
        }
    }

    public void clearPresenterEmitter(String sessionId) {
        LiveSessionDto session = sessions.get(sessionId);
        if (session != null) {
            SseEmitter emitter = session.getTeacherEmitter();
            if (emitter != null) {
                session.setTeacherEmitter(null);
                try {
                    emitter.complete(); // Attempt to gracefully complete
                } catch (Exception e) {
                    log.debug("Exception completing presenter emitter for session {}: {}", sessionId, e.getMessage());
                }
                log.debug("Presenter emitter cleared for session {}", sessionId);
            }
        }
    }

    /**
     * @param onClose as in {@link #addStudentEmitter}: the caller's extra close work, run from
     *                the same single callback per event.
     */
    public void setPresenterEmitter(String sessionId, SseEmitter emitter, boolean sendInitialState, Runnable onClose) {
        Runnable callerCleanup = onClose != null ? onClose : () -> {
        };
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            callerCleanup.run();
            emitter.completeWithError(new VacademyException(SESSION_NOT_FOUND));
            return;
        }

        Runnable presenterCleanup = () -> {
            callerCleanup.run();
            if (session.getTeacherEmitter() == emitter) { // Avoid clearing if a new one was set quickly
                session.setTeacherEmitter(null);
                log.debug("Presenter emitter closed for session {}", sessionId);
            }
        };
        emitter.onCompletion(presenterCleanup);
        emitter.onTimeout(presenterCleanup);
        emitter.onError(e -> {
            log.debug("Presenter emitter error for session {}: {}", sessionId, e.getMessage());
            presenterCleanup.run();
        });

        SseEmitter oldEmitter = session.getTeacherEmitter();
        session.setTeacherEmitter(emitter);
        if (oldEmitter != null && oldEmitter != emitter) {
            try {
                oldEmitter.complete();
            } catch (Exception e) {
                log.debug("Error completing old presenter emitter for session {}: {}", sessionId, e.getMessage());
            }
        }
        log.debug("Presenter emitter set for session {}", sessionId);

        if (sendInitialState) {
            sendParticipantsToTeacher(session);
            Map<String, Object> stateData = new HashMap<>();
            stateData.put("sessionStatus", session.getSessionStatus());
            stateData.put("currentSlideIndex", session.getCurrentSlideIndex());
            stateData.put("totalSlides", totalSlides(session));
            stateData.put("slideStartTimestamp", session.getSlideStartTimestamp());
            stateData.put("serverTime", System.currentTimeMillis());
            stateData.put("seq", session.getSlideSeq().get());
            try {
                emitter.send(SseEmitter.event().name("session_state_presenter").id(UUID.randomUUID().toString())
                        .data(stateData));
            } catch (IOException | IllegalStateException e) {
                log.debug("Error sending initial state to presenter for session {}: {}", sessionId, e.getMessage());
            }
        }
    }

    private AddPresentationDto getLinkedPresentation(CreateSessionDto presentation) {
        if ("PRESENTATION".equals(presentation.getSource())) {
            // Ensure presentationCrudManager.getPresentation().getBody() does not return
            // null if not found
            // or handle null appropriately
            ResponseEntity<AddPresentationDto> response = presentationCrudManager
                    .getPresentation(presentation.getSourceId());
            return (response != null) ? response.getBody() : null;
        }
        return null;
    }

    public LiveSessionDto startSession(StartPresentationDto startPresentationDto) {
        if (!StringUtils.hasText(startPresentationDto.getSessionId())) {
            throw new VacademyException("Invalid session ID");
        }
        LiveSessionDto session = sessions.get(startPresentationDto.getSessionId());
        if (session == null)
            throw new VacademyException(SESSION_NOT_FOUND);
        Map<String, Object> payload;
        synchronized (session) {
            if ("LIVE".equals(session.getSessionStatus()))
                throw new VacademyException("Session is already live");
            if ("FINISHED".equals(session.getSessionStatus()))
                throw new VacademyException("Session has already finished.");

            session.setSessionStatus("LIVE");
            session.setCurrentSlideIndex(0); // Start from the first slide
            session.setSlideStartTimestamp(System.currentTimeMillis());
            session.setStartTime(new Date(System.currentTimeMillis()));
            session.getSlideSeq().incrementAndGet();
            payload = currentSlidePayload(session);
        }
        sendSlideToStudents(session, payload); // Notify students about the first slide
        notifyTeacherAboutParticipants(session); // Update teacher

        persistenceService.asyncUpdateSessionStatus(session.getSessionId(), "LIVE", session.getStartTime(), null);

        return session;
    }

    public LiveSessionDto moveTo(StartPresentationDto startPresentationDto) {
        if (!StringUtils.hasText(startPresentationDto.getSessionId())) {
            throw new VacademyException("Invalid session ID");
        }
        LiveSessionDto session = sessions.get(startPresentationDto.getSessionId());
        if (session == null) {
            throw new VacademyException("Error Moving Session: Session not found");
        }
        Map<String, Object> payload;
        synchronized (session) {
            if (!"LIVE".equals(session.getSessionStatus())) {
                throw new VacademyException("Error Moving Session: Session is not live");
            }
            int targetIndex = startPresentationDto.getMoveTo();
            int totalSlides = totalSlides(session);
            if (targetIndex < 0 || targetIndex >= totalSlides) {
                throw new VacademyException(
                        "Invalid slide index: " + targetIndex + ". Must be between 0 and " + (totalSlides - 1));
            }
            long movedAt = System.currentTimeMillis();
            session.setPreviousSlideIndex(session.getCurrentSlideIndex());
            session.setPreviousSlideStartTimestamp(session.getSlideStartTimestamp());
            session.setPreviousSlideClosedAt(movedAt);
            session.setCurrentSlideIndex(targetIndex);
            session.setSlideStartTimestamp(movedAt);
            session.getSlideSeq().incrementAndGet();
            payload = currentSlidePayload(session);
        }
        sendSlideToStudents(session, payload);
        return session;
    }

    public LiveSessionDto finishSession(StartPresentationDto startPresentationDto) {
        LiveSessionDto session = sessions.get(startPresentationDto.getSessionId());
        if (session == null)
            throw new VacademyException("Error Finishing Session: Session not found");
        synchronized (session) {
            if ("FINISHED".equals(session.getSessionStatus())) {
                log.debug("Session {} is already finished.", session.getSessionId());
                return session;
            }
            session.setSessionStatus("FINISHED");
            session.setEndTime(new Date());
        }
        leaderboardCache.remove(session.getSessionId());

        if (session.getStudentEmitters() != null) {
            List<SseEmitter> emitters = new ArrayList<>(session.getStudentEmitters().values());
            session.getStudentEmitters().clear();
            emitters.forEach(LiveSessionService::sendEndedAndComplete);
        }

        SseEmitter teacher = session.getTeacherEmitter();
        if (teacher != null) {
            session.setTeacherEmitter(null);
            try {
                teacher.send(SseEmitter.event().name("session_state_presenter")
                        .id(UUID.randomUUID().toString()).data(Map.of("sessionStatus", "FINISHED")));
                teacher.complete();
            } catch (Exception e) {
                /* ignore */ }
        }

        sessionParticipantHeartbeats.remove(session.getSessionId());
        log.debug("Session {} finished.", session.getSessionId());

        persistenceService.asyncUpdateSessionStatus(session.getSessionId(), "FINISHED", null, session.getEndTime());

        return session;
    }

    public void cleanupExpiredSessions() {
        try {
            long currentTime = System.currentTimeMillis();
            sessions.entrySet().removeIf(entry -> {
                LiveSessionDto session = entry.getValue();
                boolean finished = "FINISHED".equals(session.getSessionStatus());
                boolean expired = session.getCreationTime().getTime() + SESSION_EXPIRY_MS < currentTime || finished;
                if (!expired) {
                    return false;
                }
                log.info("Cleaning up session {}{}", entry.getKey(), finished ? " (already finished)" : " (expired)");
                if (session.getStudentEmitters() != null) {
                    List<SseEmitter> emitters = new ArrayList<>(session.getStudentEmitters().values());
                    session.getStudentEmitters().clear();
                    emitters.forEach(LiveSessionService::sendEndedAndComplete);
                }
                SseEmitter teacher = session.getTeacherEmitter();
                if (teacher != null) {
                    session.setTeacherEmitter(null);
                    try {
                        teacher.complete();
                    } catch (Exception e) {
                        /* ignore */}
                }
                if (!finished) {
                    // Leaving memory means it is over: the DB row must not stay LIVE forever.
                    persistenceService.asyncMarkFinishedIfOpen(session.getSessionId(), new Date(currentTime));
                }
                inviteCodeToSessionId.remove(session.getInviteCode());
                sessionParticipantHeartbeats.remove(session.getSessionId());
                leaderboardCache.remove(session.getSessionId());
                notificationsStarted.remove(session.getSessionId());
                return true; // Remove from sessions map
            });
            // DB-backed leaderboards of sessions no longer in memory
            leaderboardCache.entrySet().removeIf(e -> e.getValue().fromDb()
                    && currentTime - e.getValue().computedAt() > LEADERBOARD_DB_CACHE_MS);
        } catch (Exception e) {
            log.error("Error cleaning up expired sessions", e);
        }
    }

    private void sendStatsToTeacher(LiveSessionDto session) {
        SseEmitter teacher = session.getTeacherEmitter();
        if (teacher != null) {
            try {
                List<ParticipantDto> participantInfo = session.getParticipants().stream()
                        .map(p -> new ParticipantDto(p.getUsername(), p.getStatus())) // Or more detailed stats
                        .collect(Collectors.toList());
                SseEmitter.SseEventBuilder event = SseEmitter.event().name("quiz_stats_update")
                        .id(UUID.randomUUID().toString()).data(participantInfo);
                teacher.send(event);
            } catch (Exception e) { // Catch broadly
                log.debug("Error sending quiz stats to presenter for session {}: {}", session.getSessionId(),
                        e.getMessage());
            }
        }
    }

    // ---- responses ----

    /** A copy of the slide's responses, safe to iterate while answers keep arriving. */
    private static List<ParticipantResponseDto> responsesSnapshot(LiveSessionDto session, String slideId) {
        List<ParticipantResponseDto> list = session.getSlideResponses().get(slideId);
        if (list == null) {
            return Collections.emptyList();
        }
        synchronized (list) {
            return new ArrayList<>(list);
        }
    }

    private static PresentationSlideDto currentSlide(LiveSessionDto session) {
        Integer index = session.getCurrentSlideIndex();
        if (index == null || session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            return null;
        }
        List<PresentationSlideDto> slides = session.getSlides().getAddedSlides();
        return index >= 0 && index < slides.size() ? slides.get(index) : null;
    }

    /**
     * The current slide if it has this id, else null. The presenter moves by list position, the
     * learner app finds the slide whose slide_order equals that index; on a deck whose orders have
     * gaps those differ, so either reading counts as current.
     */
    private static PresentationSlideDto currentSlideWithId(LiveSessionDto session, String slideId) {
        if (slideId == null) {
            return null;
        }
        PresentationSlideDto byPosition = currentSlide(session);
        if (byPosition != null && slideId.equals(byPosition.getId())) {
            return byPosition;
        }
        Integer index = session.getCurrentSlideIndex();
        if (index == null || session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            return null;
        }
        for (PresentationSlideDto s : session.getSlides().getAddedSlides()) {
            if (slideId.equals(s.getId()) && index.equals(s.getSlideOrder())) {
                return s;
            }
        }
        return null;
    }

    /** The slide moved away from within {@link #MOVE_GRACE_MS} if it has this id, else null. */
    private static PresentationSlideDto justClosedSlideWithId(LiveSessionDto session, String slideId) {
        Integer index = session.getPreviousSlideIndex();
        Long closedAt = session.getPreviousSlideClosedAt();
        if (slideId == null || index == null || closedAt == null
                || System.currentTimeMillis() - closedAt > MOVE_GRACE_MS
                || session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            return null;
        }
        List<PresentationSlideDto> slides = session.getSlides().getAddedSlides();
        if (index >= 0 && index < slides.size() && slideId.equals(slides.get(index).getId())) {
            return slides.get(index);
        }
        for (PresentationSlideDto s : slides) {
            if (slideId.equals(s.getId()) && index.equals(s.getSlideOrder())) {
                return s;
            }
        }
        return null;
    }

    /**
     * Records an answer to the CURRENT slide only. Who answers is checked by participant_token;
     * the response time and response type are worked out here, not taken from the client.
     */
    public void recordParticipantResponse(String sessionId, String slideId, MarkResponseRequestDto responseRequest) {
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        if (!"LIVE".equals(session.getSessionStatus())) {
            throw new VacademyException("Session is not live. Cannot record response.");
        }
        ParticipantDto participant = requireParticipant(session, responseRequest.getUsername(),
                responseRequest.getParticipantToken());
        final String username = participant.getUsername();

        String textAnswer = responseRequest.getTextAnswer();
        if (textAnswer != null && textAnswer.length() > MarkResponseRequestDto.MAX_TEXT_ANSWER_LENGTH) {
            throw new VacademyException("Your answer is too long. Please keep it under "
                    + MarkResponseRequestDto.MAX_TEXT_ANSWER_LENGTH + " characters.");
        }

        PresentationSlideDto slide;
        long slideStart;
        synchronized (session) {
            slide = currentSlideWithId(session, slideId);
            slideStart = session.getSlideStartTimestamp() != null ? session.getSlideStartTimestamp() : 0L;
            if (slide == null) {
                // Sent just before the presenter moved on: still counts, timed from its own slide.
                slide = justClosedSlideWithId(session, slideId);
                if (slide != null) {
                    slideStart = session.getPreviousSlideStartTimestamp() != null
                            ? session.getPreviousSlideStartTimestamp() : 0L;
                }
            }
        }
        if (slide == null || slide.getAddedQuestion() == null) {
            throw new VacademyException(QUESTION_CLOSED);
        }
        QuestionDTO question = slide.getAddedQuestion();

        long now = System.currentTimeMillis();
        long elapsedMs = slideStart > 0 ? Math.max(0L, now - slideStart) : 0L;
        // Timer enforcement: reject responses after time limit expires
        if (session.getDefaultSecondsForQuestion() != null && session.getDefaultSecondsForQuestion() > 0
                && slideStart > 0) {
            long allowedMs = session.getDefaultSecondsForQuestion() * 1000L + 2000L; // 2s grace for network latency
            if (elapsedMs > allowedMs) {
                throw new VacademyException("Time limit exceeded for this question.");
            }
        }

        String responseType = normalizeQuestionType(question.getQuestionType());
        boolean mcq = "MCQS".equals(responseType) || "MCQM".equals(responseType);
        List<String> selectedOptionIds = mcq && responseRequest.getSelectedOptionIds() != null
                ? List.copyOf(responseRequest.getSelectedOptionIds())
                : null;
        String storedText = mcq ? null : textAnswer;

        ParticipantResponseDto participantResponse = new ParticipantResponseDto(username, elapsedMs, now,
                new SubmittedResponseDataDto(responseType, selectedOptionIds, storedText));

        int attemptsAllowed = session.getStudentAttempts() != null ? session.getStudentAttempts() : 1;
        session.getSlideResponses().compute(slideId, (sId, list) -> {
            List<ParticipantResponseDto> responses = list != null ? list : new ArrayList<>();
            synchronized (responses) {
                // Enforce attempt limit per participant per slide
                long existingAttempts = 0;
                for (ParticipantResponseDto r : responses) {
                    if (username.equals(r.getUsername())) {
                        existingAttempts++;
                    }
                }
                if (existingAttempts >= attemptsAllowed) {
                    throw new VacademyException("Attempt limit reached for this question.");
                }
                responses.add(participantResponse);
            }
            return responses;
        });
        session.getResponseVersion().incrementAndGet();
        leaderboardCache.remove(sessionId);

        log.debug("Response recorded for slide {} in session {}", slideId, sessionId);
        scheduleTeacherResponseUpdateNotification(sessionId, slideId);

        if (WordCloudAggregator.isParticipantCloudType(responseType)) {
            pendingWordCloudBroadcasts.computeIfAbsent(sessionId, k -> ConcurrentHashMap.newKeySet()).add(slideId);
        }
        // Evaluate correctness and persist response asynchronously
        Boolean isCorrect = evaluateResponse(participantResponse, question);
        persistenceService.asyncSaveResponse(
                sessionId, slideId,
                username,
                responseType,
                selectedOptionIds,
                storedText,
                isCorrect,
                elapsedMs);
    }

    public List<AdminSlideResponseViewDto> getSlideResponses(String sessionId, String slideId) {
        LiveSessionDto session = sessions.get(sessionId);

        if (session == null) {
            // Session no longer in memory — fall back to DB
            return persistenceService.getSlideResponsesFromDb(sessionId, slideId);
        }
        if (session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            throw new VacademyException("No slides found in session " + sessionId);
        }

        PresentationSlideDto currentSlide = session.getSlides().getAddedSlides().stream()
                .filter(s -> s.getId().equals(slideId)).findFirst()
                .orElseThrow(() -> new VacademyException("Slide not found: " + slideId + " in session " + sessionId));

        List<ParticipantResponseDto> responses = responsesSnapshot(session, slideId);
        if (responses.isEmpty()) {
            return Collections.emptyList();
        }

        AnswerKey key = answerKey(currentSlide.getAddedQuestion());
        List<AdminSlideResponseViewDto> adminViews = new ArrayList<>();
        boolean hideCorrectness = Boolean.TRUE.equals(session.getShowResultsAtLastSlide())
                && "LIVE".equals(session.getSessionStatus());
        for (ParticipantResponseDto pResponse : responses) {
            Boolean isCorrect = grade(key, pResponse);
            // If showResultsAtLastSlide is enabled and session is still live, hide
            // correctness
            if (hideCorrectness) {
                isCorrect = null;
            }
            adminViews.add(new AdminSlideResponseViewDto(pResponse.getUsername(), pResponse.getTimeToResponseMillis(),
                    pResponse.getSubmittedAt(), pResponse.getResponseData(), isCorrect));
        }

        // Sort: correct first, then wrong, then ungraded; then by timeToResponseMillis
        adminViews.sort(Comparator
                .comparing((AdminSlideResponseViewDto r) -> r.getIsCorrect() == null ? 2 : (r.getIsCorrect() ? 0 : 1))
                .thenComparing(AdminSlideResponseViewDto::getTimeToResponseMillis,
                        Comparator.nullsLast(Long::compareTo)));

        return adminViews;
    }

    // ---- grading ----

    /** Upper-cased question type, with NUMERICAL read as NUMERIC. */
    static String normalizeQuestionType(String type) {
        if (type == null) {
            return "";
        }
        String t = type.trim().toUpperCase(Locale.ROOT);
        return "NUMERICAL".equals(t) ? "NUMERIC" : t;
    }

    private AnswerKey answerKey(QuestionDTO question) {
        if (question == null) {
            return new AnswerKey("", Set.of(), null, List.of());
        }
        AutoEvaluationDto autoEval = null;
        if (StringUtils.hasText(question.getAutoEvaluationJson())) {
            try {
                autoEval = MAPPER.readValue(question.getAutoEvaluationJson(), AutoEvaluationDto.class);
            } catch (JsonProcessingException e) {
                log.warn("Error parsing autoEvaluationJson of question {}: {}", question.getId(), e.getMessage());
            }
        }
        String type = normalizeQuestionType(question.getQuestionType());
        if (type.isEmpty() && autoEval != null) {
            type = normalizeQuestionType(autoEval.getType());
        }
        AutoEvaluationDataDto data = autoEval != null ? autoEval.getData() : null;

        Set<String> correct = new HashSet<>();
        if (("MCQS".equals(type) || "MCQM".equals(type)) && data != null && data.getCorrectOptionIds() != null
                && question.getOptions() != null) {
            List<String> correctOptionIds = data.getCorrectOptionIds();
            for (int i = 0; i < question.getOptions().size(); i++) {
                OptionDTO opt = question.getOptions().get(i);
                if (correctOptionIds.contains(opt.getId())
                        || correctOptionIds.contains(String.valueOf(opt.getPreviewId()))
                        || correctOptionIds.contains(String.valueOf(i + 1))) {
                    correct.add(opt.getId());
                }
            }
        }

        List<BigDecimal> numeric = new ArrayList<>();
        if ("NUMERIC".equals(type) && data != null) {
            if (data.getValidAnswers() != null) {
                for (String v : data.getValidAnswers()) {
                    BigDecimal n = parseNumber(v);
                    if (n != null) {
                        numeric.add(n);
                    }
                }
            }
            if (numeric.isEmpty()) {
                BigDecimal n = parseNumber(data.getAnswer());
                if (n != null) {
                    numeric.add(n);
                }
            }
        }
        return new AnswerKey(type, correct, data != null ? data.getAnswer() : null, numeric);
    }

    static BigDecimal parseNumber(String text) {
        if (text == null) {
            return null;
        }
        String t = text.trim().replace(",", "");
        if (t.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** True / false, or null when the response is not graded (poll, free text, no key). */
    private static Boolean grade(AnswerKey key, ParticipantResponseDto response) {
        if (response == null || response.getResponseData() == null) {
            return null;
        }
        switch (key.type()) {
            case "MCQS":
            case "MCQM": {
                if (key.correctOptionIds().isEmpty()) {
                    return null; // poll: no correct option, never graded
                }
                List<String> submitted = response.getResponseData().getSelectedOptionIds();
                if (submitted == null) {
                    return null;
                }
                return key.correctOptionIds().equals(new HashSet<>(submitted));
            }
            case "ONE_WORD": {
                String submitted = response.getResponseData().getTextAnswer();
                if (key.answer() == null || submitted == null) {
                    return null;
                }
                // Simple comparison: case-insensitive and trimmed
                return key.answer().trim().equalsIgnoreCase(submitted.trim());
            }
            case "NUMERIC": {
                if (key.numericAnswers().isEmpty()) {
                    return null;
                }
                String submittedText = response.getResponseData().getTextAnswer();
                if (!StringUtils.hasText(submittedText)) {
                    return null;
                }
                BigDecimal submitted = parseNumber(submittedText);
                if (submitted == null) {
                    return false;
                }
                // 5 == 5.0
                return key.numericAnswers().stream().anyMatch(v -> v.compareTo(submitted) == 0);
            }
            case "LONG_ANSWER":
                // Not auto-evaluated — requires manual review
                return null;
            default:
                return null; // Unknown type
        }
    }

    private Boolean evaluateResponse(ParticipantResponseDto participantResponse, QuestionDTO question) {
        return grade(answerKey(question), participantResponse);
    }

    // ---- learner session reads ----

    /**
     * get-updated-details. A FINISHED session, or one gone from memory but known in the DB,
     * answers {session_id, session_status: FINISHED} (plus slides while still in memory).
     */
    public JsonNode getLearnerSessionView(String sessionId) {
        if (sessionId == null) {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            if (persistenceService.findSession(sessionId).isPresent()) {
                return endedView(sessionId, null);
            }
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        if ("FINISHED".equals(session.getSessionStatus())) {
            return endedView(sessionId, session);
        }
        return learnerView(session);
    }

    /** Uses the session's own deck; a presentationId in the body is ignored. */
    public LiveSessionDto addSlideInLiveSession(PresentationSlideDto presentationSlideDto, String sessionId,
            Integer afterSlideOrder) {
        if (sessionId == null) {
            throw new VacademyException("Invalid session code: " + sessionId);
        }
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException("Session not found: " + sessionId);
        }
        String presentationId = session.getCreateSessionDto() != null
                ? session.getCreateSessionDto().getSourceId()
                : null;
        if (presentationId == null && session.getSlides() != null) {
            presentationId = session.getSlides().getId();
        }
        if (presentationId == null) {
            throw new VacademyException("This session has no presentation to add slides to.");
        }
        presentationSlideDto.setPresentationId(presentationId);
        presentationCrudManager.addSlideAfterIndex(presentationId, afterSlideOrder, presentationSlideDto);
        session.setSlides(presentationCrudManager.getPresentation(presentationId).getBody());
        session.getResponseVersion().incrementAndGet();
        leaderboardCache.remove(sessionId);
        persistenceService.asyncUpdateTotalMcqSlides(sessionId, countGradedMcqSlides(session));
        sendUpdateSlideAnnouncementToStudents(session);
        return session;
    }

    private void sendUpdateSlideAnnouncementToStudents(LiveSessionDto session) {
        if (!"LIVE".equals(session.getSessionStatus()) || session.getCurrentSlideIndex() == null
                || session.getStudentEmitters() == null || session.getStudentEmitters().isEmpty()) {
            return;
        }

        final Map<String, SseEmitter> snapshot = new HashMap<>(session.getStudentEmitters());
        broadcastExecutor.submit(() -> {
            for (SseEmitter emitter : snapshot.values()) {
                try {
                    emitter.send(SseEmitter.event().name("update_slides")
                            .id(UUID.randomUUID().toString())
                            .data(Map.of("lastUpdated", DateUtil.getCurrentUtcTime())));
                } catch (IllegalStateException | IOException e) {
                    // Emitter already closed — cleanup handler removes it from the map.
                }
            }
        });
    }

    // ---- result emails ----

    /**
     * Sends each participant whose username is an email their responses, plus an AI summary
     * when a transcript is given. The session is checked before any model call. A second call
     * for the same session does not send again; it returns the session as the first did.
     */
    public LiveSessionDto sendParticipantNotifications(NotifyPresentationRequestDto notifyPresentationRequestDto) {
        if (notifyPresentationRequestDto == null || !StringUtils.hasText(notifyPresentationRequestDto.getSessionId())) {
            throw new VacademyException("NotifyPresentationDto and SessionId cannot be null");
        }
        String sessionId = notifyPresentationRequestDto.getSessionId();
        LiveSessionDto session = sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException("Session not found: " + sessionId);
        }
        if (notificationsStarted.putIfAbsent(sessionId, Boolean.TRUE) != null) {
            log.info("Result emails for session {} were already sent; not sending again", sessionId);
            return session;
        }

        NotifyPresentationDto notifyPresentationDto;
        try {
            notifyPresentationDto = StringUtils.hasText(notifyPresentationRequestDto.getTranscript())
                    ? getNotifyPresentationRequestDto(sessionId, notifyPresentationRequestDto.getTranscript())
                    : emptySummary(sessionId);
        } catch (RuntimeException e) {
            // Nothing was sent: let the presenter retry.
            notificationsStarted.remove(sessionId);
            throw e;
        }

        String title = session.getSlides() != null ? session.getSlides().getTitle() : null;
        // Filter for participants who have an email address
        session.getParticipants().stream().filter(participant -> StringUtils.hasText(participant.getUsername())
                && EMAIL_PATTERN.matcher(participant.getUsername()).matches()).forEach(participant -> {
                    try {
                        String userResponsesHtml = buildUserResponsesHtml(session, participant);
                        String emailBody = buildHtmlEmailBody(session, notifyPresentationDto, participant,
                                userResponsesHtml);
                        String subject = "Summary of your session: " + (title != null ? plainText(title) : "");

                        // Create the request payload for the notification service
                        EmailUserDto emailUser = new EmailUserDto(participant.getUserId(), participant.getUsername(),
                                Collections.emptyMap());
                        EmailRequestDto emailRequest = new EmailRequestDto(emailBody, "EMAIL", subject,
                                "COMMUNITY_SERVICE_SESSION_SUMMARY", session.getSessionId(),
                                Collections.singletonList(emailUser));

                        // Send the email via the notification service
                        notificationService.sendEmail(emailRequest);
                    } catch (Exception e) {
                        log.error("Failed to build or send a result email for session {}", sessionId, e);
                        // Continue to the next participant
                    }
                });

        return session;
    }

    private static NotifyPresentationDto emptySummary(String sessionId) {
        NotifyPresentationDto dto = new NotifyPresentationDto();
        dto.setSessionId(sessionId);
        return dto;
    }

    /** Escapes learner- or AI-written text for the email. */
    private static String esc(String text) {
        return text == null ? "" : HtmlUtils.htmlEscape(text);
    }

    /** Teacher-authored rich text (question / option HTML) as escaped plain text. */
    private static String plainText(String html) {
        if (html == null) {
            return "";
        }
        String stripped = HTML_TAG.matcher(html).replaceAll(" ").replaceAll("\\s+", " ").trim();
        return HtmlUtils.htmlEscape(HtmlUtils.htmlUnescape(stripped));
    }

    private String buildUserResponsesHtml(LiveSessionDto session, ParticipantDto participant) {
        StringBuilder responsesBuilder = new StringBuilder();
        responsesBuilder.append("<h3>Your Responses</h3>");

        if (session.getSlideResponses() == null || session.getSlideResponses().isEmpty()
                || session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            responsesBuilder.append("<p>No responses were recorded for you in this session.</p>");
            return responsesBuilder.toString();
        }

        // question title -> answer, in slide order (both already escaped)
        List<String[]> userResponses = new ArrayList<>();

        for (PresentationSlideDto slide : session.getSlides().getAddedSlides()) {
            if (slide.getAddedQuestion() == null)
                continue;

            // Find the last response by the user for this slide
            responsesSnapshot(session, slide.getId()).stream()
                    .filter(pResponse -> participant.getUsername().equals(pResponse.getUsername()))
                    .reduce((first, second) -> second) // get last element
                    .ifPresent(pResponse -> {
                        String questionTitle = plainText(slide.getTitle());
                        String answerText = "N/A";
                        String responseType = pResponse.getResponseData().getType();

                        if ("MCQS".equalsIgnoreCase(responseType) || "MCQM".equalsIgnoreCase(responseType)) {
                            List<String> selectedIds = pResponse.getResponseData().getSelectedOptionIds();
                            if (selectedIds != null && !selectedIds.isEmpty()) {
                                Map<String, String> optionMap = new HashMap<>();
                                for (OptionDTO o : slide.getAddedQuestion().getOptions()) {
                                    optionMap.put(o.getId(), o.getText() != null ? o.getText().getContent() : "");
                                }
                                answerText = selectedIds.stream()
                                        .map(id -> plainText(optionMap.getOrDefault(id, "Unknown Option")))
                                        .collect(Collectors.joining(", "));
                            }
                        } else { // Handles ONE_WORD, NUMERIC, LONG_ANSWER
                            answerText = esc(pResponse.getResponseData().getTextAnswer());
                        }

                        userResponses.add(new String[] { questionTitle, answerText });
                    });
        }

        if (userResponses.isEmpty()) {
            responsesBuilder.append("<p>No responses were recorded for you in this session.</p>");
        } else {
            responsesBuilder.append("<ul style='padding-left: 20px; list-style-type: none;'>");
            for (String[] qa : userResponses) {
                responsesBuilder.append(String
                        .format("<li style='margin-bottom: 12px;'><strong>%s:</strong><br/>%s</li>", qa[0], qa[1]));
            }
            responsesBuilder.append("</ul>");
        }

        return responsesBuilder.toString();
    }

    private String buildHtmlEmailBody(LiveSessionDto session, NotifyPresentationDto notifyDto,
            ParticipantDto participant, String userResponsesHtml) {
        String presentationUrl = "https://engage.vacademy.io/presentation/public/" + session.getSlides().getId();
        String sessionTitle = plainText(session.getSlides().getTitle());
        String participantName = participant.getName() != null ? esc(participant.getName()) : "there";

        String adminCommentHtml = "";
        if (StringUtils.hasText(notifyDto.getAdminComment())) {
            adminCommentHtml = String.format("""
                    <h3 style="color: #2c3e50; font-size: 18px; margin-top: 20px;">A Note from the Host</h3>
                    <p style="color: #34495e; font-size: 16px; line-height: 1.6;">%s</p>
                    """, esc(notifyDto.getAdminComment()));
        }

        String summaryHtml = "";
        if (StringUtils.hasText(notifyDto.getHtmlSummary())) {
            // The model is asked for HTML here (<p> paragraphs), so it is not escaped.
            summaryHtml = String.format("""
                    <h3 style="color: #2c3e50; font-size: 18px; margin-top: 20px;">Session Summary</h3>
                    <div style="color: #34495e; font-size: 16px; line-height: 1.6;">%s</div>
                    """, notifyDto.getHtmlSummary());
        }

        String actionPointsHtml = "";
        if (notifyDto.getHtmlActionPoints() != null && !notifyDto.getHtmlActionPoints().isEmpty()) {
            StringBuilder pointsBuilder = new StringBuilder();
            notifyDto.getHtmlActionPoints().forEach(
                    point -> pointsBuilder.append(String.format("<li style=\"margin-bottom: 10px;\">%s</li>", esc(point))));
            actionPointsHtml = String.format("""
                    <h3 style="color: #2c3e50; font-size: 18px; margin-top: 20px;">Action Points</h3>
                    <ul style="color: #34495e; font-size: 16px; line-height: 1.6; padding-left: 20px;">%s</ul>
                    """, pointsBuilder.toString());
        }

        String userResponsesContent = "";
        if (StringUtils.hasText(userResponsesHtml)) {
            userResponsesContent = String.format("""
                    <h3 style="color: #2c3e50; font-size: 18px; margin-top: 20px;">Your Responses</h3>
                    <div style="color: #34495e; font-size: 16px; line-height: 1.6;">%s</div>
                    """, userResponsesHtml);
        }

        return String.format("""
                <!DOCTYPE html>
                <html lang="en">
                <head>
                    <meta charset="UTF-8">
                    <meta name="viewport" content="width=device-width, initial-scale=1.0">
                    <title>Session Follow-up: %s</title>
                    <style>
                        @import url('https://fonts.googleapis.com/css2?family=Lato:wght@400;700&display=swap');
                        body {
                            margin: 0;
                            padding: 0;
                            background-color: #f4f4f4;
                            font-family: 'Lato', sans-serif;
                        }
                        .email-container {
                            max-width: 600px;
                            margin: 20px auto;
                            background-color: #ffffff;
                            border-radius: 8px;
                            overflow: hidden;
                            box-shadow: 0 4px 15px rgba(0,0,0,0.1);
                        }
                        .header {
                            background-color: #2c3e50;
                            color: #ffffff;
                            padding: 40px;
                            text-align: center;
                        }
                        .header h1 {
                            margin: 0;
                            font-size: 24px;
                        }
                        .content {
                            padding: 30px 40px;
                        }
                        .content h3 {
                            color: #2c3e50;
                            font-size: 18px;
                            margin-top: 20px;
                        }
                        .content p, .content ul, .content div {
                            color: #34495e;
                            font-size: 16px;
                            line-height: 1.6;
                        }
                        .button-container {
                            text-align: center;
                            margin-top: 30px;
                        }
                        .button {
                            background-color: #3498db;
                            color: #ffffff;
                            padding: 15px 30px;
                            text-decoration: none;
                            border-radius: 5px;
                            font-weight: bold;
                            display: inline-block;
                        }
                        .footer {
                            background-color: #ecf0f1;
                            padding: 20px;
                            text-align: center;
                            font-size: 12px;
                            color: #7f8c8d;
                        }
                    </style>
                </head>
                <body>
                    <div class="email-container">
                        <div class="header">
                            <h1>Session Follow-up</h1>
                        </div>
                        <div class="content">
                            <p>Hi %s,</p>
                            <p>Thank you for attending the session: <strong>%s</strong>.</p>
                            %s
                            %s
                            %s
                            %s
                            <div class="button-container">
                                <a href="%s" class="button">View Full Presentation</a>
                            </div>
                        </div>
                        <div class="footer">
                            <p>&copy; %s Vacademy. All rights reserved.</p>
                        </div>
                    </div>
                </body>
                </html>
                """,
                sessionTitle,
                participantName,
                sessionTitle,
                adminCommentHtml,
                summaryHtml,
                actionPointsHtml,
                userResponsesContent,
                presentationUrl,
                java.time.Year.now());
    }

    // Helper to keep the main builder method clean
    private String getEmailTemplatePrefix() {
        return "<!DOCTYPE html>...<div class=\"content\">"; // Paste the first part of your template here
    }

    private String getEmailTemplateSuffix() {
        return "</div><div class=\"footer\"><p>&copy; 2025 Volt by Vacademy</p></div></div></body></html>";
    }

    /**
     * Processes a session transcript using an AI service to generate a summary,
     * action points, and an admin comment. The transcript is capped at
     * {@link #MAX_TRANSCRIPT_CHARS} characters.
     */
    private NotifyPresentationDto getNotifyPresentationRequestDto(String sessionId, String transcript) {
        String capped = transcript;
        if (capped.length() > MAX_TRANSCRIPT_CHARS) {
            int end = MAX_TRANSCRIPT_CHARS;
            if (Character.isHighSurrogate(capped.charAt(end - 1))) {
                end--;
            }
            capped = capped.substring(0, end);
        }

        // 1. Construct the prompt for the AI model
        String prompt = "You are an expert session summarizer. Based on the following session transcript, please generate a JSON object with three keys: 'htmlSummary', 'htmlActionPoints', and 'adminComment'.\n\n"
                + "1.  'htmlSummary': Provide a concise summary of the session's key topics and discussions. The summary must be formatted as a single HTML string, using <p> tags for paragraphs.\n"
                + "2.  'htmlActionPoints': Identify the main action items or key takeaways from the session. Format this as a JSON array of strings, where each string is an action point.\n"
                + "3.  'adminComment': Write a brief, friendly, and encouraging comment from the session host to the participants. This should be a single string of plain text.\n\n"
                + "Your entire output must be a single, valid JSON object and nothing else. Do not include explanations or markdown formatting like ```json.\n\n"
                + "Here is the transcript:\n" + "---\n" + capped + "\n"
                + "---\n\n" + "JSON Output:";

        // 2. Call the model: ai_service's 'live_session_summary' use case, falling back
        // to the direct OpenRouter call when ai_service is not reachable.
        String aiContent = liveSessionSummaryAiService.summarize(prompt);

        if (!StringUtils.hasText(aiContent)) {
            throw new RuntimeException("Failed to get a valid response from the AI service.");
        }

        String jsonContent = JsonUtils.extractAndSanitizeJson(aiContent.trim());

        try {
            // 3. Parse the JSON content into our DTO
            AiGeneratedContentDto parsedContent = MAPPER.readValue(jsonContent, AiGeneratedContentDto.class);

            // 4. Create and return the final DTO for the email logic
            NotifyPresentationDto finalDto = new NotifyPresentationDto();
            finalDto.setSessionId(sessionId);
            finalDto.setHtmlSummary(parsedContent.getHtmlSummary());
            finalDto.setHtmlActionPoints(parsedContent.getHtmlActionPoints());
            finalDto.setAdminComment(parsedContent.getAdminComment());

            return finalDto;

        } catch (Exception e) {
            log.error("Failed to parse the AI summary JSON for session {}", sessionId, e);
            throw new RuntimeException("Failed to parse AI response content. See server logs for details.", e);
        }
    }

    // ---- leaderboard ----

    /**
     * Leaderboard for the presenter. Cached per session: 3 s while LIVE, until the next
     * response once FINISHED, and 60 s when read from the DB. Scores are rounded to 2 decimals.
     */
    public List<LeaderboardEntryDto> computeLeaderboard(String sessionId) {
        LiveSessionDto session = sessions.get(sessionId);
        long now = System.currentTimeMillis();
        CachedLeaderboard cached = leaderboardCache.get(sessionId);
        if (cached != null && isFresh(cached, session, now)) {
            return cached.entries();
        }
        List<LeaderboardEntryDto> entries;
        long version = session != null ? session.getResponseVersion().get() : 0L;
        boolean finished = session != null && "FINISHED".equals(session.getSessionStatus());
        if (session == null) {
            // Session no longer in memory — fall back to DB
            entries = persistenceService.computeLeaderboardFromDb(sessionId);
            entries.forEach(e -> e.setTotalScore(round2(e.getTotalScore())));
        } else {
            entries = computeLeaderboardInMemory(session);
        }
        entries = Collections.unmodifiableList(new ArrayList<>(entries));
        if (session != null || !entries.isEmpty()) {
            leaderboardCache.put(sessionId, new CachedLeaderboard(entries, now, session == null, version, finished));
        }
        return entries;
    }

    private static boolean isFresh(CachedLeaderboard cached, LiveSessionDto session, long now) {
        if (session == null) {
            return cached.fromDb() && now - cached.computedAt() < LEADERBOARD_DB_CACHE_MS;
        }
        if (cached.fromDb() || cached.responseVersion() != session.getResponseVersion().get()) {
            return false; // a response or slide arrived since it was computed
        }
        if (cached.computedWhenFinished()) {
            return true; // computed after the end with every response in: final
        }
        return now - cached.computedAt() < LEADERBOARD_LIVE_CACHE_MS;
    }

    /**
     * Learner leaderboard: refused while the session is LIVE (and when results are not shared),
     * email usernames shown as their local part only.
     */
    public List<LeaderboardEntryDto> getLearnerLeaderboard(String sessionId) {
        LiveSessionDto session = sessions.get(sessionId);
        Boolean showResults;
        if (session != null) {
            if ("LIVE".equals(session.getSessionStatus())) {
                throw new VacademyException(RESULTS_AFTER_END);
            }
            showResults = session.getShowResultsAtLastSlide();
        } else {
            Optional<LiveSessionRecord> record = persistenceService.findSession(sessionId);
            if (record.isEmpty()) {
                throw new VacademyException(SESSION_NOT_FOUND);
            }
            showResults = record.get().getShowResultsAtLastSlide();
        }
        if (Boolean.FALSE.equals(showResults)) {
            throw new VacademyException("Results are not shared for this session.");
        }
        return computeLeaderboard(sessionId).stream().map(LiveSessionService::forLearners).toList();
    }

    private static LeaderboardEntryDto forLearners(LeaderboardEntryDto e) {
        return new LeaderboardEntryDto(e.getRank(), maskEmail(e.getUsername()), e.getTotalScore(),
                e.getTotalTimeMillis(), e.getCorrectCount(), e.getWrongCount(), e.getUnansweredCount(),
                e.getTotalMcqQuestions());
    }

    /** "name@example.com" -> "name"; anything else unchanged. */
    static String maskEmail(String username) {
        if (username == null || !EMAIL_PATTERN.matcher(username).matches()) {
            return username;
        }
        return username.substring(0, username.indexOf('@'));
    }

    static double round2(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return value;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * Iterates all graded MCQ slides (polls excluded), evaluates each participant's latest
     * response, and ranks by score (desc), then total response time (asc).
     */
    private List<LeaderboardEntryDto> computeLeaderboardInMemory(LiveSessionDto session) {
        int pointsPerCorrect = session.getPointsPerCorrectAnswer() != null ? session.getPointsPerCorrectAnswer() : 10;
        boolean negativeEnabled = Boolean.TRUE.equals(session.getNegativeMarkingEnabled());
        double negativeMarks = session.getNegativeMarksPerWrongAnswer() != null
                ? session.getNegativeMarksPerWrongAnswer()
                : 0.0;

        // Collect graded MCQ slides, each answer key parsed once
        List<PresentationSlideDto> mcqSlides = new ArrayList<>();
        Map<String, AnswerKey> keys = new HashMap<>();
        if (session.getSlides() != null && session.getSlides().getAddedSlides() != null) {
            for (PresentationSlideDto slide : session.getSlides().getAddedSlides()) {
                if (slide.getAddedQuestion() != null) {
                    AnswerKey key = answerKey(slide.getAddedQuestion());
                    if (key.isGradedMcq()) {
                        mcqSlides.add(slide);
                        keys.put(slide.getId(), key);
                    }
                }
            }
        }

        int totalMcqQuestions = mcqSlides.size();
        if (totalMcqQuestions == 0) {
            return Collections.emptyList();
        }

        // Gather all unique participant usernames from all slides.
        Set<String> allUsernames = new LinkedHashSet<>();
        // Pre-build: slideId -> (username -> latest ParticipantResponseDto); O(1) lookup per (user, slide).
        Map<String, Map<String, ParticipantResponseDto>> slideToUserLatest = new HashMap<>();

        for (PresentationSlideDto slide : mcqSlides) {
            Map<String, ParticipantResponseDto> latestByUser = new HashMap<>();
            // Responses are in append order, so later put() calls keep the most recent one.
            for (ParticipantResponseDto r : responsesSnapshot(session, slide.getId())) {
                allUsernames.add(r.getUsername());
                latestByUser.put(r.getUsername(), r);
            }
            slideToUserLatest.put(slide.getId(), latestByUser);
        }

        // Also add participants who haven't answered any question
        if (session.getParticipants() != null) {
            for (ParticipantDto p : session.getParticipants()) {
                allUsernames.add(p.getUsername());
            }
        }

        List<LeaderboardEntryDto> entries = new ArrayList<>();

        for (String username : allUsernames) {
            double score = 0;
            long totalTime = 0;
            int correct = 0;
            int wrong = 0;
            int unanswered = 0;

            for (PresentationSlideDto slide : mcqSlides) {
                ParticipantResponseDto latestResponse = slideToUserLatest.get(slide.getId()).get(username);
                if (latestResponse == null) {
                    unanswered++;
                    continue;
                }

                Boolean isCorrect = grade(keys.get(slide.getId()), latestResponse);

                if (Boolean.TRUE.equals(isCorrect)) {
                    correct++;
                    score += pointsPerCorrect;
                } else if (Boolean.FALSE.equals(isCorrect)) {
                    wrong++;
                    if (negativeEnabled) {
                        score -= negativeMarks;
                    }
                } else {
                    // null means unevaluable (e.g., no selection)
                    unanswered++;
                }

                if (latestResponse.getTimeToResponseMillis() != null) {
                    totalTime += latestResponse.getTimeToResponseMillis();
                }
            }

            LeaderboardEntryDto entry = new LeaderboardEntryDto();
            entry.setUsername(username);
            entry.setTotalScore(round2(score));
            entry.setTotalTimeMillis(totalTime);
            entry.setCorrectCount(correct);
            entry.setWrongCount(wrong);
            entry.setUnansweredCount(unanswered);
            entry.setTotalMcqQuestions(totalMcqQuestions);
            entries.add(entry);
        }

        // Sort: score DESC, then totalTimeMillis ASC
        entries.sort(Comparator
                .comparingDouble(LeaderboardEntryDto::getTotalScore).reversed()
                .thenComparingLong(LeaderboardEntryDto::getTotalTimeMillis));

        // Assign ranks (handle ties by score+time)
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0 && entries.get(i).getTotalScore() == entries.get(i - 1).getTotalScore()
                    && entries.get(i).getTotalTimeMillis() == entries.get(i - 1).getTotalTimeMillis()) {
                entries.get(i).setRank(entries.get(i - 1).getRank()); // tied rank
            } else {
                entries.get(i).setRank(i + 1);
            }
        }

        return entries;
    }

}
