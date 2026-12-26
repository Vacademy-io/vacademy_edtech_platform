package vacademy.io.auth_service.feature.login_sessions.util;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Who is on the other end of a request: the client IP, whether it is a learner's device at all,
 * and a readable device from the User-Agent ("SM-S918B", "Android 14", "Chrome 131").
 *
 * <p>Requests that one of our services makes on a learner's behalf reach auth-service from the
 * cluster network ({@code 10.42.x.x}) as {@code Java/17}; those are not the learner's device and
 * are never stored as it.
 */
public final class ClientDevice {

    public static final String MOBILE = "mobile";
    public static final String TABLET = "tablet";
    public static final String DESKTOP = "desktop";
    public static final String UNKNOWN = "unknown";

    private static final Pattern IPV4_LITERAL = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern IPV6_CHARS = Pattern.compile("^[0-9a-fA-F:.]+$");

    /** User-Agents of HTTP libraries, i.e. a server calling, not a person's browser or app. */
    private static final List<String> SERVICE_AGENTS = List.of(
            "java/", "apache-httpclient", "reactornetty", "python-", "go-http-client",
            "axios/", "node-fetch", "undici", "curl/", "wget/", "postmanruntime", "spring");

    private static final Pattern ANDROID = Pattern.compile("Android\\s+([0-9][0-9.]*)?;?\\s*([^;)]*)");
    private static final Pattern IOS_VERSION = Pattern.compile("OS (\\d+)(?:_(\\d+))?(?:_\\d+)? like Mac OS X");
    private static final Pattern WINDOWS_VERSION = Pattern.compile("Windows NT (\\d+\\.\\d+)");

    private ClientDevice() {
    }

    /** The device as shown to an admin. Every field may be null when the User-Agent says nothing. */
    public record Parsed(String type, String name, String os, String browser, boolean app) {
    }

    /**
     * Client IP as the edge passed it on: CF-Connecting-IP (behind Cloudflare the first
     * X-Forwarded-For hop can be the edge itself; same order as PanelRateLimiter), then the first
     * X-Forwarded-For entry, then X-Real-IP, then the peer.
     */
    public static String clientIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String cloudflare = request.getHeader("CF-Connecting-IP");
        if (cloudflare != null && !cloudflare.isBlank()) {
            return cloudflare.trim();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }

    /** A public internet address, parsed without any DNS lookup; null for private, loopback or junk. */
    public static InetAddress publicAddress(String ip) {
        if (ip == null) {
            return null;
        }
        String candidate = ip.trim();
        // Only a dotted IPv4 or an IPv6 literal: anything else (e.g. a forged "cafe") would make
        // InetAddress.getByName do a DNS lookup.
        if (candidate.length() > 45 || !(IPV4_LITERAL.matcher(candidate).matches()
                || (candidate.indexOf(':') >= 0 && IPV6_CHARS.matcher(candidate).matches()))) {
            return null;
        }
        try {
            InetAddress address = InetAddress.getByName(candidate); // literal: no DNS lookup
            if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                    || address.isAnyLocalAddress() || address.isMulticastAddress() || isCarrierNat(address)
                    || isUniqueLocalV6(address)) {
                return null;
            }
            return address;
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isPublicIp(String ip) {
        return publicAddress(ip) != null;
    }

    public static boolean isServiceAgent(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return true;
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        return SERVICE_AGENTS.stream().anyMatch(ua::startsWith);
    }

    /** The request came straight from a person's browser or app, so its IP and device are theirs. */
    public static boolean isLearnerDevice(String ip, String userAgent) {
        return isPublicIp(ip) && !isServiceAgent(userAgent);
    }

    /** Coarse type in the values user_session.device_type already holds. */
    public static String deviceType(String userAgent) {
        return parse(userAgent).type();
    }

    public static Parsed parse(String userAgent) {
        if (userAgent == null || userAgent.isBlank() || isServiceAgent(userAgent)) {
            return new Parsed(UNKNOWN, null, null, null, false);
        }
        Platform platform = platform(userAgent);
        boolean app = isInAppWebView(userAgent);
        return new Parsed(platform.type(), platform.name(), platform.os(), app ? "App" : browser(userAgent), app);
    }

    // ── internals ───────────────────────────────────────────────────────

    /** Device type, name and OS, before the browser is looked at. */
    private record Platform(String type, String name, String os) {
    }

    private static final Platform UNKNOWN_PLATFORM = new Platform(UNKNOWN, null, null);

    /** Apple first (an iPhone User-Agent also says "Mac OS X"), then Android, then desktops. */
    private static Platform platform(String ua) {
        Platform apple = applePlatform(ua);
        if (apple != null) {
            return apple;
        }
        Matcher android = ANDROID.matcher(ua);
        return android.find() ? androidPlatform(ua, android) : desktopPlatform(ua);
    }

    private static Platform applePlatform(String ua) {
        if (ua.contains("iPad")) {
            return new Platform(TABLET, "iPad", appleVersion("iPadOS", ua));
        }
        if (ua.contains("iPod")) {
            return new Platform(MOBILE, "iPod", appleVersion("iOS", ua));
        }
        if (ua.contains("iPhone")) {
            return new Platform(MOBILE, "iPhone", appleVersion("iOS", ua));
        }
        return null;
    }

    private static Platform androidPlatform(String ua, Matcher android) {
        String type = ua.contains("Mobile") ? MOBILE : TABLET;
        String version = android.group(1);
        String os = version == null || version.isBlank() ? "Android" : "Android " + major(version);
        String name = androidModel(android.group(2));
        if (name == null) {
            name = MOBILE.equals(type) ? "Android phone" : "Android tablet";
        }
        return new Platform(type, name, os);
    }

    private static Platform desktopPlatform(String ua) {
        if (ua.contains("CrOS")) {
            return new Platform(DESKTOP, "Chromebook", "ChromeOS");
        }
        if (ua.contains("Windows")) {
            return new Platform(DESKTOP, "Windows PC", windowsVersion(ua));
        }
        if (ua.contains("Macintosh") || ua.contains("Mac OS X")) {
            return new Platform(DESKTOP, "Mac", "macOS");
        }
        if (ua.contains("Linux")) {
            return new Platform(DESKTOP, "Linux PC", "Linux");
        }
        return UNKNOWN_PLATFORM;
    }


    /** Android WebView marks itself "; wv)"; an iOS WKWebView has Mobile/ but no Safari/ token. */
    private static boolean isInAppWebView(String ua) {
        if (ua.contains("; wv)")) {
            return true;
        }
        boolean apple = ua.contains("iPhone") || ua.contains("iPad") || ua.contains("iPod");
        return apple && ua.contains("Mobile/") && !ua.contains("Safari/");
    }

    private static String browser(String ua) {
        String[][] order = {
                {"Edg/", "Edge"}, {"EdgA/", "Edge"}, {"EdgiOS/", "Edge"},
                {"OPR/", "Opera"}, {"SamsungBrowser/", "Samsung Internet"}, {"UCBrowser/", "UC Browser"},
                {"Firefox/", "Firefox"}, {"FxiOS/", "Firefox"}, {"CriOS/", "Chrome"}, {"Chrome/", "Chrome"},
        };
        for (String[] candidate : order) {
            String version = versionAfter(ua, candidate[0]);
            if (version != null) {
                return candidate[1] + " " + version;
            }
        }
        if (ua.contains("Safari/")) {
            String version = versionAfter(ua, "Version/");
            return version != null ? "Safari " + version : "Safari";
        }
        return null;
    }

    private static String versionAfter(String ua, String token) {
        int at = ua.indexOf(token);
        if (at < 0) {
            return null;
        }
        int start = at + token.length();
        int end = start;
        while (end < ua.length() && Character.isDigit(ua.charAt(end))) {
            end++;
        }
        return end > start ? ua.substring(start, end) : null;
    }

    /** Reduced Chrome User-Agents send "K" (or nothing) instead of the model. */
    private static String androidModel(String raw) {
        if (raw == null) {
            return null;
        }
        String model = raw.replaceAll("\\s*Build/.*$", "").trim();
        if (model.isEmpty() || model.length() <= 1 || model.equalsIgnoreCase("K")
                || model.toLowerCase(Locale.ROOT).startsWith("wv") || model.length() > 40) {
            return null;
        }
        return model;
    }

    private static String appleVersion(String label, String ua) {
        Matcher m = IOS_VERSION.matcher(ua);
        if (m.find()) {
            return label + " " + m.group(1) + (m.group(2) != null ? "." + m.group(2) : "");
        }
        return label;
    }

    private static String windowsVersion(String ua) {
        Matcher m = WINDOWS_VERSION.matcher(ua);
        if (!m.find()) {
            return "Windows";
        }
        return switch (m.group(1)) {
            case "10.0" -> "Windows 10/11";
            case "6.3" -> "Windows 8.1";
            case "6.2" -> "Windows 8";
            case "6.1" -> "Windows 7";
            default -> "Windows";
        };
    }

    private static String major(String version) {
        int dot = version.indexOf('.');
        return dot > 0 ? version.substring(0, dot) : version;
    }

    /** 100.64.0.0/10, shared address space used inside carrier networks. */
    private static boolean isCarrierNat(InetAddress address) {
        byte[] b = address.getAddress();
        return b.length == 4 && (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64;
    }

    /** fc00::/7, the IPv6 counterpart of private ranges. */
    private static boolean isUniqueLocalV6(InetAddress address) {
        byte[] b = address.getAddress();
        return b.length == 16 && (b[0] & 0xFE) == 0xFC;
    }
}
