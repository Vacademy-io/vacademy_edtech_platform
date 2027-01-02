package vacademy.io.admin_core_service.features.health.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Connectivity results carry a fixed category, never the exception's own text. */
class HealthConnectivityErrorTextTest {

    @Test
    void categoriesHideExceptionDetail() {
        assertEquals("unreachable", HealthDiagnosticsController.failureCategory(
                new ResourceAccessException("I/O error on GET request for \"http://10.0.0.5:8071/x\"")));
        assertEquals("http 503", HealthDiagnosticsController.failureCategory(
                new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "upstream detail")));
        assertEquals("check failed", HealthDiagnosticsController.failureCategory(
                new IllegalStateException("internal detail")));
    }
}
