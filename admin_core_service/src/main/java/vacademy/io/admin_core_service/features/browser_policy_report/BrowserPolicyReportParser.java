package vacademy.io.admin_core_service.features.browser_policy_report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Turns a browser content-policy report body into compact, privacy-safe log lines.
 *
 * <p>Two body shapes are understood: the older {@code {"csp-report":{...}}} sent for
 * {@code report-uri}, and the Reporting API array {@code [{"type":"csp-violation","body":{...}}]}
 * sent for {@code report-to}. The shape is read from the JSON, not from the Content-Type.
 *
 * <p>Only four values are kept: the app, the directive, the scheme and host of what was
 * blocked (or a keyword such as {@code inline}), and the host and path of the page. Query
 * strings, fragments, full URLs, script samples and every other field are dropped. Bad input
 * never throws: it gives no lines.
 */
public final class BrowserPolicyReportParser {

    /** Largest body read; a bigger one is refused. */
    public static final int MAX_BODY_BYTES = 16 * 1024;

    /** Reports taken from one body; the rest are ignored. */
    static final int MAX_REPORTS_PER_BODY = 20;

    private static final int MAX_PATH_LENGTH = 160;
    private static final int MAX_SEGMENT_LENGTH = 64;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Set<String> KEYWORDS = Set.of(
            "inline", "eval", "wasm-eval", "self", "data", "blob", "trusted-types-policy",
            "trusted-types-sink", "about", "filesystem", "mediastream");

    private BrowserPolicyReportParser() {
    }

    /**
     * @param body    the raw request body (already capped by the caller)
     * @param appHint the {@code app} value from the report address, or null
     * @return one log line per usable report; empty for anything unreadable
     */
    public static List<String> toLogLines(byte[] body, String appHint) {
        List<String> lines = new ArrayList<>();
        if (body == null || body.length == 0 || body.length > MAX_BODY_BYTES) {
            return lines;
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (Exception unreadable) {
            return lines;
        }
        if (root == null) {
            return lines;
        }
        if (root.isObject() && root.has("csp-report")) {
            addLegacy(root.get("csp-report"), appHint, lines);
        } else if (root.isArray()) {
            for (JsonNode entry : root) {
                if (lines.size() >= MAX_REPORTS_PER_BODY) {
                    break;
                }
                if (entry != null && entry.isObject()
                        && "csp-violation".equals(text(entry, "type"))
                        && entry.get("body") != null && entry.get("body").isObject()) {
                    JsonNode b = entry.get("body");
                    String page = text(b, "documentURL");
                    if (page == null) {
                        page = text(entry, "url");
                    }
                    lines.add(line(appHint,
                            firstNonBlank(text(b, "effectiveDirective"), text(b, "violatedDirective")),
                            text(b, "blockedURL"),
                            page));
                }
            }
        }
        return lines;
    }

    private static void addLegacy(JsonNode report, String appHint, List<String> lines) {
        if (report == null || !report.isObject()) {
            return;
        }
        lines.add(line(appHint,
                firstNonBlank(text(report, "effective-directive"), text(report, "violated-directive")),
                text(report, "blocked-uri"),
                text(report, "document-uri")));
    }

    static String line(String appHint, String directive, String blocked, String page) {
        PageRef ref = page(page);
        return "BROWSER_POLICY_REPORT app=" + app(appHint, ref.host)
                + " directive=" + directive(directive)
                + " blocked=" + blocked(blocked)
                + " page=" + ref.display;
    }

    /** {@code admin} or {@code learner}: from the report address, else from the page host. */
    static String app(String appHint, String pageHost) {
        if ("admin".equals(appHint) || "learner".equals(appHint)) {
            return appHint;
        }
        if (pageHost != null) {
            if (pageHost.startsWith("dash.") || pageHost.startsWith("admin.") || pageHost.startsWith("admin-")) {
                return "admin";
            }
            if (pageHost.startsWith("learner.")) {
                return "learner";
            }
        }
        return "other";
    }

    /** The directive name only, e.g. {@code script-src-elem}. */
    static String directive(String raw) {
        if (raw == null) {
            return "-";
        }
        String first = raw.trim().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        return first.matches("[a-z-]{1,40}") ? first : "other";
    }

    /** Scheme and host of a URL, or a keyword such as {@code inline}, {@code eval}, {@code data}. */
    static String blocked(String raw) {
        if (raw == null || raw.isBlank()) {
            return "-";
        }
        String value = raw.trim();
        String lower = value.toLowerCase(Locale.ROOT);
        if (KEYWORDS.contains(lower)) {
            return lower;
        }
        int colon = lower.indexOf(':');
        if (colon > 0) {
            String scheme = lower.substring(0, colon);
            if (!scheme.equals("http") && !scheme.equals("https")
                    && !scheme.equals("ws") && !scheme.equals("wss")) {
                return scheme.matches("[a-z][a-z0-9+.-]{0,20}") ? scheme : "other";
            }
        }
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            String host = cleanHost(uri.getHost());
            if (scheme == null || host == null) {
                return "other";
            }
            return scheme.toLowerCase(Locale.ROOT) + "://" + host;
        } catch (Exception unparsable) {
            return "other";
        }
    }

    record PageRef(String host, String display) {
    }

    /** Host and path of the page; no query, no fragment, odd path parts masked. */
    static PageRef page(String raw) {
        if (raw == null || raw.isBlank()) {
            return new PageRef(null, "-");
        }
        String value = raw.trim();
        int cut = indexOfAny(value, '?', '#');
        if (cut >= 0) {
            value = value.substring(0, cut);
        }
        String host;
        String path;
        try {
            URI uri = URI.create(value);
            host = cleanHost(uri.getHost());
            path = uri.getRawPath();
        } catch (Exception unparsable) {
            return new PageRef(null, "other");
        }
        if (host == null) {
            return new PageRef(null, "other");
        }
        return new PageRef(host, host + cleanPath(path));
    }

    private static String cleanPath(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return "/";
        }
        StringBuilder out = new StringBuilder();
        for (String segment : rawPath.split("/", -1)) {
            if (segment.isEmpty()) {
                continue;
            }
            out.append('/');
            if (segment.length() > MAX_SEGMENT_LENGTH || segment.contains("@") || segment.contains("%40")
                    || !segment.matches("[A-Za-z0-9._~%:+-]+")) {
                out.append('*');
            } else {
                out.append(segment);
            }
            if (out.length() > MAX_PATH_LENGTH) {
                return out.substring(0, MAX_PATH_LENGTH) + "...";
            }
        }
        if (out.length() == 0 || rawPath.endsWith("/")) {
            out.append('/');
        }
        return out.toString();
    }

    private static String cleanHost(String host) {
        if (host == null) {
            return null;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.matches("[a-z0-9.-]{1,253}") ? lower : null;
    }

    private static int indexOfAny(String s, char a, char b) {
        int ia = s.indexOf(a);
        int ib = s.indexOf(b);
        if (ia < 0) {
            return ib;
        }
        if (ib < 0) {
            return ia;
        }
        return Math.min(ia, ib);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v != null && v.isTextual() ? v.asText() : null;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}
