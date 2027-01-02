package vacademy.io.admin_core_service.features.applications.stages;

/** What in a process can move the lead. Enrolling is not here: it converts the lead already, by the course's own setting. */
public enum StageMoment {
    /** A step was reached. */
    STEP,
    /** A place was offered. */
    OFFER,
    /** Staff closed the application. */
    CLOSED
}
