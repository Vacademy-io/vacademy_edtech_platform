package vacademy.io.admin_core_service.features.live_session.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GetSessionDetailsBySessionIdResponseDTO {
    private String sessionId;
    private String scheduleId;
    private String instituteId;
    private Timestamp sessionStartTime;
    private Timestamp lastEntryTime;
    private String accessLevel;
    private String meetingType;
    private String linkType;
    private String sessionStreamingServiceType;
    private String defaultMeetLink;
    private String defaultClassLink;
    private String defaultClassName;
    private String defaultClassLinkType;
    // Single object or list of objects — see LiveSessionStep1RequestDTO#learnerButtonConfig.
    private Object learnerButtonConfig;
    private String waitingRoomLink;
    private Integer waitingRoomTime;
    private String registrationFormLinkForPublicSessions;
    private String createdByUserId;
    private String title;
    private String descriptionHtml;
    private String notificationEmailMessage;
    private String attendanceEmailMessage;
    private String coverFileId;
    private String subject;
    private String thumbnailFileId;
    // new field added
    private String scheduleThumbnailFileId;
    private Boolean allowPlayPause;

    private String backgroundScoreFileId;
    private String status;
    private String allowRewind;

    private String recurrenceType;
    private String recurrenceKey;
    // DATE column built at midnight in the IST-forced JVM zone — serialize in Asia/Kolkata
    // (UTC would print the previous day; see LiveSessionListDTO.meetingDate).
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd", timezone = "Asia/Kolkata")
    private Date meetingDate;
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm:ss", timezone = "UTC")
    private Time scheduleStartTime;
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm:ss", timezone = "UTC")
    private Time scheduleLastEntryTime;
    private String customMeetingLink;
    private String customWaitingRoomMediaId;
    private String timezone;
    private String providerHostUrl;
    private String providerMeetingId;
    // Absent for an online class. With IN_PERSON there is nothing to join.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String deliveryMode;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private LiveSessionListDTO.PlaceInfo place;
}
