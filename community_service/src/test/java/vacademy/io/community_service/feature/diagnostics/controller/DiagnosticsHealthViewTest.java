package vacademy.io.community_service.feature.diagnostics.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.community_service.feature.diagnostics.dto.InfrastructureHealthResponse;
import vacademy.io.community_service.feature.diagnostics.service.DiagnosticsService;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A signed-out caller of the health summary gets statuses, not names and addresses, in enforce mode. */
class DiagnosticsHealthViewTest {

    private static String body(String mode) throws Exception {
        InfrastructureHealthResponse full = InfrastructureHealthResponse.builder()
                .timestamp(Instant.now()).overallStatus("HEALTHY")
                .kubernetesInfrastructure(InfrastructureHealthResponse.KubernetesInfrastructure.builder()
                        .coredns(InfrastructureHealthResponse.ComponentHealth.builder().status("UP")
                                .pods(List.of(InfrastructureHealthResponse.PodInfo.builder()
                                        .name("private-pod").node("private-node").logs(List.of("private-log")).build()))
                                .build())
                        .loadBalancer(InfrastructureHealthResponse.LoadBalancerHealth.builder()
                                .status("UP").externalIp("private-ip").hostname("private-host").build())
                        .build())
                .applicationServices(List.of(InfrastructureHealthResponse.ServiceHealth.builder()
                        .name("media-service").status("UP").healthEndpoint("private-url").build()))
                .dependencies(InfrastructureHealthResponse.DependencyHealth.builder()
                        .redis(InfrastructureHealthResponse.RedisHealth.builder().status("UP").host("private-redis").build())
                        .postgresql(InfrastructureHealthResponse.DatabaseHealth.builder()
                                .status("UP").databaseName("private-db").build())
                        .build())
                .connectivityMatrix(List.of(InfrastructureHealthResponse.ConnectivityCheck.builder()
                        .errorMessage("private-error").build()))
                .recentEvents(List.of(InfrastructureHealthResponse.KubernetesEvent.builder()
                        .message("private-event").build()))
                .build();
        DiagnosticsService service = mock(DiagnosticsService.class);
        when(service.getInfrastructureHealth()).thenReturn(full);
        DiagnosticsController controller = new DiagnosticsController();
        ReflectionTestUtils.setField(controller, "diagnosticsService", service);
        controller.healthMode = mode;
        return new ObjectMapper().registerModule(new JavaTimeModule())
                .writeValueAsString(controller.getInfrastructureHealth().getBody());
    }

    @Test
    void enforceSendsStatusesOnly() throws Exception {
        assertThat(body("enforce")).doesNotContain("private-")
                .contains("\"overall_status\":\"HEALTHY\"", "media-service", "\"coredns\":{\"status\":\"UP\"");
    }

    @Test
    void logAndOffSendEverything() throws Exception {
        assertThat(body("log")).contains("private-node");
        assertThat(body("off")).contains("private-node");
    }
}
