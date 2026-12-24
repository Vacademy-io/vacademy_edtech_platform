package vacademy.io.community_service.feature.session.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vacademy.io.community_service.feature.presentation.controller.PresentationAccess;
import vacademy.io.community_service.feature.presentation.controller.PresentationReadAccess;
import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.session.dto.admin.*;
import vacademy.io.community_service.feature.session.manager.LiveSessionPersistenceService;
import vacademy.io.community_service.feature.session.manager.LiveSessionService;
import vacademy.io.community_service.feature.session.manager.PresenterKeyService;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/community-service/engage/admin")
public class AdminSessionController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AdminSessionController.class);

    /**
     * Named with "token" so the shared Sentry scrubber and request logging redact them like any
     * other credential.
     */
    private static final String PRESENTER_KEY_HEADER = "X-Presenter-Token";
    private static final String PRESENTER_KEY_PARAM = "presenter_token";

    @Autowired
    LiveSessionService liveSessionService;

    @Autowired
    PresenterKeyService presenterKeyService;

    @Autowired
    LiveSessionPersistenceService persistenceService;

    @Autowired
    PresentationAccess presentationAccess;

    @Autowired
    PresentationReadAccess presentationReadAccess;

    @Autowired
    @Qualifier("sseHeartbeatScheduler")
    private ScheduledExecutorService sseHeartbeatScheduler;

    /** The deck named in source_id, whatever source says, is for staff of its institute ({@link PresentationReadAccess}). */
    @PostMapping("/create")
    public ResponseEntity<LiveSessionDto> createSession(@RequestBody CreateSessionDto createSessionDto,
            @RequestHeader(value = "clientId", required = false) String clientId) {
        presentationReadAccess.toDeck(PresentationReadAccess.CREATE, createSessionDto.getSourceId(), clientId);
        LiveSessionDto sessionDto = liveSessionService.createSession(createSessionDto);
        return ResponseEntity.ok(sessionDto);
    }

    /**
     * Same as /create, and also returns a presenter key. Every later presenter call on this
     * session has to carry that key. EventSource cannot set headers, so the read calls also
     * accept it as ?presenter_token=.
     */
    @PostMapping("/v2/create")
    public ResponseEntity<CreateSessionV2ResponseDto> createSessionV2(@RequestBody CreateSessionDto createSessionDto,
            @RequestHeader(value = "clientId", required = false) String clientId) {
        presentationReadAccess.toDeck(PresentationReadAccess.CREATE_V2, createSessionDto.getSourceId(), clientId);
        LiveSessionDto sessionDto = liveSessionService.createSession(createSessionDto);
        String presenterKey = presenterKeyService.issue(sessionDto.getSessionId());
        return ResponseEntity.ok(new CreateSessionV2ResponseDto(sessionDto, presenterKey));
    }

    @GetMapping("/{sessionId}")
    public SseEmitter presenterStream(@PathVariable String sessionId,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey,
            @RequestParam(value = PRESENTER_KEY_PARAM, required = false) String queryKey) {
        requirePresenterKey(sessionId, presenterKey, queryKey);

        SseEmitter emitter = new SseEmitter(3L * 60 * 60 * 1000); // 3 hours, for example

        Runnable heartbeatTask = () -> {
            try {
                emitter.send(
                        SseEmitter.event().name("presenter_heartbeat").id(UUID.randomUUID().toString()).data("ping"));
            } catch (IOException | IllegalStateException ignored) {
                // Emitter already closed; its close callback cancels this future.
            }
        };
        ScheduledFuture<?> heartbeatFuture =
                sseHeartbeatScheduler.scheduleAtFixedRate(heartbeatTask, 30, 30, TimeUnit.SECONDS);

        // The service registers the emitter's only close callbacks (Spring keeps one per event)
        // and runs the heartbeat cancel from them too.
        liveSessionService.setPresenterEmitter(sessionId, emitter, true, () -> heartbeatFuture.cancel(false));

        return emitter;
    }

    @PostMapping("/start")
    public ResponseEntity<LiveSessionDto> startSession(@RequestBody StartPresentationDto startPresentationDto,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(startPresentationDto.getSessionId(), presenterKey, null);
        LiveSessionDto liveSessionDto = liveSessionService.startSession(startPresentationDto);
        return ResponseEntity.ok(liveSessionDto);
    }

    @PostMapping("/move")
    public ResponseEntity<LiveSessionDto> moveTo(@RequestBody StartPresentationDto startPresentationDto,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(startPresentationDto.getSessionId(), presenterKey, null);
        LiveSessionDto liveSessionDto = liveSessionService.moveTo(startPresentationDto);
        return ResponseEntity.ok(liveSessionDto);
    }

    @PostMapping("/finish")
    public ResponseEntity<LiveSessionDto> finishSession(@RequestBody StartPresentationDto startPresentationDto,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(startPresentationDto.getSessionId(), presenterKey, null);
        LiveSessionDto liveSessionDto = liveSessionService.finishSession(startPresentationDto);
        presenterKeyService.retire(startPresentationDto.getSessionId());
        return ResponseEntity.ok(liveSessionDto);
    }

    @PostMapping("/finish-send-notifications")
    public ResponseEntity<LiveSessionDto> sendParticipantNotifications(
            @RequestBody NotifyPresentationRequestDto notifyPresentationRequestDto,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(notifyPresentationRequestDto.getSessionId(), presenterKey, null);
        LiveSessionDto liveSessionDto = liveSessionService.sendParticipantNotifications(notifyPresentationRequestDto);
        return ResponseEntity.ok(liveSessionDto);
    }

    @PostMapping("/add-slide-in-session")
    public ResponseEntity<LiveSessionDto> addSlideInLiveSession(@RequestBody PresentationSlideDto presentationSlideDto,
            @RequestParam String sessionId, @RequestParam Integer afterSlideOrder,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(sessionId, presenterKey, null);
        LiveSessionDto liveSessionDto = liveSessionService.addSlideInLiveSession(presentationSlideDto, sessionId,
                afterSlideOrder);
        return ResponseEntity.ok(liveSessionDto);
    }

    // ---- Game Show (presenter key only; a CLASSIC session answers "Game Show mode is off") ----

    /**
     * Closes answers on the current question now. Optional body {slide_id}: refused when the
     * session has moved to another slide (a close racing a move must not close the new slide).
     */
    @PostMapping("/{sessionId}/game/close")
    public ResponseEntity<Map<String, Object>> closeGameQuestion(@PathVariable String sessionId,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(sessionId, presenterKey, null);
        return ResponseEntity.ok(liveSessionService.closeGameQuestion(sessionId,
                body != null ? body.get("slide_id") : null));
    }

    /**
     * Closes if open, scores the question, sends each learner their result; returns the reveal.
     * Optional body {slide_id}, checked like close.
     */
    @PostMapping("/{sessionId}/game/reveal")
    public ResponseEntity<Map<String, Object>> revealGameQuestion(@PathVariable String sessionId,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(sessionId, presenterKey, null);
        return ResponseEntity.ok(liveSessionService.revealGameQuestion(sessionId,
                body != null ? body.get("slide_id") : null));
    }

    /** Final standings; each learner gets their final card. */
    @PostMapping("/{sessionId}/game/podium")
    public ResponseEntity<Map<String, Object>> showGamePodium(@PathVariable String sessionId,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(sessionId, presenterKey, null);
        return ResponseEntity.ok(liveSessionService.showGamePodium(sessionId));
    }

    /** Body {theme_id}; unknown ids become the default theme. */
    @PostMapping("/{sessionId}/game/theme")
    public ResponseEntity<Map<String, Object>> changeGameTheme(@PathVariable String sessionId,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(sessionId, presenterKey, null);
        return ResponseEntity.ok(liveSessionService.changeGameTheme(sessionId, body != null ? body.get("theme_id") : null));
    }

    /** Moderation, any mode: body {username}; replaces the learner's avatar with a random built-in one. */
    @PostMapping("/{sessionId}/avatar-reset")
    public ResponseEntity<Map<String, Object>> resetAvatar(@PathVariable String sessionId,
            @RequestBody(required = false) Map<String, String> body,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey) {
        requirePresenterKey(sessionId, presenterKey, null);
        return ResponseEntity.ok(liveSessionService.resetAvatar(sessionId, body != null ? body.get("username") : null));
    }

    // New endpoint to get slide responses
    @GetMapping("/{sessionId}/slide/{slideId}/responses")
    public ResponseEntity<List<AdminSlideResponseViewDto>> getSlideResponses(
            @PathVariable String sessionId,
            @PathVariable String slideId,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey,
            @RequestParam(value = PRESENTER_KEY_PARAM, required = false) String queryKey) {
        requirePresenterKeyOrStaff(sessionId, presenterKey, queryKey);
        List<AdminSlideResponseViewDto> responses = liveSessionService.getSlideResponses(sessionId, slideId);
        return ResponseEntity.ok(responses);
    }

    // Leaderboard endpoint - JSON
    @GetMapping("/{sessionId}/leaderboard")
    public ResponseEntity<List<LeaderboardEntryDto>> getLeaderboard(@PathVariable String sessionId,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey,
            @RequestParam(value = PRESENTER_KEY_PARAM, required = false) String queryKey) {
        requirePresenterKeyOrStaff(sessionId, presenterKey, queryKey);
        List<LeaderboardEntryDto> leaderboard = liveSessionService.computeLeaderboard(sessionId);
        return ResponseEntity.ok(leaderboard);
    }

    // Session history for a presentation (DB-backed, works even after in-memory cleanup)
    // Staff of the deck's institute only (lists invite codes).
    @GetMapping("/presentation/{presentationId}/sessions")
    public ResponseEntity<List<Map<String, Object>>> getSessionHistory(
            @PathVariable String presentationId,
            @RequestHeader(value = "clientId", required = false) String clientId) {
        presentationAccess.toPresentation(presentationId, clientId);
        return ResponseEntity.ok(persistenceService.getSessionHistoryForPresentation(presentationId));
    }

    // Leaderboard endpoint - CSV download
    @GetMapping("/{sessionId}/leaderboard/csv")
    public ResponseEntity<String> getLeaderboardCsv(@PathVariable String sessionId,
            @RequestHeader(value = PRESENTER_KEY_HEADER, required = false) String presenterKey,
            @RequestParam(value = PRESENTER_KEY_PARAM, required = false) String queryKey) {
        requirePresenterKeyOrStaff(sessionId, presenterKey, queryKey);
        List<LeaderboardEntryDto> leaderboard = liveSessionService.computeLeaderboard(sessionId);
        // Game Show rows carry best streak and scored questions; CLASSIC rows are as before.
        boolean game = !leaderboard.isEmpty() && leaderboard.get(0).getBestStreak() != null;
        StringBuilder csv = new StringBuilder();
        csv.append("Rank,Username,Score,Total Time (ms),Correct,Wrong,Unanswered,Total MCQ Questions")
                .append(game ? ",Best Streak,Scored Questions" : "").append("\n");
        for (LeaderboardEntryDto entry : leaderboard) {
            csv.append(entry.getRank()).append(",")
                    .append("\"").append(entry.getUsername().replace("\"", "\"\"")).append("\",")
                    .append(entry.getTotalScore()).append(",")
                    .append(entry.getTotalTimeMillis()).append(",")
                    .append(entry.getCorrectCount()).append(",")
                    .append(entry.getWrongCount()).append(",")
                    .append(entry.getUnansweredCount()).append(",")
                    .append(entry.getTotalMcqQuestions());
            if (game) {
                csv.append(",").append(entry.getBestStreak()).append(",").append(entry.getScoredQuestions());
            }
            csv.append("\n");
        }
        return ResponseEntity.ok()
                .header("Content-Type", "text/csv")
                .header("Content-Disposition", "attachment; filename=leaderboard_" + sessionId + ".csv")
                .body(csv.toString());
    }

    /**
     * The content type is set here because a presenter stream or CSV request can arrive with an
     * Accept header that has no JSON in it, and the refusal still has to be written as a 403.
     */
    @ExceptionHandler(PresenterKeyRejectedException.class)
    public ResponseEntity<Map<String, String>> handlePresenterKeyRejected() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("code", "FORBIDDEN", "message", "Presenter key required"));
    }

    /**
     * Hashed here, so no *Service method is ever called with the raw key: the shared logging aspect
     * prints the arguments of slow or failing *Service calls.
     */
    private void requirePresenterKey(String sessionId, String headerKey, String queryKey) {
        String presented = headerKey != null ? headerKey : queryKey;
        if (presenterKeyService.hasKey(sessionId)) {
            if (!presenterKeyService.allows(sessionId, PresenterKeyService.hash(presented))) {
                throw new PresenterKeyRejectedException();
            }
            return;
        }
        // A session with no key (made by /create, or lost to a restart) used to let anyone
        // drive it, then any signed-in user. Its presenter is staff of the institute that owns
        // the deck: a bearer token (with that institute in clientId), or ?token= on the
        // EventSource stream that cannot send headers.
        String refusal = unkeyedRefusalReason(sessionId);
        if (refusal == null) {
            return;
        }
        log.warn("PRESENTER_KEY_WOULD_REFUSE reason={}", refusal);
        if (unkeyedSessionsEnforced()) {
            throw new PresenterKeyRejectedException();
        }
    }

    /**
     * For read-only results (responses, leaderboard, CSV): the presenter key, or staff of the
     * session's institute, who could open results from session history before sessions had keys.
     * Calls that drive the session stay key-only.
     */
    private void requirePresenterKeyOrStaff(String sessionId, String headerKey, String queryKey) {
        String presented = headerKey != null ? headerKey : queryKey;
        if (presenterKeyService.hasKey(sessionId)
                && !presenterKeyService.allows(sessionId, PresenterKeyService.hash(presented))) {
            if (staffRefusalReason(sessionId, false) != null) {
                throw new PresenterKeyRejectedException();
            }
            return;
        }
        requirePresenterKey(sessionId, headerKey, queryKey);
    }

    /**
     * {@code security.presenter-key.unkeyed-mode}: {@code log} lets an anonymous caller
     * drive a session that has no presenter key and writes {@code PRESENTER_KEY_WOULD_REFUSE};
     * {@code enforce} (default) answers 403.
     */
    @org.springframework.beans.factory.annotation.Value("${security.presenter-key.unkeyed-mode:enforce}")
    String unkeyedMode = "enforce";

    boolean unkeyedSessionsEnforced() {
        return unkeyedMode != null && "enforce".equalsIgnoreCase(unkeyedMode.trim());
    }

    /** Null when the caller is staff of the session's institute; otherwise why not. */
    String unkeyedRefusalReason(String sessionId) {
        return staffRefusalReason(sessionId, true);
    }

    /**
     * @param anySignedInWhenInstituteUnknown the earlier rule for key-less sessions whose deck has
     *                                        no institute; keyed sessions never fall back to it.
     */
    String staffRefusalReason(String sessionId, boolean anySignedInWhenInstituteUnknown) {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean signedIn = auth != null && auth.isAuthenticated()
                && !(auth instanceof org.springframework.security.authentication.AnonymousAuthenticationToken);
        jakarta.servlet.http.HttpServletRequest request = currentRequest();
        String queryToken = request != null ? request.getParameter("token") : null;
        if (!signedIn && (queryToken == null || queryToken.isBlank())) {
            return "unkeyed_anonymous";
        }
        String instituteId = liveSessionService.getSessionInstituteId(sessionId);
        if (instituteId == null) {
            if (!anySignedInWhenInstituteUnknown) {
                return "unkeyed_institute_unknown";
            }
            // An old deck with no institute (or a session we do not know): keep the earlier rule,
            // any signed-in user or a token we signed for a user.
            return signedIn || tokenNamesUser(queryToken.trim()) ? null : "unkeyed_anonymous";
        }
        if (signedIn) {
            String clientId = request != null ? request.getHeader("clientId") : null;
            return PresentationAccess.isStaffOf(instituteId, clientId) ? null : "unkeyed_not_institute_staff";
        }
        return tokenIsStaffOf(queryToken.trim(), instituteId) ? null : "unkeyed_not_institute_staff";
    }

    /**
     * The ?token= JWT (an access token we signed) holds a staff role in the institute. Read from
     * its signed authorities claim: {instituteId: {roles: [...]}}. security.jwt.token-kind.mode
     * decides about a token of another kind (JwtService.parseSignInClaims).
     */
    static boolean tokenIsStaffOf(String token, String instituteId) {
        try {
            io.jsonwebtoken.Claims claims = vacademy.io.common.auth.service.JwtService.parseSignInClaims(token);
            Object user = claims.get("user");
            if (user != null && vacademy.io.common.auth.util.SuperAdminAuthUtil.isSuperAdminUserId(String.valueOf(user))) {
                return true;
            }
            if (!(claims.get("authorities") instanceof Map<?, ?> byInstitute)
                    || !(byInstitute.get(instituteId) instanceof Map<?, ?> institute)
                    || !(institute.get("roles") instanceof java.util.Collection<?> roles)) {
                return false;
            }
            return roles.stream().anyMatch(role -> role != null && PresentationAccess.isStaffRole(String.valueOf(role)));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The ?token= JWT is one we signed for a user. security.jwt.token-kind.mode decides about a
     * token that is not an access token (JwtService.parseSignInClaims).
     */
    static boolean tokenNamesUser(String token) {
        try {
            return vacademy.io.common.auth.service.JwtService.parseSignInClaims(token).get("user") != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static jakarta.servlet.http.HttpServletRequest currentRequest() {
        org.springframework.web.context.request.RequestAttributes attrs =
                org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        return attrs instanceof org.springframework.web.context.request.ServletRequestAttributes sra
                ? sra.getRequest()
                : null;
    }

    private static class PresenterKeyRejectedException extends RuntimeException {
        PresenterKeyRejectedException() {
            super("Presenter key required", null, false, false);
        }
    }
}
