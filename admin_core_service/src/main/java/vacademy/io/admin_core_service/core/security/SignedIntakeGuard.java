package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * {@code POST /llm-analytics/assessment} takes submissions from assessment_service. Its path has
 * no {@code internal} segment, so InternalAuthFilter does not check the client credentials that
 * assessment_service sends with every call; this does.
 *
 * <p>{@code security.llm-analytics-intake.mode}: {@code off} = no check; {@code log} (and any
 * other value) = write {@code LLM_ANALYTICS_INTAKE_UNSIGNED} and accept; {@code enforce} (default) =
 * refuse. The line says only whether a client name was sent, never its value.
 */
@Slf4j
@Component
public class SignedIntakeGuard {

    private final String mode;
    private final OpenRouteGuard internalClients;

    public SignedIntakeGuard(@Value("${security.llm-analytics-intake.mode:enforce}") String mode,
                             OpenRouteGuard internalClients) {
        this.mode = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.internalClients = internalClients;
    }

    public boolean allows(HttpServletRequest request) {
        if ("off".equals(mode) || internalClients.isInternalClient(request)) {
            return true;
        }
        boolean enforce = "enforce".equals(mode);
        log.warn("LLM_ANALYTICS_INTAKE_UNSIGNED mode={} client_name_sent={}", enforce ? "enforce" : "log",
                request != null && request.getHeader("clientName") != null);
        return !enforce;
    }
}
