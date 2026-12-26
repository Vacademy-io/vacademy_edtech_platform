package vacademy.io.common.auth.filter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.security.web.firewall.FirewalledRequest;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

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
 *       same one that answers the default firewall's refusals. Spring Security's own sends
 *       error 400, and the service answers that error with its error page. Where that page
 *       is behind sign-in, {@code JsonAuthEntryPoint} writes the body it writes for every
 *       refused request and keeps status 400 for a request this rule refused
 *       ({@link #REFUSED_ATTRIBUTE}).</li>
 * </ul>
 * The rule is read before the default firewall is asked, so it answers for every path it
 * matches, an escaped dot included. A request the rule does not refuse goes to the default
 * firewall, so what that one refuses stays refused in both modes.
 *
 * <p>The line holds the method and the path, never the query string or a header. Of the path
 * it holds the words of the service's own routes, as they were sent. Every other part (an
 * id, a name, a code, a token) and every part of more than 24 characters is written as
 * {@value #PLACEHOLDER}.
 *
 * <p>Spring Security uses a firewall bean only when it finds exactly one, or one marked
 * primary. A service that needs other firewall settings does not add a second firewall next
 * to this one: it defines this class as its primary bean, around its own firewall.
 */
@Component
public class PathFormFirewall implements HttpFirewall, ApplicationContextAware {

    private static final Logger log = LoggerFactory.getLogger(PathFormFirewall.class);

    /** {@code log} or {@code enforce}; blank or anything else counts as {@code log}. */
    public static final String MODE_PROPERTY = "security.path-form.mode";

    public static final String MARKER = "PATH_FORM_ESCAPED_PLAIN_CHAR";

    /** Stands in the logged path for a part that is not a word of the service's routes, or a long one. */
    static final String PLACEHOLDER = "{id}";

    /** Set on a request this rule refuses: what answers the refusal can tell it from other refusals. */
    public static final String REFUSED_ATTRIBUTE = PathFormFirewall.class.getName() + ".refused";

    /** Set once the line for a request is written: a request can pass the firewall more than once. */
    private static final String LOGGED_ATTRIBUTE = PathFormFirewall.class.getName() + ".logged";

    private static final String REFUSAL =
            "The request was rejected because its path writes a letter, a digit, \"-\", \".\" or \"_\" as a percent-escape.";

    private static final int MAX_PART_LENGTH = 24;
    private static final int MAX_ROUTE_WORD_DIGITS = 3;
    private static final int MAX_LOGGED_LENGTH = 200;
    private static final int MAX_METHOD_LENGTH = 16;

    private final HttpFirewall defaultFirewall;
    private final boolean enforce;
    private ApplicationContext applicationContext;
    private volatile Set<String> routeWords;

    @Autowired
    public PathFormFirewall(@Value("${" + MODE_PROPERTY + ":log}") String mode) {
        this(mode, new StrictHttpFirewall());
    }

    /** For a service with firewall settings of its own: {@code defaultFirewall} is asked after the rule. */
    public PathFormFirewall(String mode, HttpFirewall defaultFirewall) {
        this.defaultFirewall = Objects.requireNonNull(defaultFirewall, "defaultFirewall");
        this.enforce = enforces(mode);
        log.info("Path form rule in {} mode", this.enforce ? "enforce" : "log");
    }

    public boolean isEnforcing() {
        return enforce;
    }

    /** The context whose handler mappings hold the routes of the service. */
    @Override
    public void setApplicationContext(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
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
        String path = request.getRequestURI();
        if (hasEscapedPlainCharacter(path)) {
            if (request.getAttribute(LOGGED_ATTRIBUTE) == null) {
                request.setAttribute(LOGGED_ATTRIBUTE, Boolean.TRUE);
                log.info("{} mode={} method={} path={}", MARKER, enforce ? "enforce" : "log",
                        loggedMethod(request.getMethod()), loggedPath(path, routeWords()));
            }
            if (enforce) {
                request.setAttribute(REFUSED_ATTRIBUTE, Boolean.TRUE);
                throw new RequestRejectedException(REFUSAL);
            }
        }
        return defaultFirewall.getFirewalledRequest(request);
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
     * The words of the service's own routes: the parts of its mapped paths that are words, not
     * variables or patterns. Read when the first line is written, by when every route is
     * registered, and kept. Without a context or its routes there are none.
     */
    private Set<String> routeWords() {
        Set<String> words = routeWords;
        if (words == null) {
            try {
                words = readRouteWords(applicationContext);
            } catch (RuntimeException e) {
                log.warn("The routes could not be read for the {} line: {}", MARKER, e.toString());
                words = Set.of();
            }
            routeWords = words;
        }
        return words;
    }

    private static Set<String> readRouteWords(ApplicationContext context) {
        Set<String> words = new HashSet<>();
        if (context == null) {
            return words;
        }
        for (RequestMappingInfoHandlerMapping mapping
                : context.getBeansOfType(RequestMappingInfoHandlerMapping.class, false, false).values()) {
            for (RequestMappingInfo route : mapping.getHandlerMethods().keySet()) {
                for (String pattern : route.getPatternValues()) {
                    for (String part : pattern.split("/")) {
                        if (isRouteWord(part)) {
                            words.add(part);
                        }
                    }
                }
            }
        }
        return words;
    }

    /**
     * The path as it is written to the log: a part between slashes is written as it was sent
     * when it is at most 24 characters and, decoded, one of {@code routeWords}. Every other
     * part is written as {@value #PLACEHOLDER}. One line, bounded in length.
     */
    static String loggedPath(String path, Set<String> routeWords) {
        if (path == null) {
            return "-";
        }
        StringBuilder out = new StringBuilder();
        int start = 0;
        while (out.length() <= MAX_LOGGED_LENGTH) {
            int slash = path.indexOf('/', start);
            String part = path.substring(start, slash < 0 ? path.length() : slash);
            out.append(part.isEmpty() || isWrittenAsSent(part, routeWords) ? part : PLACEHOLDER);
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
     * A part is read decoded. One that holds anything but plain characters and escapes, or that
     * cannot be decoded, is not written.
     */
    private static boolean isWrittenAsSent(String part, Set<String> routeWords) {
        if (part.length() > MAX_PART_LENGTH) {
            return false;
        }
        if (part.indexOf('%') < 0) {
            return routeWords.contains(part);
        }
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c != '%' && !isPlain(c)) {
                return false;
            }
        }
        try {
            return routeWords.contains(UriUtils.decode(part, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException malformedEscape) {
            return false;
        }
    }

    /**
     * A route word is made of ASCII letters, digits, {@code -}, {@code _} and {@code .}, has a
     * letter, at most three digits ({@code v2}, {@code student-360}) and at most 24 characters.
     * A variable, a pattern or a number in a mapped path is not one.
     */
    static boolean isRouteWord(String part) {
        if (part.length() > MAX_PART_LENGTH) {
            return false;
        }
        int letters = 0;
        int digits = 0;
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (isLetter(c)) {
                letters++;
            } else if (isDigit(c)) {
                digits++;
            } else if (c != '-' && c != '_' && c != '.') {
                return false;
            }
        }
        return letters > 0 && digits <= MAX_ROUTE_WORD_DIGITS;
    }
}
