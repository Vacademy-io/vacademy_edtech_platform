package vacademy.io.notification_service.features.firebase_notifications.rules;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The page a tapped push opens. Decided here, not by each caller, because the same person can have the
 * learner app and the admin site, and a path of one does not exist on the other.
 */
public final class PushLanding {

    /** Key in the push data that the apps and the service workers follow. */
    public static final String DATA_KEY = "click_action";

    private static final String HOME = "/dashboard";
    /** Anything a URL parser could turn into another path or site. */
    private static final Pattern UNSAFE = Pattern.compile("^//|\\.\\.|\\\\|%2e|%5c|[\\s\\p{Cntrl}]", Pattern.CASE_INSENSITIVE);

    private PushLanding() {
    }

    public static String pathFor(Map<String, String> data, boolean adminSite) {
        Map<String, String> d = data == null ? Map.of() : data;
        PushUseCase useCase = PushUseCase.of(d);
        if (useCase == null) {
            return firstSafe(d.get(DATA_KEY), d.get("path"), HOME);
        }
        return switch (useCase) {
            case STAFF_CHAT, LEARNER_CHAT, COMMUNITY_CHAT -> withId("/chat", "conversationId", d.get("conversationId"));
            case ANNOUNCEMENT -> firstSafe(d.get(DATA_KEY), adminSite ? HOME : "/dashboard/notifications");
            case MENTOR_SESSION -> adminSite ? "/mentorship/my-mentorship" : "/my-mentors";
            case DOUBT_RAISED -> adminSite
                    ? withId("/study-library/doubt-management", "doubtId", d.get("doubt_id")) : HOME;
            case LEARNER_ABSENT -> adminSite ? "/study-library/live-session/absence-follow-up" : HOME;
            case CLASS_STARTS_SOON, CLASS_LIVE -> adminSite ? HOME : "/study-library/live-class";
            case ATTENDANCE_MARKED -> adminSite ? HOME : "/learning-centre/attendance";
            case DAILY_TASKS -> adminSite ? HOME : firstSafe(d.get("actionUrl"), "/engagement");
            // The learner app opens "My queries" on any page that has doubtId in its address.
            case DOUBT_ANSWERED -> adminSite ? HOME : withId(HOME, "doubtId", d.get("doubt_id"));
            case BADGE_EARNED -> adminSite ? HOME : "/user-profile";
            case REPORT_READY -> adminSite ? HOME : firstSafe(d.get("path"), "/assessment/reports");
        };
    }

    private static String firstSafe(String... paths) {
        for (String p : paths) {
            if (p != null && p.startsWith("/") && !UNSAFE.matcher(p).find()) {
                return p;
            }
        }
        return HOME;
    }

    private static String withId(String path, String name, String id) {
        return id == null || id.isBlank() ? path
                : path + "?" + name + "=" + URLEncoder.encode(id, StandardCharsets.UTF_8);
    }
}
