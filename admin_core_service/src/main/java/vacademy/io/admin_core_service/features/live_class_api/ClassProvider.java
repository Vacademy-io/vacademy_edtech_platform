package vacademy.io.admin_core_service.features.live_class_api;

import java.util.List;
import java.util.Locale;

/**
 * The public name of the platform a class was held on. {@code live_session.link_type} is free
 * text with several spellings per platform (the wizard stores "google meet" with a space), so
 * the spellings are listed here once, for reading a row and for filtering in SQL.
 */
enum ClassProvider {
    VACADEMY_MEET("vacademy_meet", List.of("bbb", "bbb_meeting")),
    ZOOM("zoom", List.of("zoom", "zoom_meeting")),
    GOOGLE_MEET("google_meet", List.of("google meet", "google_meet", "googlemeet", "gmeet", "google")),
    ZOHO("zoho", List.of("zoho", "zoho_meeting", "zoho meeting")),
    /** Anything else, e.g. a class that was set up from an uploaded video. Not a filter value. */
    OTHER("other", List.of());

    final String apiName;
    final List<String> linkTypes;

    ClassProvider(String apiName, List<String> linkTypes) {
        this.apiName = apiName;
        this.linkTypes = linkTypes;
    }

    static ClassProvider ofLinkType(String linkType) {
        String t = linkType == null ? "" : linkType.trim().toLowerCase(Locale.ROOT);
        for (ClassProvider p : values()) {
            if (p.linkTypes.contains(t)) return p;
        }
        return OTHER;
    }

    /** The filter value, or a 400 naming the ones there are. */
    static ClassProvider ofFilter(String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        for (ClassProvider p : values()) {
            if (p != OTHER && p.apiName.equals(v)) return p;
        }
        throw LiveClassApiException.invalid("provider",
                "provider must be one of vacademy_meet, zoom, google_meet, zoho.");
    }
}
