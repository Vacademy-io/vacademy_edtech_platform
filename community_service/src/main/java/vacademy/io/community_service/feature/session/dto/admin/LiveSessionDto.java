package vacademy.io.community_service.feature.session.dto.admin;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.PropertyNamingStrategy;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.session.dto.participant.ParticipantResponseDto;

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
}
