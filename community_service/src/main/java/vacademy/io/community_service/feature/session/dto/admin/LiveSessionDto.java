package vacademy.io.community_service.feature.session.dto.admin;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.PropertyNamingStrategy;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.session.dto.participant.ParticipantResponseDto;
import vacademy.io.community_service.feature.session.game.AvatarImageStore;
import vacademy.io.community_service.feature.session.game.GameShowSettings;
import vacademy.io.community_service.feature.session.game.GameShowState;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Data
@JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
public class LiveSessionDto {
    private String sessionId;
    private String inviteCode;
    private String sessionStatus;
    private Boolean canJoinInBetween = true;
    private Boolean showResultsAtLastSlide = true;
    private Boolean allowLearnerHandRaise = true;
    private Boolean allowChat = true;
    private Boolean isSessionRecorded = false;
    private Integer defaultSecondsForQuestion = 60;
    private Integer studentAttempts = 1;
    private Integer pointsPerCorrectAnswer = 10;
    private Boolean negativeMarkingEnabled = false;
    private Double negativeMarksPerWrongAnswer = 0.0;
    private String excalidrawData;
    private boolean allowAfterStart = true;
    private Long slideStartTimestamp; // epoch millis when current slide was activated
    private AddPresentationDto slides;
    @JsonIgnore
    private CreateSessionDto createSessionDto;
    private Integer currentSlideIndex = 0;
    // username → latest SseEmitter; ConcurrentHashMap ensures atomic replace on reconnect
    // and eliminates stale emitter accumulation from CopyOnWriteArrayList.add() on reconnect.
    @JsonIgnore
    private Map<String, SseEmitter> studentEmitters = new ConcurrentHashMap<>();
    @JsonIgnore
    private List<ParticipantDto> participants = new java.util.concurrent.CopyOnWriteArrayList<>();
    @JsonIgnore
    private SseEmitter teacherEmitter;
    // slideId -> responses in arrival order. Each list is guarded by its own monitor: writers add
    // inside slideResponses.compute(..) while holding it, readers copy it while holding it.
    @JsonIgnore
    private Map<String, List<ParticipantResponseDto>> slideResponses = new ConcurrentHashMap<>();
    // Institute of the linked presentation; old key-less sessions accept only its staff.
    @JsonIgnore
    private String instituteId;
    // +1 on every start/move, sent as "seq" so clients can drop an out-of-order CURRENT_SLIDE.
    @JsonIgnore
    private final AtomicLong slideSeq = new AtomicLong();

    /** The slide just moved away from, so answers already in flight at the move still count. */
    @JsonIgnore
    private Integer previousSlideIndex;
    @JsonIgnore
    private Long previousSlideStartTimestamp;
    @JsonIgnore
    private Long previousSlideClosedAt;
    // +1 on every recorded response and slide change; a cached leaderboard is valid only for its version.
    @JsonIgnore
    private final AtomicLong responseVersion = new AtomicLong();

    private Date creationTime;
    private Date startTime;
    private Date endTime;

    // ---- Game Show (opt-in; CLASSIC behaves as before). In memory only, never persisted. ----
    private String gameMode = GameShowSettings.CLASSIC;
    private String themeId = GameShowSettings.DEFAULT_THEME;
    private Boolean speedScoring = true;
    private String streakMode = GameShowSettings.STREAK_SMALL;
    private Integer getReadySeconds = GameShowSettings.DEFAULT_GET_READY_SECONDS;
    /**
     * Presenter flow flag (both modes), kept so a refreshed presenter gets it back. Game Show
     * defaults it on; Classic only when the host turns it on.
     */
    private Boolean scoreboardEachQuestion = true;
    /** Presenter flow: seconds before that leaderboard opens by itself. */
    private Integer leaderboardAutoSeconds = GameShowSettings.DEFAULT_LEADERBOARD_AUTO_SECONDS;
    private Boolean phoneSounds = false;
    /**
     * Game Show: phones show only the answer buttons for choice questions; the question and
     * option text stay on the big screen (a projector classroom). Learners need it.
     */
    private Boolean phoneButtonsOnly = false;
    /**
     * Game Show: after each question's reveal every phone shows right / wrong and its points.
     * Off (tests, surveys): per question, phones only learn that their answer was saved (the
     * server leaves the result out). The end summary still follows showResultsAtLastSlide.
     */
    private Boolean phoneShowResult = true;
    /** Learners may upload a photo as their avatar (any mode). */
    private Boolean allowCustomAvatars = true;
    /** Epoch ms when answers open on the current question slide (Game Show only), else null. */
    private volatile Long answerOpenAt;
    @JsonIgnore
    private final GameShowState gameState = new GameShowState();
    /** Uploaded photo avatars, in memory only; they go when the session leaves memory. */
    @JsonIgnore
    private final AvatarImageStore avatarImages = new AvatarImageStore();

    /** Phase of the current slide in Game Show (INTRO, OPEN, CLOSED, REVEALED, PODIUM), else null. */
    @JsonProperty(value = "game_phase", access = JsonProperty.Access.READ_ONLY)
    public String getGamePhase() {
        return gameState.phase(this, System.currentTimeMillis());
    }

    /** Now, so clients can line their clocks up with answer_open_at. */
    @JsonProperty(value = "server_time", access = JsonProperty.Access.READ_ONLY)
    public long getServerTime() {
        return System.currentTimeMillis();
    }

    @JsonIgnore
    public boolean isGameShow() {
        return GameShowSettings.GAME_SHOW.equals(gameMode);
    }
}
