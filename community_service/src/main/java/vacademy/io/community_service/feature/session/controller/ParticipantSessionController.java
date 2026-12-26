package vacademy.io.community_service.feature.session.controller;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vacademy.io.community_service.feature.session.dto.admin.LeaderboardEntryDto;
import vacademy.io.community_service.feature.session.dto.admin.ParticipantDto;

import vacademy.io.community_service.feature.session.dto.participant.AvatarImageRequestDto;
import vacademy.io.community_service.feature.session.dto.participant.AvatarRequestDto;
import vacademy.io.community_service.feature.session.dto.participant.MarkResponseRequestDto;
import vacademy.io.community_service.feature.session.game.AvatarImageStore;
import vacademy.io.community_service.feature.session.manager.LiveSessionService;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/community-service/engage/learner")
public class ParticipantSessionController {

    private static final String PARTICIPANT_TOKEN_PARAM = "participant_token";

    @Autowired
    LiveSessionService liveSessionService;

    // Shared pool — replaces per-connection Executors.newSingleThreadScheduledExecutor()
    // which created one daemon thread per student (1000 students = 1000 threads).
    @Autowired
    @Qualifier("sseHeartbeatScheduler")
    private ScheduledExecutorService sseHeartbeatScheduler;

    /** Join. The response is the learner view of the session plus a top-level participant_token. */
    @PostMapping("/get-details/{inviteCode}")
    public ResponseEntity<JsonNode> joinSession(@PathVariable String inviteCode,
            @RequestBody ParticipantDto participantDto) {
        return ResponseEntity.ok(liveSessionService.getDetailsSession(inviteCode, participantDto));
    }

    /** Before joining: {game_mode, theme_id} only, so the join page can match the session's theme. */
    @GetMapping("/session-look/{inviteCode}")
    public ResponseEntity<Map<String, Object>> sessionLook(@PathVariable String inviteCode) {
        return ResponseEntity.ok(liveSessionService.sessionLook(inviteCode));
    }

    /** Learner view (no answer keys); {session_id, session_status: FINISHED} once it has ended. */
    @GetMapping("/get-updated-details/{sessionId}")
    public ResponseEntity<JsonNode> getUpdatedSession(@PathVariable String sessionId) {
        return ResponseEntity.ok(liveSessionService.getLearnerSessionView(sessionId));
    }

    @GetMapping("/{sessionId}")
    public SseEmitter learnerStream(@PathVariable String sessionId, @RequestParam String username,
            @RequestParam(value = PARTICIPANT_TOKEN_PARAM, required = false) String participantToken) {
        SseEmitter emitter = new SseEmitter(3L * 60 * 60 * 1000); // 3 hours

        // Heartbeat on the shared pool. The service registers this emitter's only
        // onCompletion/onTimeout/onError callbacks (Spring keeps one of each) and runs the
        // cancel from them, so the connection map cleanup and the heartbeat stop both happen.
        Runnable heartbeatTask = () -> {
            try {
                emitter.send(
                        SseEmitter.event().name("learner_heartbeat").id(UUID.randomUUID().toString()).data("ping"));
            } catch (IOException | IllegalStateException ignored) {
                // Emitter is already closed; its close callback cancels this future.
            }
        };
        ScheduledFuture<?> heartbeatFuture =
                sseHeartbeatScheduler.scheduleAtFixedRate(heartbeatTask, 30, 30, TimeUnit.SECONDS);

        liveSessionService.addStudentEmitter(sessionId, emitter, username, participantToken,
                () -> heartbeatFuture.cancel(false));
        return emitter;
    }

    @PostMapping("/{sessionId}/heartbeat")
    public ResponseEntity<?> recordHeartbeat(
            @PathVariable String sessionId,
            @RequestParam String username,
            @RequestParam(value = PARTICIPANT_TOKEN_PARAM, required = false) String participantToken) {
        liveSessionService.recordHeartbeat(sessionId, username, participantToken);
        return ResponseEntity.ok().build();
    }

    // New endpoint for participants to submit responses
    @PostMapping("/{sessionId}/slide/{slideId}/respond")
    public ResponseEntity<?> recordResponse(
            @PathVariable String sessionId,
            @PathVariable String slideId,
            @Valid @RequestBody MarkResponseRequestDto responseRequest) {
        liveSessionService.recordParticipantResponse(sessionId, slideId, responseRequest);
        return ResponseEntity.ok().build();
    }

    // Live word cloud for open-ended slides (anonymous; later updates arrive as word_cloud_update SSE events)
    @GetMapping("/{sessionId}/slide/{slideId}/word-cloud")
    public ResponseEntity<Map<String, Object>> getWordCloud(
            @PathVariable String sessionId,
            @PathVariable String slideId) {
        return ResponseEntity.ok(liveSessionService.getParticipantWordCloud(sessionId, slideId));
    }

    /** Built-in avatar ("tiger" or "tiger.sky"); deletes any uploaded photo. Any mode. */
    @PostMapping("/{sessionId}/avatar")
    public ResponseEntity<Map<String, Object>> updateAvatar(@PathVariable String sessionId,
            @RequestBody AvatarRequestDto body) {
        return ResponseEntity.ok(liveSessionService.updateAvatar(sessionId, body.getUsername(),
                body.getParticipantToken(), body.getAvatar()));
    }

    /** Photo avatar as a data URL (WebP, JPEG or PNG, at most 48 KB); returns the new img_ id. */
    @PostMapping("/{sessionId}/avatar-image")
    public ResponseEntity<Map<String, Object>> uploadAvatarImage(@PathVariable String sessionId,
            @RequestBody AvatarImageRequestDto body) {
        return ResponseEntity.ok(liveSessionService.uploadAvatarImage(sessionId, body.getUsername(),
                body.getParticipantToken(), body.getImage()));
    }

    /** Open (an img tag on the presenter loads it); the session id and random photo id are unguessable. */
    @GetMapping("/{sessionId}/avatar-image/{avatarId}")
    public ResponseEntity<byte[]> getAvatarImage(@PathVariable String sessionId, @PathVariable String avatarId) {
        AvatarImageStore.Image image = liveSessionService.getAvatarImage(sessionId, avatarId);
        if (image == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .header("X-Content-Type-Options", "nosniff")
                .body(image.bytes());
    }

    // Leaderboard endpoint for participants
    @GetMapping("/{sessionId}/leaderboard")
    public ResponseEntity<List<LeaderboardEntryDto>> getParticipantLeaderboard(
            @PathVariable String sessionId) {
        return ResponseEntity.ok(liveSessionService.getLearnerLeaderboard(sessionId));
    }
}
