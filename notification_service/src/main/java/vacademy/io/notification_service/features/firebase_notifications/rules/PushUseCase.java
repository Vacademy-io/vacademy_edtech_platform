package vacademy.io.notification_service.features.firebase_notifications.rules;

import java.util.Map;

/**
 * Every kind of push an institute can switch on or off. Callers name one in the push data under
 * {@link #DATA_KEY}; older callers are recognised by the data they already send ({@link #of}).
 *
 * <p>Only kinds that are really sent are listed: a switch for a push nobody sends would do nothing.
 * Add the constant together with the code that sends it.
 */
public enum PushUseCase {
    // Learners
    CLASS_STARTS_SOON(Audience.LEARNER, "CLASSES", true, true, 0),
    CLASS_LIVE(Audience.LEARNER, "CLASSES", true, true, 0),
    ATTENDANCE_MARKED(Audience.LEARNER, "CLASSES", false, false, 0),
    MENTOR_SESSION(Audience.LEARNER, "CLASSES", true, true, 0),
    DAILY_TASKS(Audience.LEARNER, "LEARNING", true, false, 0),
    DOUBT_ANSWERED(Audience.LEARNER, "LEARNING", true, false, 0),
    BADGE_EARNED(Audience.LEARNER, "LEARNING", true, false, 0),
    REPORT_READY(Audience.LEARNER, "TESTS", true, false, 0),
    LEARNER_CHAT(Audience.LEARNER, "MESSAGES", true, true, 0),
    COMMUNITY_CHAT(Audience.LEARNER, "MESSAGES", false, true, 0),
    ANNOUNCEMENT(Audience.LEARNER, "MESSAGES", true, false, 0),
    // Staff
    STAFF_CHAT(Audience.STAFF, "MESSAGES", true, true, 0),
    DOUBT_RAISED(Audience.STAFF, "TEACHING", true, false, 0),
    LEARNER_ABSENT(Audience.STAFF, "TEACHING", true, false, 0);

    public enum Audience { LEARNER, STAFF }

    /** Key in the push data. Also reaches the device, where it is harmless. */
    public static final String DATA_KEY = "push_use_case";

    public final Audience audience;
    public final String group;
    public final boolean defaultOn;
    /** Too urgent, or too personal, to wait for the morning. */
    public final boolean ignoresQuietHours;
    /** Wait this long for more of the same kind and send them as one; 0 = right away. */
    public final int groupMinutes;

    PushUseCase(Audience audience, String group, boolean defaultOn, boolean ignoresQuietHours, int groupMinutes) {
        this.audience = audience;
        this.group = group;
        this.defaultOn = defaultOn;
        this.ignoresQuietHours = ignoresQuietHours;
        this.groupMinutes = groupMinutes;
    }

    /** The kind of this push, or null when it is none of them (only the master switch applies then). */
    public static PushUseCase of(Map<String, String> data) {
        if (data == null) {
            return null;
        }
        PushUseCase named = byName(data.get(DATA_KEY));
        if (named != null) {
            return named;
        }
        if ("BADGE_AWARD".equals(data.get("source"))) {
            return BADGE_EARNED;
        }
        String event = data.get("event");
        if ("DOUBT_RAISED".equals(event)) {
            return DOUBT_RAISED;
        }
        if ("DOUBT_RESOLVED".equals(event)) {
            return DOUBT_ANSWERED;
        }
        String type = data.get("type");
        return type == null ? null : switch (type) {
            case "LIVE_CLASS" -> CLASS_STARTS_SOON;
            case "ATTENDANCE" -> ATTENDANCE_MARKED;
            case "ENGAGEMENT", "ENGAGEMENT_REVEAL" -> DAILY_TASKS;
            case "ASSESSMENT_REPORT", "student_report" -> REPORT_READY;
            case "ABSENCE_FOLLOWUP" -> LEARNER_ABSENT;
            case "chat" -> LEARNER_CHAT;
            case "announcement" -> ANNOUNCEMENT;
            default -> null;
        };
    }

    public static PushUseCase byName(String name) {
        for (PushUseCase u : values()) {
            if (u.name().equals(name)) {
                return u;
            }
        }
        return null;
    }
}
