package vacademy.io.admin_core_service.features.catalogue_blog.service;

import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.core.external.OutboundUrlGuard;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;

/**
 * Calls a website deploy hook (Cloudflare Pages, Vercel, Netlify, or the site
 * own rebuild/revalidate endpoint): one POST with a small JSON body. Hosting
 * services ignore the body; a custom endpoint can verify it with the optional
 * secret (X-Vacademy-Signature: sha256=HMAC-SHA256(secret, body) in hex).
 *
 * The target is an admin-entered URL, so every call is checked by
 * {@link OutboundUrlGuard} first and redirects are not followed (a redirect
 * could point back inside the cluster after the check).
 */
@Component
public class BlogDeployHookClient {

    static final String SIGNATURE_HEADER = "X-Vacademy-Signature";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final int MAX_ERROR_CHARS = 500;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /** OK = 2xx; FAILED = reached but refused, or unreachable; BLOCKED = the URL may not be called. */
    public record Result(String outcome, Integer httpStatus, String error) {
        public boolean ok() {
            return "OK".equals(outcome);
        }
    }

    public Result call(String hookUrl, String secret, String jsonBody) {
        URI uri;
        try {
            uri = URI.create(hookUrl.trim());
        } catch (Exception e) {
            return new Result("BLOCKED", null, "The deploy hook is not a valid URL");
        }
        String blocked = OutboundUrlGuard.blockReason(uri);
        if (blocked != null) {
            return new Result("BLOCKED", null, "The deploy hook cannot be called: " + blocked);
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .header("User-Agent", "Vacademy-Blog-Publisher/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        if (secret != null && !secret.isBlank()) {
            req.header(SIGNATURE_HEADER, "sha256=" + sign(secret, jsonBody));
        }
        try {
            HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            int status = res.statusCode();
            if (status >= 200 && status < 300) {
                return new Result("OK", status, null);
            }
            String detail = status >= 300 && status < 400
                    ? "The deploy hook answered with a redirect; use the final URL"
                    : "The deploy hook answered " + status + snippet(res.body());
            return new Result("FAILED", status, cap(detail));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result("FAILED", null, "Interrupted while calling the deploy hook");
        } catch (Exception e) {
            return new Result("FAILED", null, cap("Could not reach the deploy hook: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " " + e.getMessage())));
        }
    }

    static String sign(String secret, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String snippet(String body) {
        if (body == null || body.isBlank()) return "";
        String flat = body.replaceAll("\\s+", " ").trim();
        return ": " + (flat.length() > 200 ? flat.substring(0, 200) + "..." : flat);
    }

    private static String cap(String s) {
        return s.length() > MAX_ERROR_CHARS ? s.substring(0, MAX_ERROR_CHARS) : s;
    }
}
