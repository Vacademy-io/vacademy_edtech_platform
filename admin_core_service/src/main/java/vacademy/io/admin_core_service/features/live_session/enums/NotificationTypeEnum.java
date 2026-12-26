package vacademy.io.admin_core_service.features.live_session.enums;

public enum NotificationTypeEnum {
    BEFORE_LIVE,
    POST,
    ON_LIVE,
    ON_CREATE,
    ON_EDIT,
    ATTENDANCE,
    DELETE,
    /** Sent to a public-form registrant once their seat is confirmed (session-level, not scheduled). */
    ON_REGISTRATION,
}
