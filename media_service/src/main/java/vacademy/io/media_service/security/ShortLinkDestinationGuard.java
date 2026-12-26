package vacademy.io.media_service.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.common.exceptions.VacademyException;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks the destination of a short link created through the open get-or-create route.
 *
 * <ul>
 *   <li>A destination with a scheme other than http/https (javascript:, data:, file:, ...)
 *       is always refused.</li>
 *   <li>The destination host must belong to the platform ({@code security.short-link.platform-domains}
 *       and their subdomains) or to the institute the link is made for (its domain routing rows,
 *       portal/website URLs and short-link domain). This part is staged by
 *       {@code security.short-link.destination-check.mode}: {@code log} writes
 *       {@code SHORT_LINK_WOULD_REFUSE} and lets the link through, {@code enforce} (default)
 *       answers 400.</li>
 *   <li>Signed service-to-service callers skip the host check (they build destinations themselves).</li>
 * </ul>
 */
@Slf4j
@Component
public class ShortLinkDestinationGuard {

    private static final Pattern SCHEME = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*):");

    private final boolean enforce;
    private final List<String> platformDomains;
    private final InstituteLinkHosts instituteLinkHosts;

    public ShortLinkDestinationGuard(String mode, String platformDomains, InstituteLinkHosts instituteLinkHosts) {
        this(mode, platformDomains, "", instituteLinkHosts);
    }

    /**
     * @param platformFileUrls the platform's own public file addresses (the public CDN base URL
     *                         and the public bucket host), comma separated. Shared file links,
     *                         such as a training video, point there.
     */
    @Autowired
    public ShortLinkDestinationGuard(@Value("${security.short-link.destination-check.mode:enforce}") String mode,
                                     @Value("${security.short-link.platform-domains:vacademy.io}") String platformDomains,
                                     @Value("${security.short-link.platform-file-urls:}") String platformFileUrls,
                                     InstituteLinkHosts instituteLinkHosts) {
        this.enforce = "enforce".equals(mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT));
        java.util.List<String> domains = new java.util.ArrayList<>(Arrays.stream((platformDomains == null ? "" : platformDomains).split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .toList());
        for (String entry : (platformFileUrls == null ? "" : platformFileUrls).split(",")) {
            String e = entry.trim();
            if (e.isEmpty()) {
                continue;
            }
            String host = e.contains("://") ? hostOf(e) : normalizeHost(e);
            // A bare suffix (".s3.amazonaws.com" from an unset bucket name) would cover every bucket.
            if (host != null && !host.startsWith(".") && host.contains(".")) {
                domains.add(host);
            }
        }
        this.platformDomains = java.util.List.copyOf(domains);
        this.instituteLinkHosts = instituteLinkHosts;
    }

    public boolean isEnforcing() {
        return enforce;
    }

    /**
     * Returns normally when the destination may be stored (or when only logging);
     * throws 400 for a non-web scheme, or for a foreign host when enforcing.
     */
    public void check(String destinationUrl, String instituteId, boolean internalCaller) {
        if (destinationUrl == null || destinationUrl.isBlank()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "A destination URL is required");
        }
        // Browsers drop ASCII whitespace and control characters inside a URL, so
        // "java\tscript:" must be read as "javascript:".
        String compact = destinationUrl.replaceAll("[\\x00-\\x20\\x7F]", "");
        Matcher m = SCHEME.matcher(compact);
        String scheme = m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
        if (scheme != null && !scheme.equals("http") && !scheme.equals("https")) {
            log.warn("SHORT_LINK_REFUSED institute={} reason=scheme_{}", safeId(instituteId), safeToken(scheme));
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Short links can only point to http or https addresses");
        }
        if (internalCaller) {
            return;
        }

        String host = scheme == null ? null : hostOf(compact);
        if (host == null) {
            wouldRefuse(instituteId, "-", scheme == null ? "no_scheme" : "no_host", true);
            return;
        }
        if (matchesAny(host, platformDomains)) {
            return;
        }
        if (instituteId == null || instituteId.isBlank()) {
            wouldRefuse(null, host, "no_institute", true);
            return;
        }
        Optional<Set<String>> owned = instituteLinkHosts.hostsOf(instituteId.trim());
        if (owned.isEmpty()) {
            // Could not read the institute's domains: never refuse on that, only record it.
            wouldRefuse(instituteId, host, "institute_hosts_unavailable", false);
            return;
        }
        if (!matchesAny(host, owned.get())) {
            wouldRefuse(instituteId, host, "foreign_host", true);
        }
    }

    private void wouldRefuse(String instituteId, String host, String reason, boolean refusable) {
        log.warn("SHORT_LINK_WOULD_REFUSE institute={} host={} reason={}", safeId(instituteId), safeHost(host), reason);
        if (enforce && refusable) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "Short links can only point to this institute's own sites");
        }
    }

    static boolean matchesAny(String host, java.util.Collection<String> domains) {
        for (String d : domains) {
            if (d == null || d.isBlank()) {
                continue;
            }
            String domain = d.trim().toLowerCase(Locale.ROOT);
            if (domain.startsWith("*.")) {
                domain = domain.substring(2);
            }
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    /** Lower-case host of an absolute http(s) URL, or null when it has none. */
    static String hostOf(String url) {
        if (url == null) {
            return null;
        }
        try {
            String host = URI.create(url).getHost();
            if (host != null && !host.isBlank()) {
                return normalizeHost(host);
            }
        } catch (IllegalArgumentException ignored) {
            // fall through to the manual parse (unencoded characters in path or query)
        }
        int start = url.indexOf("://");
        if (start < 0) {
            return null;
        }
        String rest = url.substring(start + 3);
        int end = rest.length();
        for (char c : new char[]{'/', '?', '#', '\\'}) {
            int i = rest.indexOf(c);
            if (i >= 0 && i < end) {
                end = i;
            }
        }
        String authority = rest.substring(0, end);
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = authority.substring(at + 1);
        }
        int colon = authority.lastIndexOf(':');
        if (colon >= 0 && !authority.endsWith("]")) {
            authority = authority.substring(0, colon);
        }
        return authority.isBlank() ? null : normalizeHost(authority);
    }

    private static String normalizeHost(String host) {
        String h = host.trim().toLowerCase(Locale.ROOT);
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        return h.isEmpty() ? null : h;
    }

    private static String safeHost(String host) {
        String h = host.replaceAll("[^a-z0-9._:\\[\\]-]", "?");
        return h.length() > 253 ? h.substring(0, 253) : h;
    }

    private static String safeId(String id) {
        return id == null || id.isBlank() ? "-" : safeToken(id);
    }

    private static String safeToken(String s) {
        return s.matches("[A-Za-z0-9_.+-]{1,64}") ? s : "invalid";
    }
}
