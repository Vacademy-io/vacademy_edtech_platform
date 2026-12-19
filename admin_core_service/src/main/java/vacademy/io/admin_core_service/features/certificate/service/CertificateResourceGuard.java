package vacademy.io.admin_core_service.features.certificate.service;

import com.openhtmltopdf.extend.FSStream;
import com.openhtmltopdf.extend.FSStreamFactory;
import com.openhtmltopdf.extend.FSUriResolver;
import com.openhtmltopdf.swing.NaiveUserAgent;
import lombok.extern.slf4j.Slf4j;
import vacademy.io.admin_core_service.core.external.OutboundUrlGuard;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Loads the images, stylesheets and fonts a certificate template points at.
 *
 * <p>Certificate artwork lives on public storage (S3 / CDN / Google Fonts), so
 * only http(s) URLs whose host resolves to a public address are fetched; inline
 * {@code data:} URIs pass through untouched. Every other target is skipped and
 * logged as {@code CERT_IMAGE_REFUSED host=...}, and the certificate renders
 * without that resource rather than failing.
 *
 * <p>Redirects are followed by hand so each hop gets the same address check.
 */
@Slf4j
public final class CertificateResourceGuard {

    static final int CONNECT_TIMEOUT_MS = 5_000;
    static final int READ_TIMEOUT_MS = 10_000;
    static final int MAX_REDIRECTS = 5;
    static final int MAX_BYTES = 25 * 1024 * 1024;

    private CertificateResourceGuard() {
    }

    /** A fetched resource: its bytes and the content type the server reported (may be null). */
    public record Fetched(byte[] bytes, String contentType) {
    }

    /** True when the URL may be fetched. Logs the refusal otherwise. */
    public static boolean isAllowed(String url) {
        String reason = refusalReason(url);
        if (reason != null) {
            log.warn("CERT_IMAGE_REFUSED host={} reason={}", hostOf(url), reason);
            return false;
        }
        return true;
    }

    /** Null when the URL may be fetched; otherwise a short reason. */
    static String refusalReason(String url) {
        if (url == null || url.isBlank()) {
            return "no URL";
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            // Storage keys with spaces are not valid URIs but were always
            // fetched; check scheme + host + port, which is all the guard reads.
            try {
                java.net.URL parsed = new java.net.URL(url.trim());
                if (parsed.getUserInfo() != null) {
                    return "URL contains credentials";
                }
                uri = new URI(parsed.getProtocol(), null, parsed.getHost(), parsed.getPort(), null, null, null);
            } catch (Exception notAUrl) {
                return "malformed URL";
            }
        }
        return OutboundUrlGuard.blockReason(uri);
    }

    /**
     * Fetches an http(s) URL after checking its address (and the address of
     * every redirect hop). Returns null when refused, on a non-200 answer or
     * on any I/O failure.
     */
    public static Fetched fetch(String url) {
        String current = url;
        try {
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (!isAllowed(current)) {
                    return null;
                }
                HttpURLConnection connection = (HttpURLConnection) new java.net.URL(current.trim()).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (PDF Generator)");
                try {
                    int status = connection.getResponseCode();
                    if (status >= 300 && status < 400) {
                        String location = connection.getHeaderField("Location");
                        if (location == null || location.isBlank()) {
                            return null;
                        }
                        current = new java.net.URL(new java.net.URL(current.trim()), location.trim()).toString();
                        continue;
                    }
                    if (status != 200) {
                        return null;
                    }
                    try (InputStream in = connection.getInputStream()) {
                        byte[] bytes = readCapped(in);
                        return bytes == null ? null : new Fetched(bytes, connection.getContentType());
                    }
                } finally {
                    connection.disconnect();
                }
            }
            log.warn("Certificate resource gave up after {} redirects host={}", MAX_REDIRECTS, hostOf(url));
        } catch (Exception e) {
            log.warn("Certificate resource fetch failed host={}: {}", hostOf(url), e.getMessage());
        }
        return null;
    }

    private static byte[] readCapped(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > MAX_BYTES) {
                log.warn("Certificate resource larger than {} bytes, skipped", MAX_BYTES);
                return null;
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /**
     * URI resolver for the PDF renderer: resolves exactly as the default one
     * does, then keeps only {@code data:} URIs and http(s) URLs on public
     * addresses. Returning null makes the renderer skip the resource.
     */
    public static FSUriResolver uriResolver() {
        FSUriResolver delegate = new NaiveUserAgent.DefaultUriResolver();
        return (baseUri, uri) -> {
            String resolved = delegate.resolveURI(baseUri, uri);
            if (resolved == null) {
                return null;
            }
            String lower = resolved.trim().toLowerCase(Locale.ROOT);
            if (lower.startsWith("data:")) {
                return resolved;
            }
            if (lower.startsWith("http://") || lower.startsWith("https://")) {
                return isAllowed(resolved) ? resolved : null;
            }
            log.warn("CERT_IMAGE_REFUSED host={} reason=scheme is not http/https", hostOf(resolved));
            return null;
        };
    }

    /** http(s) stream factory for the PDF renderer, backed by {@link #fetch(String)}. */
    public static FSStreamFactory httpStreamFactory() {
        return url -> {
            Fetched fetched = fetch(url);
            byte[] bytes = fetched == null ? null : fetched.bytes();
            return new FSStream() {
                @Override
                public InputStream getStream() {
                    return bytes == null ? null : new ByteArrayInputStream(bytes);
                }

                @Override
                public Reader getReader() {
                    return bytes == null ? null
                            : new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8);
                }
            };
        };
    }

    /** Host part only, for logs: never the path or query. */
    static String hostOf(String url) {
        if (url == null) {
            return "";
        }
        String trimmed = url.trim();
        int colon = trimmed.indexOf(':');
        String scheme = colon > 0 ? trimmed.substring(0, colon) : "";
        try {
            String host = new java.net.URL(trimmed).getHost();
            if (host != null && !host.isEmpty()) {
                return host;
            }
        } catch (Exception ignored) {
            // fall through to the scheme
        }
        return scheme.length() <= 12 ? scheme + ":" : "unparseable";
    }
}
