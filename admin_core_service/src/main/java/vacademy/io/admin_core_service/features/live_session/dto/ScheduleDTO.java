package vacademy.io.admin_core_service.features.live_session.dto;


import java.time.*;

public interface ScheduleDTO {
    String getScheduleId();
    String getSessionId();
    LocalDate getMeetingDate();
    LocalTime getScheduleStartTime();
    LocalTime getScheduleLastEntryTime();
    String getSessionTitle();
    String getSubject();
    LocalDateTime getSessionStartTime();
    String getAccessType();
    String getSessionStatus();
    String getInstituteId();
    LocalDateTime getLastEntryTime();
    String getAccessLevel();
    String getMeetingType();
    String getLinkType();
    String getSessionStreamingServiceType();
    String getDefaultMeetLink();
    String getDefaultClassLink();
    String getDefaultClassLinkType();
    String getDefaultClassName();
    String getLearnerButtonConfig();
    String getWaitingRoomLink();
    Integer getWaitingRoomTime();
    String getWaitingRoomType();
    String getRegistrationFormLinkForPublicSessions();
    String getCreatedByUserId();
    String getTitle();
    String getDescriptionHtml();
    String getNotificationEmailMessage();
    String getAttendanceEmailMessage();
    String getCoverFileId();
    String getThumbnailFileId();
    String getBackgroundScoreFileId();
    String getStatus();

    String getRecurrenceType();
    String getRecurrenceKey();
    String getCustomMeetingLink();
    String getCustomWaitingRoomMediaId();
    String getTimezone();
    Boolean getAllowRewind();
    Boolean getAllowPlayPause();
    Boolean getDailyAttendance();
    String getProviderRecordingsJson();
    /** Provider host-start URL (Zoom: start_url with embedded ZAK). Lets admin click "Start as Host" without prompts. */
    String getProviderHostUrl();
    /** True when this one date was moved on its own (the series edit leaves it alone). */
    Boolean getRescheduled();
}
