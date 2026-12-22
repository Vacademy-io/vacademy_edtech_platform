package vacademy.io.common.auth.filter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.firewall.FirewalledRequest;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * The request firewall of every service: Spring Security's default one, plus one rule on how
 * the path is written.
 *
 * <p>A path may write a character as a percent-escape, and the handler mapping reads the path
 * decoded, so {@code /a%62c} and {@code /abc} reach the same handler. Our clients never write
 * a letter, a digit, {@code -}, {@code .} or {@code _} that way. A request whose path does is
 * refused the way the default firewall refuses a request. The query string is not looked at,
 * and neither are escapes of other characters (a space, {@code @}, {@code ~}, non-ASCII bytes).
 *
 * <p>{@value #MODE_PROPERTY} (env SECURITY_PATH_FORM_MODE), read at startup:
 * <ul>
 *   <li>{@code log} (default): one {@value #MARKER} line is written with the method and the
 *       path, and the request goes on as before.</li>
 *   <li>{@code enforce}: the line is written and the request is refused with a
 *       RequestRejectedException. It is answered by the chain's RequestRejectedHandler, the
 *       same one that answers the default firewall's refusals (Spring Security's own sends
 *       error 400).</li>
 * </ul>
 * The default firewall is asked first, so what it refuses stays refused in both modes.
 *
 * <p>Spring Security uses a firewall bean only when it finds exactly one, or one marked
 * primary. A service that needs other firewall settings does not add a second firewall next
 * to this one: it defines this class as its primary bean, around its own firewall.
 */
@Component
public class PathFormFirewall implements HttpFirewall {

    private static final Logger log = LoggerFactory.getLogger(PathFormFirewall.class);

    /** {@code log} or {@code enforce}; blank or anything else counts as {@code log}. */
    public static final String MODE_PROPERTY = "security.path-form.mode";

    public static final String MARKER = "PATH_FORM_ESCAPED_PLAIN_CHAR";

    /** Stands in the logged path for a part that is an id or other data, not a route word. */
    static final String PLACEHOLDER = "{id}";

    /** Set once the line for a request is written: a request can pass the firewall more than once. */
    private static final String LOGGED_ATTRIBUTE = PathFormFirewall.class.getName() + ".logged";

    private static final String REFUSAL =
            "The request was rejected because its path writes a letter, a digit, \"-\", \".\" or \"_\" as a percent-escape.";

    private static final int MAX_RUN_LENGTH = 24;
    private static final int MAX_ROUTE_WORD_DIGITS = 3;
    private static final int MAX_LOGGED_LENGTH = 200;
    private static final int MAX_METHOD_LENGTH = 16;

    private final HttpFirewall defaultFirewall;
    private final boolean enforce;

    @Autowired
    public PathFormFirewall(@Value("${" + MODE_PROPERTY + ":log}") String mode) {
        this(mode, new StrictHttpFirewall());
    }

    /** For a service with firewall settings of its own: the rule is applied after {@code defaultFirewall}. */
    public PathFormFirewall(String mode, HttpFirewall defaultFirewall) {
        this.defaultFirewall = Objects.requireNonNull(defaultFirewall, "defaultFirewall");
        this.enforce = enforces(mode);
        log.info("Path form rule in {} mode", this.enforce ? "enforce" : "log");
    }

    public boolean isEnforcing() {
        return enforce;
    }

    /** Parses log|enforce (any case, spaces around allowed); blank or unknown is {@code log}. */
    static boolean enforces(String mode) {
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (!value.isEmpty() && !"log".equals(value) && !"enforce".equals(value)) {
            log.warn("{}={} is not one of log|enforce; using log.", MODE_PROPERTY, value);
        }
        return "enforce".equals(value);
    }

    @Override
    public FirewalledRequest getFirewalledRequest(HttpServletRequest request) throws RequestRejectedException {
        FirewalledRequest firewalled = defaultFirewall.getFirewalledRequest(request);
        String path = request.getRequestURI();
        if (!hasEscapedPlainCharacter(path)) {
            return firewalled;
        }
        if (request.getAttribute(LOGGED_ATTRIBUTE) == null) {
            request.setAttribute(LOGGED_ATTRIBUTE, Boolean.TRUE);
            log.info("{} mode={} method={} path={}", MARKER, enforce ? "enforce" : "log",
                    loggedMethod(request.getMethod()), loggedPath(path));
        }
        if (enforce) {
            throw new RequestRejectedException(REFUSAL);
        }
        return firewalled;
    }

    @Override
    public HttpServletResponse getFirewalledResponse(HttpServletResponse response) {
        return defaultFirewall.getFirewalledResponse(response);
    }

    /**
     * True when {@code path} holds a percent-escape of an ASCII letter, a digit, {@code -},
     * {@code .} or {@code _}, with the hex digits in either case. A {@code %} that is not
     * followed by two hex digits is not an escape and is skipped.
     */
    static boolean hasEscapedPlainCharacter(String path) {
        if (path == null) {
            return false;
        }
        int last = path.length() - 3;
        for (int at = path.indexOf('%'); at >= 0 && at <= last; at = path.indexOf('%', at + 1)) {
            int high = hexValue(path.charAt(at + 1));
            int low = hexValue(path.charAt(at + 2));
            if (high >= 0 && low >= 0 && isPlain((char) ((high << 4) | low))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPlain(char c) {
        return isLetter(c) || isDigit(c) || c == '-' || c == '.' || c == '_';
    }

    private static boolean isLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int hexValue(char c) {
        if (isDigit(c)) {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    /**
     * The path as it is written to the log: each part between slashes as it was sent when it
     * reads like a route word, and {@value #PLACEHOLDER} in its place when it is id-like or
     * holds a run of more than 24 letters and digits. One line, bounded in length.
     */
    static String loggedPath(String path) {
        if (path == null) {
            return "-";
        }
        StringBuilder out = new StringBuilder();
        int start = 0;
        while (out.length() <= MAX_LOGGED_LENGTH) {
            int slash = path.indexOf('/', start);
            String part = path.substring(start, slash < 0 ? path.length() : slash);
            out.append(part.isEmpty() || isRouteWord(part) ? part : PLACEHOLDER);
            if (slash < 0) {
                return out.length() > MAX_LOGGED_LENGTH ? out.substring(0, MAX_LOGGED_LENGTH) + "..." : out.toString();
            }
            out.append('/');
            start = slash + 1;
        }
        return out.substring(0, MAX_LOGGED_LENGTH) + "...";
    }

    /** The method as it is written to the log: a short word of letters, or {@code -}. */
    static String loggedMethod(String method) {
        if (method == null || method.isEmpty() || method.length() > MAX_METHOD_LENGTH) {
            return "-";
        }
        for (int i = 0; i < method.length(); i++) {
            if (!isLetter(method.charAt(i))) {
                return "-";
            }
        }
        return method;
    }

    /**
     * A route word is made of ASCII letters, digits, {@code -}, {@code _} and {@code .}, has a
     * letter, at most three digits ({@code v2}, {@code student-360}) and no run of more than 24
     * letters and digits. Anything else (an id, a number, a token, an address) is not one.
     * The part is read decoded; one that cannot be decoded is not a route word.
     */
    private static boolean isRouteWord(String part) {
        String text = part;
        if (part.indexOf('%') >= 0) {
            try {
                text = UriUtils.decode(part, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException malformedEscape) {
                return false;
            }
        }
        int letters = 0;
        int digits = 0;
        int run = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isLetter(c) || isDigit(c)) {
                letters += isLetter(c) ? 1 : 0;
                digits += isDigit(c) ? 1 : 0;
                if (++run > MAX_RUN_LENGTH) {
                    return false;
                }
            } else if (c == '-' || c == '_' || c == '.') {
                run = 0;
            } else {
                return false;
            }
        }
        return letters > 0 && digits <= MAX_ROUTE_WORD_DIGITS;
    }
}
