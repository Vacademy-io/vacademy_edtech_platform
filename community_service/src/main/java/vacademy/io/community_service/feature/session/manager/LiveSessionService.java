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
import vacademy.io.community_service.feature.session.game.AvatarImageStore;
import vacademy.io.community_service.feature.session.game.FinishedGameBoards;
import vacademy.io.community_service.feature.session.game.GameShowScoring;
import vacademy.io.community_service.feature.session.game.GameShowSettings;
import vacademy.io.community_service.feature.session.game.GameShowState;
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
    /** Game Show answered counter: at most one push per session per this window. */
    private static final long GAME_ANSWER_COUNT_DEBOUNCE_MS = 400;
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
    // Game Show sessions whose answered counter changed since the last push to the presenter
    private final Set<String> pendingGameAnswerCounts = ConcurrentHashMap.newKeySet();
    // sessionId -> last computed leaderboard (dropped on every new response)
    private final Map<String, CachedLeaderboard> leaderboardCache = new ConcurrentHashMap<>();
    // Game Show sessions swept from memory -> their final leaderboard (the DB only scores Classic)
    private final FinishedGameBoards finishedGameBoards = new FinishedGameBoards();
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
        teacherResponseUpdateNotifier.scheduleAtFixedRate(this::processPendingGameAnswerCounts,
                GAME_ANSWER_COUNT_DEBOUNCE_MS, GAME_ANSWER_COUNT_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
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
        session.setGameMode(GameShowSettings.gameMode(createSessionDto.getGameMode()));
        session.setThemeId(GameShowSettings.themeId(createSessionDto.getThemeId()));
        session.setSpeedScoring(GameShowSettings.flag(createSessionDto.getSpeedScoring(), true));
        session.setStreakMode(GameShowSettings.streakMode(createSessionDto.getStreakMode()));
        session.setGetReadySeconds(GameShowSettings.getReadySeconds(createSessionDto.getGetReadySeconds()));
        // Classic shows a leaderboard between questions only when the host asked for one.
        session.setScoreboardEachQuestion(GameShowSettings.flag(createSessionDto.getScoreboardEachQuestion(),
                GameShowSettings.GAME_SHOW.equals(session.getGameMode())));
        session.setLeaderboardAutoSeconds(
                GameShowSettings.leaderboardAutoSeconds(createSessionDto.getLeaderboardAutoSeconds()));
        session.setPhoneSounds(GameShowSettings.flag(createSessionDto.getPhoneSounds(), false));
        session.setPhoneButtonsOnly(GameShowSettings.flag(createSessionDto.getPhoneButtonsOnly(), false));
        session.setPhoneShowResult(GameShowSettings.flag(createSessionDto.getPhoneShowResult(), true));
        session.setAllowCustomAvatars(GameShowSettings.flag(createSessionDto.getAllowCustomAvatars(), true));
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
            if (session.isGameShow()) {
                PresentationSlideDto question = GameShowState.currentQuestionSlide(session);
                payload.put("answer_open_at", question != null ? session.getAnswerOpenAt() : null);
                payload.put("question_number", question != null ? questionNumber(session, question.getId()) : null);
                payload.put("total_questions", totalQuestions(session));
                payload.put("game_phase", session.getGameState().phase(session, System.currentTimeMillis()));
            }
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
        if (session.isGameShow()) {
            resendGameState(session, emitter, name);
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
        // Presenter-only Game Show fields; learners get the phase and open time on CURRENT_SLIDE.
        node.remove(List.of("scoreboard_each_question", "leaderboard_auto_seconds", "answer_open_at", "game_phase"));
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
                // A preset sent with a rejoin replaces a preset, never an uploaded photo: a new
                // device sends its form's random default. Only /avatar or a presenter reset
                // replaces a photo; the response below returns the kept one.
                if (GameShowSettings.isBuiltInAvatar(participantDto.getAvatar())
                        && !GameShowSettings.isImageAvatar(existing.getAvatar())) {
                    existing.setAvatar(participantDto.getAvatar());
                }
                existing.setStatus("INIT"); // Will become ACTIVE on SSE stream
                stored = existing;
            } else {
                if (Boolean.FALSE.equals(session.getCanJoinInBetween()) && "LIVE".equals(session.getSessionStatus())) {
                    throw new VacademyException("Session is live and does not allow new participants.");
                }
                participantDto.setUsername(username);
                if (!GameShowSettings.isBuiltInAvatar(participantDto.getAvatar())) {
                    participantDto.setAvatar(null);
                }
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
        if (stored.getAvatar() != null) {
            view.put("avatar", stored.getAvatar()); // a rejoin on a new device shows the saved avatar / photo
        }
        return view;
    }

    /** Debounced: the list goes out at most once per {@link #PARTICIPANT_LIST_DEBOUNCE_MS}. */
    private void notifyTeacherAboutParticipants(LiveSessionDto session) {
        if (session.getTeacherEmitter() != null) {
            pendingParticipantPushes.add(session.getSessionId());
            if (session.isGameShow()) {
                pendingGameAnswerCounts.add(session.getSessionId()); // "players" may have changed
            }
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
            if (session.isGameShow()) {
                stateData.put("answer_open_at", session.getAnswerOpenAt());
                stateData.put("game_phase", session.getGameState().phase(session, System.currentTimeMillis()));
            }
            try {
                emitter.send(SseEmitter.event().name("session_state_presenter").id(UUID.randomUUID().toString())
                        .data(stateData));
            } catch (IOException | IllegalStateException e) {
                log.debug("Error sending initial state to presenter for session {}: {}", sessionId, e.getMessage());
            }
            if (session.isGameShow()) {
                try {
                    emitter.send(SseEmitter.event().name(GameShowSettings.ANSWER_COUNT_EVENT)
                            .id(UUID.randomUUID().toString()).data(gameAnswerCount(session)));
                } catch (IOException | IllegalStateException e) {
                    log.debug("Error sending the answered count to presenter for session {}: {}", sessionId,
                            e.getMessage());
                }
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
            if (session.isGameShow()) {
                enterGameSlide(session, session.getSlideStartTimestamp());
            }
            session.getSlideSeq().incrementAndGet();
            payload = currentSlidePayload(session);
        }
        sendSlideToStudents(session, payload); // Notify students about the first slide
        if (session.isGameShow()) {
            pendingGameAnswerCounts.add(session.getSessionId()); // fresh 0 of N for the first question
        }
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
            if (session.isGameShow() && Integer.valueOf(targetIndex).equals(session.getCurrentSlideIndex())) {
                // A repeated move (double click, clicker repeat, resume) must not reopen a question
                // whose answer is already on screen. Revisiting = move away and back.
                return session;
            }
            long movedAt = System.currentTimeMillis();
            session.setPreviousSlideIndex(session.getCurrentSlideIndex());
            session.setPreviousSlideStartTimestamp(session.getSlideStartTimestamp());
            session.setPreviousSlideClosedAt(movedAt);
            session.setCurrentSlideIndex(targetIndex);
            session.setSlideStartTimestamp(movedAt);
            if (session.isGameShow()) {
                enterGameSlide(session, movedAt);
            }
            session.getSlideSeq().incrementAndGet();
            payload = currentSlidePayload(session);
        }
        sendSlideToStudents(session, payload);
        if (session.isGameShow()) {
            pendingGameAnswerCounts.add(session.getSessionId()); // fresh 0 of N for the new slide
        }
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
                if (session.isGameShow()) {
                    keepFinalGameBoard(session, currentTime); // Classic sessions are never kept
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
            finishedGameBoards.expire(currentTime);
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

        int attemptsAllowed = session.getStudentAttempts() != null ? session.getStudentAttempts() : 1;
        QuestionDTO question;
        ParticipantResponseDto participantResponse;
        if (session.isGameShow()) {
            // The answer window check and the append happen under one lock, so once close or
            // reveal returns no further answer can land on that slide.
            synchronized (session) {
                AnswerSlide target = answerSlide(session, slideId);
                question = target.slide().getAddedQuestion();
                long now = System.currentTimeMillis();
                checkGameAnswerWindow(session, target, now);
                participantResponse = buildResponse(session, question, username, target.slideStart(), now,
                        responseRequest);
                appendResponse(session, slideId, username, attemptsAllowed, participantResponse);
            }
            pendingGameAnswerCounts.add(sessionId);
        } else {
            AnswerSlide target;
            synchronized (session) {
                target = answerSlide(session, slideId);
            }
            question = target.slide().getAddedQuestion();
            participantResponse = buildResponse(session, question, username, target.slideStart(),
                    System.currentTimeMillis(), responseRequest);
            appendResponse(session, slideId, username, attemptsAllowed, participantResponse);
        }
        String responseType = participantResponse.getResponseData().getType();
        List<String> selectedOptionIds = participantResponse.getResponseData().getSelectedOptionIds();
        String storedText = participantResponse.getResponseData().getTextAnswer();
        long elapsedMs = participantResponse.getTimeToResponseMillis();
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

    /** The slide an answer is for, and the time its answer window started. */
    private record AnswerSlide(PresentationSlideDto slide, long slideStart, boolean current) {
    }

    /**
     * The current slide with this id, or the one just moved away from (answers in flight at the
     * move still count, timed from their own slide). Call while holding the session monitor.
     */
    private static AnswerSlide answerSlide(LiveSessionDto session, String slideId) {
        PresentationSlideDto slide = currentSlideWithId(session, slideId);
        long slideStart = session.getSlideStartTimestamp() != null ? session.getSlideStartTimestamp() : 0L;
        boolean current = slide != null;
        if (slide == null) {
            // Sent just before the presenter moved on: still counts, timed from its own slide.
            slide = justClosedSlideWithId(session, slideId);
            if (slide != null) {
                slideStart = session.getPreviousSlideStartTimestamp() != null
                        ? session.getPreviousSlideStartTimestamp() : 0L;
            }
        }
        if (slide == null || slide.getAddedQuestion() == null) {
            throw new VacademyException(QUESTION_CLOSED);
        }
        return new AnswerSlide(slide, slideStart, current);
    }

    /**
     * Game Show: closed (or revealed, or podium) = time's up; before the get-ready countdown ends
     * = not yet. The move grace never reopens a slide that was closed before the move, nor one
     * whose answers had not opened when the presenter moved on.
     */
    private static void checkGameAnswerWindow(LiveSessionDto session, AnswerSlide target, long now) {
        String id = target.slide().getId();
        // After the podium the game is over: the move grace must not add points to a slide just
        // left either, or the leaderboard / CSV would differ from the podium shown.
        if (session.getGameState().isClosed(id) || session.getGameState().podium() != null) {
            throw new VacademyException(GameShowSettings.TIMES_UP);
        }
        if (target.current()) {
            Long openAt = session.getAnswerOpenAt();
            if (openAt != null && now < openAt) {
                throw new VacademyException(GameShowSettings.GET_READY);
            }
        } else {
            Long movedAt = session.getPreviousSlideClosedAt();
            if (movedAt != null && target.slideStart() > movedAt) {
                throw new VacademyException(QUESTION_CLOSED);
            }
        }
    }

    /** Times the answer from its slide's start and takes the response type from the question. */
    private static ParticipantResponseDto buildResponse(LiveSessionDto session, QuestionDTO question,
            String username, long slideStart, long now, MarkResponseRequestDto responseRequest) {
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
        String storedText = mcq ? null : responseRequest.getTextAnswer();

        return new ParticipantResponseDto(username, elapsedMs, now,
                new SubmittedResponseDataDto(responseType, selectedOptionIds, storedText));
    }

    /** Appends under the slide list's own monitor, enforcing the attempt limit. */
    private static void appendResponse(LiveSessionDto session, String slideId, String username, int attemptsAllowed,
            ParticipantResponseDto participantResponse) {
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
     * Before joining: only how the session looks (game mode + theme), so the join page can use
     * the same theme. Nothing else is shared (no title, no players). An unknown or finished code
     * looks CLASSIC.
     */
    public Map<String, Object> sessionLook(String inviteCode) {
        Map<String, Object> look = new LinkedHashMap<>();
        look.put("game_mode", GameShowSettings.CLASSIC);
        look.put("theme_id", null);
        if (!StringUtils.hasText(inviteCode)) {
            return look;
        }
        String sessionId = inviteCodeToSessionId.get(inviteCode.trim().toUpperCase(Locale.ROOT));
        LiveSessionDto session = sessionId != null ? sessions.get(sessionId) : null;
        if (session == null || "FINISHED".equals(session.getSessionStatus()) || !session.isGameShow()) {
            return look;
        }
        look.put("game_mode", GameShowSettings.GAME_SHOW);
        look.put("theme_id", session.getThemeId());
        return look;
    }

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
        AddPresentationDto updated = presentationCrudManager.getPresentation(presentationId).getBody();
        if (session.isGameShow()) {
            // A slide added before the current one would shift a never-opened slide under the
            // current index. Keep the index on the slide on screen (its question stays as it is);
            // phones pick the new index up with the slide list they re-fetch on update_slides.
            synchronized (session) {
                List<PresentationSlideDto> before = session.getSlides() != null ? session.getSlides().getAddedSlides()
                        : null;
                String currentId = slideIdAt(before, session.getCurrentSlideIndex());
                String previousId = slideIdAt(before, session.getPreviousSlideIndex());
                session.setSlides(updated);
                List<PresentationSlideDto> after = updated != null ? updated.getAddedSlides() : null;
                if ("LIVE".equals(session.getSessionStatus())) {
                    Integer current = indexOfSlide(after, currentId);
                    if (current != null) {
                        session.setCurrentSlideIndex(current);
                    }
                    Integer previous = indexOfSlide(after, previousId);
                    if (previous != null) {
                        session.setPreviousSlideIndex(previous); // keeps the 3 s move grace on the right slide
                    }
                }
            }
        } else {
            session.setSlides(updated);
        }
        session.getResponseVersion().incrementAndGet();
        leaderboardCache.remove(sessionId);
        persistenceService.asyncUpdateTotalMcqSlides(sessionId, countGradedMcqSlides(session));
        sendUpdateSlideAnnouncementToStudents(session);
        return session;
    }

    private static String slideIdAt(List<PresentationSlideDto> slides, Integer index) {
        if (slides == null || index == null || index < 0 || index >= slides.size() || slides.get(index) == null) {
            return null;
        }
        return slides.get(index).getId();
    }

    private static Integer indexOfSlide(List<PresentationSlideDto> slides, String slideId) {
        if (slides == null || slideId == null) {
            return null;
        }
        for (int i = 0; i < slides.size(); i++) {
            if (slides.get(i) != null && slideId.equals(slides.get(i).getId())) {
                return i;
            }
        }
        return null;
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

    // ---- Game Show ----

    /** 1-based position among the deck's question slides, or null for a slide without a question. */
    private static Integer questionNumber(LiveSessionDto session, String slideId) {
        if (slideId == null || session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            return null;
        }
        int n = 0;
        for (PresentationSlideDto s : session.getSlides().getAddedSlides()) {
            if (s != null && s.getAddedQuestion() != null) {
                n++;
                if (slideId.equals(s.getId())) {
                    return n;
                }
            }
        }
        return null;
    }

    private static int totalQuestions(LiveSessionDto session) {
        if (session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            return 0;
        }
        int n = 0;
        for (PresentationSlideDto s : session.getSlides().getAddedSlides()) {
            if (s != null && s.getAddedQuestion() != null) {
                n++;
            }
        }
        return n;
    }

    /**
     * Start or move in Game Show: a question slide (re)opens after the get-ready countdown, and
     * its timer counts from then. Call while holding the session monitor.
     */
    private void enterGameSlide(LiveSessionDto session, long at) {
        GameShowState game = session.getGameState();
        game.setPodium(null);
        game.forgetRevealPayloads();
        PresentationSlideDto question = GameShowState.currentQuestionSlide(session);
        if (question != null) {
            long openAt = at + GameShowSettings.getReadySeconds(session.getGetReadySeconds()) * 1000L;
            session.setAnswerOpenAt(openAt);
            session.setSlideStartTimestamp(openAt);
            game.open(question.getId());
        } else {
            session.setAnswerOpenAt(null);
        }
        gameResultsChanged(session); // the set of asked questions changed
    }

    /** Which questions count may have changed: a cached leaderboard is stale. */
    private void gameResultsChanged(LiveSessionDto session) {
        session.getResponseVersion().incrementAndGet();
        leaderboardCache.remove(session.getSessionId());
    }

    private LiveSessionDto requireGameSession(String sessionId) {
        LiveSessionDto session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        if (!session.isGameShow()) {
            throw new VacademyException(GameShowSettings.GAME_OFF);
        }
        return session;
    }

    private static PresentationSlideDto requireLiveQuestion(LiveSessionDto session) {
        if (!"LIVE".equals(session.getSessionStatus())) {
            throw new VacademyException(GameShowSettings.NOT_LIVE);
        }
        PresentationSlideDto question = GameShowState.currentQuestionSlide(session);
        if (question == null) {
            throw new VacademyException(GameShowSettings.NOT_A_QUESTION);
        }
        return question;
    }

    /**
     * The presenter's request named a slide that is no longer current (it raced a move): refuse,
     * so the close / reveal never lands on the slide the presenter just moved to.
     */
    private static void requireExpectedSlide(PresentationSlideDto question, String expectedSlideId) {
        if (expectedSlideId != null && !expectedSlideId.equals(question.getId())) {
            throw new VacademyException(GameShowSettings.NOT_ON_SCREEN);
        }
    }

    /** Closes answers on the current question now. Repeat calls change nothing. */
    public Map<String, Object> closeGameQuestion(String sessionId) {
        return closeGameQuestion(sessionId, null);
    }

    /** As {@link #closeGameQuestion(String)}; a non-null expectedSlideId must be the current slide. */
    public Map<String, Object> closeGameQuestion(String sessionId, String expectedSlideId) {
        LiveSessionDto session = requireGameSession(sessionId);
        String slideId;
        boolean closedNow;
        String phase;
        synchronized (session) {
            PresentationSlideDto current = requireLiveQuestion(session);
            requireExpectedSlide(current, expectedSlideId);
            slideId = current.getId();
            closedNow = session.getGameState().close(slideId);
            phase = session.getGameState().phase(session, System.currentTimeMillis());
        }
        if (closedNow) {
            gameResultsChanged(session); // a closed question counts even when nobody answered
            broadcastGameEvent(session, questionClosedEvent(slideId));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("slide_id", slideId);
        result.put("game_phase", phase);
        return result;
    }

    /**
     * Closes the current question if still open, scores it and sends each learner their result.
     * Computed once per opening of the slide; repeat calls return the same payload.
     */
    public Map<String, Object> revealGameQuestion(String sessionId) {
        return revealGameQuestion(sessionId, null);
    }

    /** As {@link #revealGameQuestion(String)}; a non-null expectedSlideId must be the current slide. */
    public Map<String, Object> revealGameQuestion(String sessionId, String expectedSlideId) {
        LiveSessionDto session = requireGameSession(sessionId);
        GameShowState game = session.getGameState();
        GameShowState.Results results;
        synchronized (session) {
            PresentationSlideDto question = requireLiveQuestion(session);
            requireExpectedSlide(question, expectedSlideId);
            GameShowState.Results cached = game.reveal(question.getId());
            if (cached != null) {
                return cached.presenterPayload();
            }
            game.close(question.getId());
            Set<String> revealedBefore = new HashSet<>(game.revealedSlideIds());
            List<String> counted = countedAskedSlideIds(session);
            GameShowScoring.Board board = gameBoard(session, counted);
            results = revealResults(session, question, board, counted, revealedBefore);
            game.putReveal(question.getId(), results);
        }
        gameResultsChanged(session);
        sendPersonalGameEvents(session, results.learnerPayloads());
        return results.presenterPayload();
    }

    /** Final standings; each learner gets their GAME_FINAL. Repeat calls return the same payload. */
    public Map<String, Object> showGamePodium(String sessionId) {
        LiveSessionDto session = requireGameSession(sessionId);
        GameShowState game = session.getGameState();
        GameShowState.Results results;
        boolean live;
        synchronized (session) {
            if (!"LIVE".equals(session.getSessionStatus()) && !"FINISHED".equals(session.getSessionStatus())) {
                throw new VacademyException(GameShowSettings.NOT_STARTED);
            }
            GameShowState.Results cached = game.podium();
            if (cached != null) {
                return cached.presenterPayload();
            }
            live = "LIVE".equals(session.getSessionStatus());
            PresentationSlideDto question = live ? GameShowState.currentQuestionSlide(session) : null;
            if (question != null) {
                game.close(question.getId());
            }
            List<String> counted = countedAskedSlideIds(session);
            results = podiumResults(session, gameBoard(session, counted), counted);
            game.setPodium(results);
        }
        gameResultsChanged(session);
        if (live) {
            sendPersonalGameEvents(session, results.learnerPayloads());
        }
        return results.presenterPayload();
    }

    /** Switches the theme live (lobby included); learners get THEME_CHANGED. */
    public Map<String, Object> changeGameTheme(String sessionId, String themeId) {
        LiveSessionDto session = requireGameSession(sessionId);
        String theme = GameShowSettings.themeId(themeId);
        session.setThemeId(theme);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "THEME_CHANGED");
        event.put("theme_id", theme);
        broadcastGameEvent(session, event);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("theme_id", theme);
        return result;
    }

    // ---- avatars (any mode) ----

    /** A joined learner picks a built-in avatar; any photo of theirs is deleted. */
    public Map<String, Object> updateAvatar(String sessionId, String username, String participantToken,
            String avatar) {
        LiveSessionDto session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        // New endpoints: older cached apps never call them, so the legacy no-token pass does not apply.
        if (!StringUtils.hasText(participantToken)) {
            throw new VacademyException(NOT_JOINED);
        }
        ParticipantDto participant = requireParticipant(session, username, participantToken);
        if (!GameShowSettings.isBuiltInAvatar(avatar)) {
            throw new VacademyException(GameShowSettings.INVALID_AVATAR);
        }
        synchronized (session) {
            session.getAvatarImages().remove(participant.getAvatar());
            participant.setAvatar(avatar);
        }
        avatarChanged(session);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("avatar", avatar);
        return result;
    }

    /**
     * A joined learner uploads a photo (data URL). Kept in memory with the session only; each
     * upload gets a new img_ id, and the previous photo is deleted.
     */
    public Map<String, Object> uploadAvatarImage(String sessionId, String username, String participantToken,
            String image) {
        LiveSessionDto session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        // New endpoints: older cached apps never call them, so the legacy no-token pass does not apply.
        if (!StringUtils.hasText(participantToken)) {
            throw new VacademyException(NOT_JOINED);
        }
        ParticipantDto participant = requireParticipant(session, username, participantToken);
        if (!GameShowSettings.flag(session.getAllowCustomAvatars(), true)) {
            throw new VacademyException(GameShowSettings.PHOTOS_OFF);
        }
        AvatarImageStore.Image decoded = AvatarImageStore.parseDataUrl(image);
        String avatar;
        synchronized (session) {
            String previous = participant.getAvatar();
            avatar = session.getAvatarImages().add(participant.getUsername(),
                    GameShowSettings.isImageAvatar(previous) ? previous : null, decoded);
            participant.setAvatar(avatar);
        }
        avatarChanged(session);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("avatar", avatar);
        return result;
    }

    /** A stored photo avatar, or null when the session or the id is unknown. */
    public AvatarImageStore.Image getAvatarImage(String sessionId, String avatarId) {
        LiveSessionDto session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null || !GameShowSettings.isImageAvatar(avatarId)) {
            return null;
        }
        return session.getAvatarImages().get(avatarId);
    }

    /**
     * Presenter moderation: deletes the learner's photo, gives them a random built-in avatar and
     * tells their phone (game_event AVATAR_RESET).
     */
    public Map<String, Object> resetAvatar(String sessionId, String username) {
        LiveSessionDto session = sessionId == null ? null : sessions.get(sessionId);
        if (session == null) {
            throw new VacademyException(SESSION_NOT_FOUND);
        }
        ParticipantDto participant = findParticipant(session, username);
        if (participant == null) {
            throw new VacademyException(GameShowSettings.LEARNER_NOT_FOUND);
        }
        String avatar;
        synchronized (session) {
            String previous = participant.getAvatar();
            session.getAvatarImages().remove(previous);
            avatar = GameShowSettings.randomBuiltInAvatar(previous);
            participant.setAvatar(avatar);
        }
        avatarChanged(session);
        String name = participant.getUsername();
        SseEmitter emitter = session.getStudentEmitters() != null ? session.getStudentEmitters().get(name) : null;
        if (emitter != null) {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("type", "AVATAR_RESET");
            event.put("avatar", avatar);
            sendPersonalGameEvents(session, Map.of(name, event));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("username", name);
        result.put("avatar", avatar);
        return result;
    }

    private void avatarChanged(LiveSessionDto session) {
        leaderboardCache.remove(session.getSessionId());
        notifyTeacherAboutParticipants(session);
    }

    /**
     * Asked questions that count, in the order they were opened: closed by the presenter or
     * answered by someone. A question skipped past before anyone answered does not break streaks.
     * Call while holding the session monitor.
     */
    private static List<String> countedAskedSlideIds(LiveSessionDto session) {
        GameShowState game = session.getGameState();
        List<String> counted = new ArrayList<>();
        for (String id : game.askedSlideIds()) {
            if (game.isClosed(id) || !responsesSnapshot(session, id).isEmpty()) {
                counted.add(id);
            }
        }
        return counted;
    }

    private static Map<String, ParticipantResponseDto> latestByUser(LiveSessionDto session, String slideId) {
        Map<String, ParticipantResponseDto> latest = new LinkedHashMap<>();
        for (ParticipantResponseDto r : responsesSnapshot(session, slideId)) {
            latest.put(r.getUsername(), r); // append order: the last one wins
        }
        return latest;
    }

    /** Scored in Game Show: graded MCQ (not a poll) or NUMERIC with a key. */
    private static boolean isGameScored(AnswerKey key) {
        return key.isGradedMcq() || ("NUMERIC".equals(key.type()) && !key.numericAnswers().isEmpty());
    }

    /** Credit 0..1, or null when the response cannot be graded (counts as no answer). */
    private static Double gameCredit(AnswerKey key, ParticipantResponseDto response) {
        if (response == null || response.getResponseData() == null) {
            return null;
        }
        if ("MCQM".equals(key.type())) {
            List<String> selected = response.getResponseData().getSelectedOptionIds();
            return selected == null ? null : GameShowScoring.multiSelectCredit(key.correctOptionIds(), selected);
        }
        Boolean correct = grade(key, response);
        return correct == null ? null : (correct ? 1.0 : 0.0);
    }

    private GameShowScoring.Board gameBoard(LiveSessionDto session, List<String> slideIds) {
        Map<String, PresentationSlideDto> byId = new HashMap<>();
        if (session.getSlides() != null && session.getSlides().getAddedSlides() != null) {
            for (PresentationSlideDto s : session.getSlides().getAddedSlides()) {
                if (s != null && s.getId() != null) {
                    byId.putIfAbsent(s.getId(), s);
                }
            }
        }
        List<GameShowScoring.Question> questions = new ArrayList<>();
        for (String id : slideIds) {
            PresentationSlideDto slide = byId.get(id);
            if (slide == null || slide.getAddedQuestion() == null) {
                continue;
            }
            AnswerKey key = answerKey(slide.getAddedQuestion());
            boolean scored = isGameScored(key);
            Map<String, GameShowScoring.Answer> answers = new HashMap<>();
            if (scored) {
                for (ParticipantResponseDto r : latestByUser(session, id).values()) {
                    Double credit = gameCredit(key, r);
                    if (credit != null) {
                        answers.put(r.getUsername(), new GameShowScoring.Answer(credit,
                                r.getTimeToResponseMillis() != null ? r.getTimeToResponseMillis() : 0L));
                    }
                }
            }
            questions.add(new GameShowScoring.Question(id, scored, answers));
        }
        List<String> players = new ArrayList<>();
        for (ParticipantDto p : session.getParticipants()) {
            players.add(p.getUsername());
        }
        return GameShowScoring.compute(questions, players, session.getDefaultSecondsForQuestion(),
                GameShowSettings.flag(session.getSpeedScoring(), true), session.getStreakMode());
    }

    private static Map<String, String> avatars(LiveSessionDto session) {
        Map<String, String> avatars = new HashMap<>();
        for (ParticipantDto p : session.getParticipants()) {
            if (p.getUsername() != null && p.getAvatar() != null) {
                avatars.put(p.getUsername(), p.getAvatar());
            }
        }
        return avatars;
    }

    /** Correct option ids in option order; empty for polls and non-MCQ questions. */
    private static List<String> correctOptionIdsInOrder(QuestionDTO question, AnswerKey key) {
        List<String> ids = new ArrayList<>();
        if (key.isGradedMcq() && question.getOptions() != null) {
            for (OptionDTO o : question.getOptions()) {
                if (o != null && key.correctOptionIds().contains(o.getId())) {
                    ids.add(o.getId());
                }
            }
        }
        return ids;
    }

    /** The accepted answer as text for NUMERIC and ONE_WORD questions, else null. */
    private static String correctAnswerText(AnswerKey key) {
        if ("NUMERIC".equals(key.type())) {
            if (StringUtils.hasText(key.answer())) {
                return key.answer().trim();
            }
            if (!key.numericAnswers().isEmpty()) {
                return key.numericAnswers().stream().map(n -> n.stripTrailingZeros().toPlainString())
                        .collect(Collectors.joining(" / "));
            }
            return null;
        }
        if ("ONE_WORD".equals(key.type()) && StringUtils.hasText(key.answer())) {
            return key.answer().trim();
        }
        return null;
    }

    /** One row per option (in option order) with how many learners picked it; empty for non-MCQ. */
    private static List<Map<String, Object>> distribution(QuestionDTO question, AnswerKey key,
            Collection<ParticipantResponseDto> latest) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (!key.isMcq() || question.getOptions() == null) {
            return rows;
        }
        Map<String, Integer> counts = new HashMap<>();
        for (ParticipantResponseDto r : latest) {
            List<String> selected = r.getResponseData() != null ? r.getResponseData().getSelectedOptionIds() : null;
            if (selected != null) {
                for (String id : new LinkedHashSet<>(selected)) {
                    counts.merge(id, 1, Integer::sum);
                }
            }
        }
        for (OptionDTO o : question.getOptions()) {
            if (o == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("option_id", o.getId());
            row.put("count", counts.getOrDefault(o.getId(), 0));
            rows.add(row);
        }
        return rows;
    }

    private static Map<String, Object> person(String name, String avatar) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("avatar", avatar);
        return m;
    }

    private static Map<String, Object> neighbour(GameShowScoring.Player other, long gap) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", maskEmail(other.getUsername()));
        m.put("gap", gap);
        return m;
    }

    private static Map<String, Object> questionClosedEvent(String slideId) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "QUESTION_CLOSED");
        event.put("slide_id", slideId);
        return event;
    }

    private GameShowState.Results revealResults(LiveSessionDto session, PresentationSlideDto slide,
            GameShowScoring.Board board, List<String> counted, Set<String> revealedBefore) {
        boolean shareRanks = !Boolean.FALSE.equals(session.getShowResultsAtLastSlide());
        String slideId = slide.getId();
        QuestionDTO question = slide.getAddedQuestion();
        AnswerKey key = answerKey(question);
        boolean scored = board.isScored(slideId);
        Integer number = questionNumber(session, slideId);
        int total = totalQuestions(session);
        List<String> correctIds = correctOptionIdsInOrder(question, key);
        String correctText = correctAnswerText(key);
        Map<String, String> avatars = avatars(session);
        Map<String, ParticipantResponseDto> latest = latestByUser(session, slideId);
        List<GameShowScoring.Player> ranked = board.ranked();

        // Rank before = over the questions revealed before this one; none scored yet = no change.
        List<String> before = new ArrayList<>();
        for (String id : counted) {
            if (!id.equals(slideId) && revealedBefore.contains(id)) {
                before.add(id);
            }
        }
        boolean hasBefore = before.stream().anyMatch(board::isScored);
        Map<String, Integer> ranksBefore = hasBefore ? board.ranksOver(before) : Map.of();

        Map<String, Integer> rankChange = new HashMap<>();
        int correctCount = 0;
        int streak3Plus = 0;
        GameShowScoring.Player fastest = null;
        long fastestMs = Long.MAX_VALUE;
        GameShowScoring.Player climber = null;
        int climb = 0;
        for (GameShowScoring.Player p : ranked) {
            Integer was = ranksBefore.get(p.getUsername());
            int change = was != null ? was - p.getRank() : 0;
            rankChange.put(p.getUsername(), change);
            if (change > climb) { // ranked best-first, so a tie keeps the better final rank
                climb = change;
                climber = p;
            }
            GameShowScoring.Outcome o = board.outcome(slideId, p.getUsername());
            if (o == null) {
                continue;
            }
            if (o.streak() >= 3) {
                streak3Plus++;
            }
            if (o.fullyCorrect()) {
                correctCount++;
                long t = o.timeMs() != null ? o.timeMs() : 0L;
                if (t < fastestMs) {
                    fastestMs = t;
                    fastest = p;
                }
            }
        }

        Map<String, Object> presenter = new LinkedHashMap<>();
        presenter.put("slide_id", slideId);
        presenter.put("question_number", number);
        presenter.put("total_questions", total);
        presenter.put("scored", scored);
        presenter.put("correct_option_ids", correctIds);
        presenter.put("correct_answer_text", correctText); // numeric / one-word answer to show on the big screen
        presenter.put("distribution", distribution(question, key, latest.values()));
        presenter.put("answered_count", latest.size());
        presenter.put("correct_count", correctCount);
        presenter.put("total_players", ranked.size());
        Map<String, Object> fastestRow = null;
        if (fastest != null) {
            fastestRow = person(fastest.getUsername(), avatars.get(fastest.getUsername()));
            fastestRow.put("time_ms", fastestMs);
        }
        presenter.put("fastest_correct", fastestRow);
        List<Map<String, Object>> top = new ArrayList<>();
        for (GameShowScoring.Player p : ranked.subList(0, Math.min(5, ranked.size()))) {
            GameShowScoring.Outcome o = board.outcome(slideId, p.getUsername());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("rank", p.getRank());
            row.put("name", p.getUsername());
            row.put("avatar", avatars.get(p.getUsername()));
            row.put("score", p.getTotal());
            row.put("points", o != null ? o.points() : 0);
            row.put("rank_change", rankChange.get(p.getUsername()));
            row.put("streak", o != null ? o.streak() : p.getStreak());
            // How fast this player answered this question, right or wrong; null = no answer / unscored
            row.put("time_ms", o != null ? o.timeMs() : null);
            row.put("result", o != null ? o.result() : null);
            top.add(row);
        }
        presenter.put("top", top);
        presenter.put("streak_3_plus_count", streak3Plus);
        Map<String, Object> climbRow = null;
        if (climber != null) {
            climbRow = person(climber.getUsername(), avatars.get(climber.getUsername()));
            climbRow.put("places", climb);
        }
        presenter.put("biggest_climb", climbRow);

        Map<String, Map<String, Object>> learners = new HashMap<>();
        boolean phonesSeeResult = !Boolean.FALSE.equals(session.getPhoneShowResult());
        for (int i = 0; i < ranked.size(); i++) {
            GameShowScoring.Player p = ranked.get(i);
            GameShowScoring.Outcome o = board.outcome(slideId, p.getUsername());
            if (!phonesSeeResult) {
                // "Phones show right / wrong" is off: only whether this phone's answer was saved
                learners.put(p.getUsername(), hiddenResult(slideId, number, scored, latest.containsKey(p.getUsername())));
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "QUESTION_RESULT");
            m.put("slide_id", slideId);
            m.put("question_number", number);
            m.put("scored", scored);
            m.put("correct_option_ids", correctIds);
            m.put("correct_answer_text", correctText);
            m.put("result", o != null ? o.result()
                    : (scored ? GameShowScoring.NO_ANSWER : GameShowScoring.UNSCORED));
            m.put("points", o != null ? o.points() : 0);
            m.put("base_points", o != null ? o.basePoints() : 0);
            m.put("streak_bonus", o != null ? o.streakBonus() : 0);
            m.put("streak", o != null ? o.streak() : p.getStreak());
            m.put("total_score", p.getTotal());
            // "Leaderboard at the end: Do not show" -> phones get their own result only: no rank, no names.
            m.put("ranks_shared", shareRanks);
            m.put("rank", shareRanks ? p.getRank() : null);
            m.put("rank_change", shareRanks ? rankChange.get(p.getUsername()) : null);
            m.put("total_players", shareRanks ? ranked.size() : null);
            m.put("ahead", shareRanks && i > 0
                    ? neighbour(ranked.get(i - 1), ranked.get(i - 1).getTotal() - p.getTotal())
                    : null);
            m.put("behind", shareRanks && i + 1 < ranked.size()
                    ? neighbour(ranked.get(i + 1), p.getTotal() - ranked.get(i + 1).getTotal())
                    : null);
            learners.put(p.getUsername(), m);
        }
        return new GameShowState.Results(presenter, learners);
    }

    /**
     * Learner QUESTION_RESULT without right / wrong, points, total or rank. "answered" comes from
     * the responses themselves, so an unscored (poll / typed) answer also counts as saved.
     */
    private static Map<String, Object> hiddenResult(String slideId, Integer number, boolean scored,
            boolean answered) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "QUESTION_RESULT");
        m.put("slide_id", slideId);
        m.put("question_number", number);
        m.put("scored", scored);
        m.put("results_hidden", true);
        m.put("result", answered ? GameShowScoring.ANSWERED
                : (scored ? GameShowScoring.NO_ANSWER : GameShowScoring.UNSCORED));
        m.put("correct_option_ids", List.of());
        m.put("correct_answer_text", null);
        m.put("points", 0);
        m.put("base_points", 0);
        m.put("streak_bonus", 0);
        m.put("streak", 0);
        m.put("total_score", null);
        m.put("ranks_shared", false);
        m.put("rank", null);
        m.put("rank_change", null);
        m.put("total_players", null);
        m.put("ahead", null);
        m.put("behind", null);
        return m;
    }

    private static String medal(GameShowScoring.Player p) {
        if (p.getTotal() <= 0) {
            return null; // nobody earns a medal for zero points
        }
        return switch (p.getRank()) {
            case 1 -> "GOLD";
            case 2 -> "SILVER";
            case 3 -> "BRONZE";
            default -> null;
        };
    }

    private GameShowState.Results podiumResults(LiveSessionDto session, GameShowScoring.Board board,
            List<String> counted) {
        boolean shareRanks = !Boolean.FALSE.equals(session.getShowResultsAtLastSlide());
        Map<String, String> avatars = avatars(session);
        List<GameShowScoring.Player> ranked = board.ranked();
        List<Map<String, Object>> entries = new ArrayList<>();
        Map<String, Map<String, Object>> learners = new HashMap<>();
        long accuracySum = 0;
        PresentationSlideDto finalSlide = currentSlide(session);
        String finalSlideId = finalSlide != null ? finalSlide.getId() : null; // the slide the podium was shown on
        for (GameShowScoring.Player p : ranked) {
            accuracySum += p.getAccuracy();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("rank", p.getRank());
            row.put("name", p.getUsername());
            row.put("avatar", avatars.get(p.getUsername()));
            row.put("score", p.getTotal());
            row.put("correct_count", p.getCorrect());
            row.put("scored_questions", p.getScored());
            row.put("accuracy", p.getAccuracy());
            row.put("best_streak", p.getBestStreak());
            entries.add(row);

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "GAME_FINAL");
            m.put("slide_id", finalSlideId);
            m.put("ranks_shared", shareRanks);
            m.put("rank", shareRanks ? p.getRank() : null);
            m.put("total_players", shareRanks ? ranked.size() : null);
            m.put("score", p.getTotal());
            m.put("correct_count", p.getCorrect());
            m.put("scored_questions", p.getScored());
            m.put("accuracy", p.getAccuracy());
            m.put("best_streak", p.getBestStreak());
            m.put("medal", shareRanks ? medal(p) : null);
            learners.put(p.getUsername(), m);
        }
        Map<String, Object> presenter = new LinkedHashMap<>();
        presenter.put("ranks_shared", shareRanks); // false: the big screen shows a wrap-up without names
        presenter.put("entries", entries);
        presenter.put("players", ranked.size());
        presenter.put("questions", counted.size());
        presenter.put("average_accuracy", ranked.isEmpty() ? 0 : (int) Math.round((double) accuracySum / ranked.size()));
        return new GameShowState.Results(presenter, learners);
    }

    /** The same game_event to every connected learner, off the request thread. */
    private void broadcastGameEvent(LiveSessionDto session, Map<String, Object> event) {
        if (session.getStudentEmitters() == null || session.getStudentEmitters().isEmpty()) {
            return;
        }
        final Map<String, SseEmitter> snapshot = new HashMap<>(session.getStudentEmitters());
        broadcastExecutor.submit(() -> {
            for (SseEmitter emitter : snapshot.values()) {
                try {
                    emitter.send(SseEmitter.event().name(GameShowSettings.LEARNER_EVENT)
                            .id(UUID.randomUUID().toString()).data(event));
                } catch (IllegalStateException | IOException e) {
                    // Emitter already closed — its completion handler removes it.
                }
            }
        });
    }

    /** Each connected learner's own game_event, off the request thread. */
    private void sendPersonalGameEvents(LiveSessionDto session, Map<String, Map<String, Object>> byUsername) {
        if (session.getStudentEmitters() == null || session.getStudentEmitters().isEmpty()) {
            return;
        }
        final Map<String, SseEmitter> snapshot = new HashMap<>(session.getStudentEmitters());
        broadcastExecutor.submit(() -> {
            for (Map.Entry<String, SseEmitter> entry : snapshot.entrySet()) {
                Map<String, Object> event = byUsername.get(entry.getKey());
                if (event == null) {
                    continue;
                }
                try {
                    entry.getValue().send(SseEmitter.event().name(GameShowSettings.LEARNER_EVENT)
                            .id(UUID.randomUUID().toString()).data(event));
                } catch (IllegalStateException | IOException e) {
                    // Emitter already closed — its completion handler removes it.
                }
            }
        });
    }

    /** On (re)connect: the learner's cached result, QUESTION_CLOSED, or final card for the current phase. */
    private void resendGameState(LiveSessionDto session, SseEmitter emitter, String username) {
        GameShowState game = session.getGameState();
        String phase = game.phase(session, System.currentTimeMillis());
        Map<String, Object> event = null;
        if (GameShowSettings.PHASE_PODIUM.equals(phase)) {
            GameShowState.Results podium = game.podium();
            event = podium != null ? podium.learnerPayloads().get(username) : null;
        } else if (GameShowSettings.PHASE_REVEALED.equals(phase) || GameShowSettings.PHASE_CLOSED.equals(phase)) {
            PresentationSlideDto question = GameShowState.currentQuestionSlide(session);
            if (question != null) {
                GameShowState.Results revealed = game.reveal(question.getId());
                if (revealed != null) {
                    event = revealed.learnerPayloads().get(username);
                } else if (game.isClosed(question.getId())) {
                    event = questionClosedEvent(question.getId());
                }
            }
        }
        if (event == null) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(GameShowSettings.LEARNER_EVENT).id(UUID.randomUUID().toString())
                    .data(event));
        } catch (IOException | IllegalStateException e) {
            log.debug("Error re-sending game state to a student in session {}: {}", session.getSessionId(),
                    e.getMessage());
        }
    }

    /** Answered count on the current question; players = participants not INACTIVE. */
    private Map<String, Object> gameAnswerCount(LiveSessionDto session) {
        PresentationSlideDto question = "LIVE".equals(session.getSessionStatus())
                ? GameShowState.currentQuestionSlide(session)
                : null;
        String slideId = question != null ? question.getId() : null;
        Set<String> playerNames = new HashSet<>();
        for (ParticipantDto p : session.getParticipants()) {
            if (!"INACTIVE".equals(p.getStatus())) {
                playerNames.add(p.getUsername());
            }
        }
        int players = playerNames.size();
        // Only answers from those players: someone who answered and then left must not make
        // "answered" reach "players" early (or read 5 of 4).
        int answered = 0;
        if (slideId != null) {
            for (String username : latestByUser(session, slideId).keySet()) {
                if (playerNames.contains(username)) {
                    answered++;
                }
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("slide_id", slideId);
        payload.put("answered", answered);
        payload.put("players", players);
        return payload;
    }

    private void processPendingGameAnswerCounts() {
        try {
            for (String sessionId : new ArrayList<>(pendingGameAnswerCounts)) {
                pendingGameAnswerCounts.remove(sessionId);
                LiveSessionDto session = sessions.get(sessionId);
                SseEmitter teacher = session != null ? session.getTeacherEmitter() : null;
                if (teacher == null || !session.isGameShow()) {
                    continue;
                }
                try {
                    teacher.send(SseEmitter.event().name(GameShowSettings.ANSWER_COUNT_EVENT)
                            .id(UUID.randomUUID().toString()).data(gameAnswerCount(session)));
                } catch (Exception e) {
                    log.debug("Could not send game_answer_count to presenter, session {}: {}", sessionId,
                            e.getMessage());
                }
            }
        } catch (Exception e) {
            // Never let an exception kill the scheduled task.
            log.error("Error pushing Game Show answered counts to presenters", e);
        }
    }

    /** Game Show leaderboard: game totals, ranked like the game; time = summed time of fully correct answers. */
    private List<LeaderboardEntryDto> computeGameLeaderboard(LiveSessionDto session) {
        List<String> counted;
        synchronized (session) {
            counted = countedAskedSlideIds(session);
        }
        GameShowScoring.Board board = gameBoard(session, counted);
        Map<String, String> avatars = avatars(session);
        List<LeaderboardEntryDto> entries = new ArrayList<>();
        for (GameShowScoring.Player p : board.ranked()) {
            entries.add(new LeaderboardEntryDto(p.getRank(), p.getUsername(), (double) p.getTotal(),
                    p.getCorrectTimeMs(), p.getCorrect(), p.getWrong() + p.getPartial(), p.getUnanswered(),
                    p.getScored(), avatars.get(p.getUsername()), p.getBestStreak(), p.getScored()));
        }
        return entries;
    }

    /**
     * Called by the sweep just before a Game Show session leaves memory: keeps the leaderboard the
     * three read paths returned while it was in memory. A failure here never blocks the sweep.
     */
    private void keepFinalGameBoard(LiveSessionDto session, long now) {
        try {
            List<LeaderboardEntryDto> entries = computeLeaderboardInMemory(session);
            if (!entries.isEmpty()) {
                finishedGameBoards.put(session.getSessionId(), entries, session.getShowResultsAtLastSlide(), now);
            }
        } catch (Exception e) {
            log.warn("Could not keep the final Game Show leaderboard of session {}: {}", session.getSessionId(),
                    e.getMessage());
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
        if (session == null) {
            // A Game Show swept from memory: its final game leaderboard, not the DB's Classic scoring.
            FinishedGameBoards.Board kept = finishedGameBoards.get(sessionId, now);
            if (kept != null) {
                return kept.entries();
            }
        }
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
            FinishedGameBoards.Board kept = finishedGameBoards.get(sessionId, System.currentTimeMillis());
            if (kept != null) {
                showResults = kept.showResultsAtLastSlide();
            } else {
                Optional<LiveSessionRecord> record = persistenceService.findSession(sessionId);
                if (record.isEmpty()) {
                    throw new VacademyException(SESSION_NOT_FOUND);
                }
                showResults = record.get().getShowResultsAtLastSlide();
            }
        }
        if (Boolean.FALSE.equals(showResults)) {
            throw new VacademyException("Results are not shared for this session.");
        }
        return computeLeaderboard(sessionId).stream().map(LiveSessionService::forLearners).toList();
    }

    private static LeaderboardEntryDto forLearners(LeaderboardEntryDto e) {
        return new LeaderboardEntryDto(e.getRank(), maskEmail(e.getUsername()), e.getTotalScore(),
                e.getTotalTimeMillis(), e.getCorrectCount(), e.getWrongCount(), e.getUnansweredCount(),
                e.getTotalMcqQuestions(), e.getAvatar(), e.getBestStreak(), e.getScoredQuestions());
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
        if (session.isGameShow()) {
            return computeGameLeaderboard(session);
        }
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
