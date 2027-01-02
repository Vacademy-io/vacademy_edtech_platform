package vacademy.io.admin_core_service.features.browser_policy_report;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * Collects browser content-policy reports from the admin and learner web apps into the logs.
 *
 * <p>The apps' Content-Security-Policy-Report-Only header points here ({@code report-uri}
 * and {@code report-to}), with {@code ?app=admin} or {@code ?app=learner}. Browsers send these
 * without credentials, so the route is open: it sits under {@code /admin-core-service/open/**},
 * which ApplicationSecurityConfig already permits. It reads no data, writes nothing but a log
 * line, and answers 204 to everything except a body over 16 KB (413).
 *
 * <p>The body is read as raw bytes, whatever the Content-Type
 * ({@code application/csp-report} or {@code application/reports+json}), so no message
 * converter can refuse it. See {@link BrowserPolicyReportParser} for what is kept.
 */
@Slf4j
@RestController
@RequestMapping("/admin-core-service/open/v1")
public class BrowserPolicyReportController {

    static final int MAX_LINES_PER_MINUTE = 300;

    private final BrowserPolicyReportLimiter limiter = new BrowserPolicyReportLimiter(MAX_LINES_PER_MINUTE);

    @PostMapping("/browser-policy-report")
    public ResponseEntity<Void> receive(HttpServletRequest request,
                                        @RequestParam(value = "app", required = false) String app) {
        long declared = request.getContentLengthLong();
        if (declared > BrowserPolicyReportParser.MAX_BODY_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(BrowserPolicyReportParser.MAX_BODY_BYTES + 1);
        } catch (IOException | RuntimeException unreadable) {
            return ResponseEntity.noContent().build();
        }
        if (body.length > BrowserPolicyReportParser.MAX_BODY_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }
        record(body, app, System.currentTimeMillis());
        return ResponseEntity.noContent().build();
    }

    /** Logs the report lines within the per-minute cap; returns how many were logged. */
    int record(byte[] body, String app, long nowMillis) {
        List<String> lines;
        try {
            lines = BrowserPolicyReportParser.toLogLines(body, app);
        } catch (RuntimeException unexpected) {
            return 0;
        }
        int logged = 0;
        for (String line : lines) {
            BrowserPolicyReportLimiter.Decision decision = limiter.admit(nowMillis);
            if (decision.droppedInLastWindow() > 0) {
                log.info("BROWSER_POLICY_REPORT_DROPPED count={}", decision.droppedInLastWindow());
            }
            if (decision.allowed()) {
                log.info("{}", line);
                logged++;
            }
        }
        return logged;
    }
}
