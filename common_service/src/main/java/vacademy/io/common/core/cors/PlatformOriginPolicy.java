package vacademy.io.common.core.cors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Which browser origins may call a service with credentials. Allowed: https on a platform
 * domain (or any subdomain of one), or https on a host in institute_domain_routing, looked up
 * through admin-core's public resolve endpoint and cached, the same lookup auth-service's
 * OAuthReturnUrlPolicy uses for login return URLs. The installed apps' own origins (Capacitor
 * and Electron shells, listed exactly) are allowed. Any other loopback origin, such as a local
 * dev server, only when the development flag is on; without it StagedCorsFilter still answers it,
 * but without Access-Control-Allow-Credentials (see {@link #isLoopbackDevOrigin}).
 *
 * <p>Not a Spring bean: a service that wants it creates one (see StagedCorsFilter).
 */
public class PlatformOriginPolicy {

    private static final Logger log = LoggerFactory.getLogger(PlatformOriginPolicy.class);

    /** Platform and brand domains; any subdomain of one is allowed. */
    public static final String DEFAULT_PLATFORM_DOMAINS =
            "vacademy.io,vacademy.ai,vimotion.ai,vidyayatan.com,voomsales.com,examezy.com,evalezy.com,tutezy.ai,telleo.ai,letstalkvet.com";

    /**
     * Origins the installed apps send: Capacitor on iOS (capacitor://localhost) and Android
     * (https://localhost; http://localhost on builds made before Capacitor 6), and Electron.
     * Matched exactly, so http://localhost:5173 and the like are not covered.
     */
    public static final String DEFAULT_APP_ORIGINS =
            "capacitor://localhost,ionic://localhost,https://localhost,http://localhost,capacitor-electron://-";

    private static final String RESOLVE_PATH = "/admin-core-service/public/domain-routing/v1/resolve";
    private static final String ANY_SUBDOMAIN = "*";
    private static final long KNOWN_TTL_MS = 10 * 60 * 1000L;
    private static final long UNKNOWN_TTL_MS = 60 * 1000L;
    private static final int MAX_CACHE_ENTRIES = 5_000;

    record CachedHost(boolean known, long expiresAt) {
    }

    private final Map<String, CachedHost> cache = new ConcurrentHashMap<>();
    private final Map<String, Boolean> lookupsInFlight = new ConcurrentHashMap<>();
    private final RestTemplate restTemplate;
    private final String adminCoreBaseUrl;
    private final List<String> platformDomains;
    private final List<String> appOrigins;
    private final boolean allowLocalhost;
    private final ExecutorService lookupExecutor = new ThreadPoolExecutor(1, 2, 60, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(200), r -> {
                Thread t = new Thread(r, "origin-policy-lookup");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.DiscardPolicy());

    public PlatformOriginPolicy(String adminCoreBaseUrl, String platformDomains, String appOrigins,
                                boolean allowLocalhost) {
        this.adminCoreBaseUrl = adminCoreBaseUrl;
        this.platformDomains = parseDomains(platformDomains);
        this.appOrigins = Arrays.stream((StringUtils.hasText(appOrigins) ? appOrigins : DEFAULT_APP_ORIGINS).split(","))
                .map(o -> o.trim().toLowerCase(Locale.ROOT))
                .filter(StringUtils::hasText)
                .toList();
        this.allowLocalhost = allowLocalhost;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(2000);
        this.restTemplate = new RestTemplate(factory);
    }

    static List<String> parseDomains(String raw) {
        String value = StringUtils.hasText(raw) ? raw : DEFAULT_PLATFORM_DOMAINS;
        return Arrays.stream(value.split(","))
                .map(d -> normalize(d.trim()))
                .filter(StringUtils::hasText)
                .toList();
    }

    /**
     * The decision when it can be made without a network call: allowed or refused from the
     * origin alone, or from the cached domain lookup. Empty when the host still has to be
     * looked up in institute_domain_routing.
     */
    public Optional<Boolean> quickDecision(String origin) {
        if (origin != null && appOrigins.contains(origin.trim().toLowerCase(Locale.ROOT))) {
            return Optional.of(true);
        }
        URI uri = parse(origin);
        if (uri == null) {
            return Optional.of(false);
        }
        String host = normalize(uri.getHost());
        if (isLoopback(host)) {
            return Optional.of(allowLocalhost);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return Optional.of(false);
        }
        if (isPlatformHost(host)) {
            return Optional.of(true);
        }
        CachedHost cached = cache.get(host);
        if (cached != null && cached.expiresAt() > System.currentTimeMillis()) {
            return Optional.of(cached.known());
        }
        return Optional.empty();
    }

    /**
     * A loopback origin that is not one of the installed apps' exact origins, i.e. a local dev
     * server, while the development flag is off.
     */
    public boolean isLoopbackDevOrigin(String origin) {
        if (allowLocalhost || origin == null || appOrigins.contains(origin.trim().toLowerCase(Locale.ROOT))) {
            return false;
        }
        URI uri = parse(origin);
        return uri != null && isLoopback(normalize(uri.getHost()));
    }

    /** Full decision; may call admin-core (2 s timeouts) when the host is not cached. */
    public boolean isAllowed(String origin) {
        Optional<Boolean> quick = quickDecision(origin);
        if (quick.isPresent()) {
            return quick.get();
        }
        return isRoutedHost(normalize(parse(origin).getHost()));
    }

    /** Looks the origin's host up in the background, so a later quickDecision has the answer. */
    public void lookUpLater(String origin) {
        URI uri = parse(origin);
        if (uri == null) {
            return;
        }
        String host = normalize(uri.getHost());
        if (lookupsInFlight.putIfAbsent(host, Boolean.TRUE) != null) {
            return;
        }
        try {
            lookupExecutor.execute(() -> {
                try {
                    isRoutedHost(host);
                } finally {
                    lookupsInFlight.remove(host);
                }
            });
        } catch (RuntimeException e) {
            lookupsInFlight.remove(host);
        }
    }

    boolean isPlatformHost(String host) {
        return platformDomains.stream().anyMatch(d -> host.equals(d) || host.endsWith("." + d));
    }

    private boolean isRoutedHost(String host) {
        long now = System.currentTimeMillis();
        CachedHost cached = cache.get(host);
        if (cached != null && cached.expiresAt() > now) {
            return cached.known();
        }
        try {
            boolean known = lookup(host);
            if (cache.size() >= MAX_CACHE_ENTRIES) {
                cache.clear();
            }
            cache.put(host, new CachedHost(known, now + (known ? KNOWN_TTL_MS : UNKNOWN_TTL_MS)));
            return known;
        } catch (Exception e) {
            log.warn("Could not check the origin host {}: {}", host, e.getClass().getSimpleName());
            return cached != null && cached.known();
        }
    }

    /** First label as the subdomain, and for a bare domain its wildcard row, as the portals resolve it. */
    private boolean lookup(String host) {
        int firstDot = host.indexOf('.');
        if (firstDot < 0) {
            return false;
        }
        String rest = host.substring(firstDot + 1);
        if (rest.contains(".") && rowExists(rest, host.substring(0, firstDot))) {
            return true;
        }
        return rowExists(host, ANY_SUBDOMAIN);
    }

    /** Throws when admin-core gives no clear answer, so that is never read as "unknown host". */
    boolean rowExists(String domain, String subdomain) {
        if (!StringUtils.hasText(adminCoreBaseUrl)) {
            throw new IllegalStateException("admin-core base URL is not set");
        }
        URI uri = UriComponentsBuilder.fromUriString(adminCoreBaseUrl + RESOLVE_PATH)
                .queryParam("domain", domain)
                .queryParam("subdomain", subdomain)
                .encode()
                .build()
                .toUri();
        try {
            return restTemplate.getForEntity(uri, String.class).getStatusCode().is2xxSuccessful();
        } catch (HttpClientErrorException.NotFound e) {
            return false;
        }
    }

    /** Null for anything that is not a plain http(s) origin with a host. */
    static URI parse(String origin) {
        if (!StringUtils.hasText(origin)) {
            return null;
        }
        try {
            URI uri = URI.create(origin.trim());
            String scheme = uri.getScheme();
            boolean web = "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
            return web && StringUtils.hasText(uri.getHost()) && uri.getRawUserInfo() == null ? uri : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String normalize(String host) {
        String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        while (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        return h;
    }

    private static boolean isLoopback(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host);
    }
}
