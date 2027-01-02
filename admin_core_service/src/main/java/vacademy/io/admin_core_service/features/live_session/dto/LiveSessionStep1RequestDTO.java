package vacademy.io.admin_core_service.features.live_session.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategy;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.*;

import java.sql.Timestamp;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
public class LiveSessionStep1RequestDTO {
    private String sessionId;
    private String instituteId;
    private String title;
    private String subject;
    private String descriptionHtml;
    private String defaultMeetLink;
    private String defaultClassLink;
    private String defaultClassName;
    private String joinLink;
    private Timestamp startTime;
    private Timestamp lastEntryTime;
    private String sessionEndDate; // Note: fixed casing to `sessionEndDate`
    private String recurrenceType; // e.g., "WEEKLY"
    private String linkType;
    private Integer waitingRoomTime;
    // DEFAULT (waiting-room screen) | PRE_JOINING (join live class directly during
    // the waiting-room window). See WaitingRoomTypeEnum.
    private String waitingRoomType;
    private String thumbnailFileId;
    private String backgroundScoreFileId;
    private String coverFileId;
    private Boolean allowRewind;
    private String sessionStreamingServiceType;

    private boolean allowPlayPause; // new added
    private String timeZone;

    // Attendance-only institutes: true shows this class to learners. Null
    // leaves the stored value untouched (older clients, edits that omit it).
    private Boolean showToLearners;

    // Institutes that keep weekly classes going: false ends this class on its last date. Null
    // leaves the stored value untouched, except that a shortened class then counts as ending.
    private Boolean autoExtend;

    // True asks each instructor for learner feedback once an occurrence ends.
    // Null leaves the stored value untouched (older clients, edits that omit it).
    private Boolean tutorFeedbackEnabled;

    // IN_PERSON, ONLINE or BOTH, and the room. Null leaves the stored value untouched.
    private String deliveryMode;
    private String venueId;
    // Why an admin saves a class although the institute blocks its clash.
    private String clashOverrideReason;

    // True leaves out dates on which the institute has a holiday. Null or false creates every date.
    private Boolean skipHolidays;

    private String bookingTypeId;
    private String source;
    private String sourceId;

    private List<ScheduleDTO> addedSchedules;
    private List<ScheduleDTO> updatedSchedules;
    private List<String> deletedScheduleIds;

    // Either a single LearnerButtonConfigDTO-shaped object (legacy) or a list of
    // them. Kept untyped so both shapes round-trip untouched; see
    // LearnerButtonConfigDTO for the field names.
    private Object learnerButtonConfig;

    private BbbConfigDTO bbbConfig;

    private FeedbackConfigDTO feedbackConfig;

    @Data
    @JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
    public static class FeedbackConfigDTO {
        private Boolean enabled;
        // When false, learners cannot dismiss the feedback form and must answer
        // every enabled+mandatory question. Null/true preserves the previous
        // skip-allowed behavior so existing sessions are unaffected.
        private Boolean allowSkip;
        private java.util.List<FeedbackQuestionDTO> questions;
    }

    @Data
    @JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
    public static class FeedbackQuestionDTO {
        private String id;
        private String type;       // "star_rating" or "free_text"
        private String label;
        private Boolean enabled;
        private Boolean mandatory;
        private Integer maxStars;  // only for star_rating
        private Boolean allowHalf; // only for star_rating
    }

    @Data
    @JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
    public static class BbbConfigDTO {
        private Boolean record;
        private Boolean autoStartRecording;
        private Boolean muteOnStart;
        private Boolean webcamsOnlyForModerator;
        private String guestPolicy;
        // Lock settings — restrict viewers (students) only; moderators are unaffected.
        // disableMic forces viewers into listen-only mode, which is what makes
        // large broadcast-style classes viable; disableCam blocks viewer webcams.
        private Boolean disableMic;
        private Boolean disableCam;
        private Boolean disablePrivateChat;
        private Boolean disablePublicChat;
        private Boolean disableSharedNotes;
        private Boolean hideUserList;
        // Auto-end the meeting shortly after the last moderator leaves
        private Boolean endWhenNoModerator;
        // Opt-in on-device camera attention score (vacademy-activeness BBB plugin).
        // Viewers only; persisted as activeness_score. Must stay declared here —
        // this DTO is typed, so an undeclared key never reaches bbb_config_json.
        private Boolean activenessScore;
        // Start everyone (host and learners) with the whiteboard/presentation area
        // minimized. It still opens when the host draws, changes slide or shares a
        // screen. Persisted as hide_whiteboard_on_join; read at join time.
        private Boolean hideWhiteboardOnJoin;
        // The institute's fixed camera background (Settings -> Live Class) for this
        // session's classes. Missing or true = applied; false = people keep their own
        // background. Persisted as camera_background; read at create and join time.
        private Boolean cameraBackground;
        // Layout the meeting starts in (see BbbMeetingLayout); "DEFAULT" or missing
        // follows the institute setting. Persisted as default_layout; read at create time.
        private String defaultLayout;
        // Whether the host (moderator) sees students' names / count (see BbbHostView).
        // Missing = the institute's Live Class setting, else visible. Read at join time.
        private Boolean hostShowParticipantList;
        private Boolean hostShowParticipantCount;
        // The AI teacher inside the meeting: "TEACHER" = a person teaches and she helps in
        // a side panel, "AI" = she gives the class, "OFF" = no AI. Missing = as it was. What she teaches is
        // saved with ai_service. Persisted as ai_class; read at create and join time
        // (see BbbAiClassTokenService).
        private String aiClass;
    }

    @Data
    @JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
    public static class ScheduleDTO {
        private String id; // required for update only
        private String day;
        private String startTime;
        private String duration;
        private String link;

        // new added field
        private String thumbnailFileId;
        private boolean dailyAttendance;
        private String defaultClassLink;
        private String defaultClassName;
        private Object learnerButtonConfig;
    }

    @Data
    @JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
    public static class LearnerButtonConfigDTO {
        private boolean isVisible;
        private String text;
        private String url;
        private String backgroundColor;
        private String textColor;
    }
}
