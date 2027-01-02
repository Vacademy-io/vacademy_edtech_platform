package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.common.exceptions.VacademyException;

/**
 * For routes that only our own services call: the request must carry a service's clientName and
 * Signature headers. With {@code security.service-lookups.require-client=false} a call without
 * them is answered and logged as {@code SERVICE_LOOKUP_UNSIGNED}.
 */
@Slf4j
@Component
public class OwnServiceCallGuard {

    private final OpenRouteGuard openRouteGuard;
    private final boolean required;

    public OwnServiceCallGuard(OpenRouteGuard openRouteGuard,
            @Value("${security.service-lookups.require-client:true}") boolean required) {
        this.openRouteGuard = openRouteGuard;
        this.required = required;
    }

    public void require(String route, HttpServletRequest request) {
        if (openRouteGuard.isInternalClient(request)) {
            return;
        }
        if (required) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid client authentication");
        }
        log.warn("SERVICE_LOOKUP_UNSIGNED route={}", route);
    }
}
