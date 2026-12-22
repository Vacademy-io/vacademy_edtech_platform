package vacademy.io.auth_service.feature.login_sessions.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** One member's logins in one institute, for the admin's Login Sessions tab. Times are ISO-8601 UTC instants ("2026-12-22T03:44:10Z"). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class LoginSessionsResponse {

    private Summary summary;
    /** Logins still open and used in the last 24 hours, newest activity first, whatever the date range. */
    private List<Session> activeSessions;
    /** Logins that started in the date range, newest first, one page. */
    private List<Session> sessions;
    private int page;
    private int size;
    private long total;
    /** READY, LOADING (places appear on a refresh) or UNAVAILABLE. */
    private String locationStatus;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Summary {
        /** Activity within the last few minutes on a login that is still open. */
        private boolean online;
        private String lastActiveTime;
        private String lastLoginTime;
        private long sessionsInRange;
        private int devicesInRange;
        private int locationsInRange;
        /** Different IP addresses the member's own devices used in the range. */
        private int ipsInRange;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Session {
        private String id;
        /** mobile, tablet, desktop or unknown. */
        private String deviceType;
        /** "iPhone", "SM-S918B", "Mac", "Windows PC"; null when nothing was recorded. */
        private String deviceName;
        private String os;
        /** "Chrome 131", or "App" for the institute's mobile app. */
        private String browser;
        private boolean app;
        private String ipAddress;
        private String city;
        private String region;
        private String country;
        private String countryCode;
        /** Approximate centre of the place (from the IP, not the device), for a map link. */
        private Double latitude;
        private Double longitude;
        /** Internet provider, e.g. "Reliance Jio", "Vodafone Idea", and its AS number. */
        private String network;
        private Long asn;
        /** IPv4 or IPv6. */
        private String ipVersion;
        /** The browser or app's own User-Agent text, for the "More details" view. */
        private String userAgent;
        private String loginTime;
        private String lastActivityTime;
        private String logoutTime;
        /** Not logged out and used in the last 24 hours. */
        private boolean active;
        private Long durationMinutes;
    }
}
