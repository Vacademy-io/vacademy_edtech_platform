package vacademy.io.community_service.feature.diagnostics.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.common.exceptions.VacademyException;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.community_service.feature.diagnostics.dto.InfrastructureHealthResponse;
import vacademy.io.community_service.feature.diagnostics.service.DiagnosticsService;

/**
 * Infrastructure Diagnostics Controller
 * 
 * Placed in community-service intentionally so it remains accessible
 * even when critical services like admin-core or auth are down.
 * 
 * Provides comprehensive health and status information for:
 * - Kubernetes infrastructure (Ingress, cert-manager, Calico, Load Balancer)
 * - Application services (auth, admin, media, assessment, notification)
 * - Dependencies (Redis, PostgreSQL)
 * - Inter-service connectivity matrix
 *
 * /health and /health/quick stay open for the health dashboard; the detailed views
 * (pods, events, connectivity, database, redis) are for platform super admins.
 */
@Slf4j
@RestController
@RequestMapping("/community-service/diagnostics")
public class DiagnosticsController {

    @Autowired
    private DiagnosticsService diagnosticsService;

    /**
     * Get complete infrastructure health status
     * This is the main endpoint for the health dashboard
     * 
     * @return Complete infrastructure health including K8s, services, dependencies
     */
    @GetMapping("/health")
    public ResponseEntity<InfrastructureHealthResponse> getInfrastructureHealth() {
        InfrastructureHealthResponse full = diagnosticsService.getInfrastructureHealth();
        return ResponseEntity.ok(showFullHealth() ? full : statusOnly(full));
    }

    /**
     * {@code security.diagnostics-health.mode}: pod and node names, internal addresses and events
     * are for platform super admins; everyone else needs only each part's status. {@code log}
     * still sends everything and writes {@code DIAGNOSTICS_HEALTH_WOULD_TRIM},
     * {@code enforce} (default) sends the statuses, {@code off} skips the check.
     */
    @Value("${security.diagnostics-health.mode:enforce}")
    String healthMode = "enforce";

    private boolean showFullHealth() {
        if ("off".equalsIgnoreCase(healthMode)) {
            return true;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails user) {
            try {
                SuperAdminAuthUtil.requireSuperAdmin(user);
                return true;
            } catch (VacademyException notSuperAdmin) {
                // Falls through to the statuses.
            }
        }
        if ("enforce".equalsIgnoreCase(healthMode)) {
            return false;
        }
        log.warn("DIAGNOSTICS_HEALTH_WOULD_TRIM");
        return true;
    }

    /** Same shape as the full answer, with names, addresses, logs and events left out. */
    static InfrastructureHealthResponse statusOnly(InfrastructureHealthResponse full) {
        InfrastructureHealthResponse out = new InfrastructureHealthResponse();
        out.setTimestamp(full.getTimestamp());
        out.setOverallStatus(full.getOverallStatus());
        var k8s = full.getKubernetesInfrastructure();
        if (k8s != null) {
            out.setKubernetesInfrastructure(InfrastructureHealthResponse.KubernetesInfrastructure.builder()
                    .ingressNginx(statusOnly(k8s.getIngressNginx()))
                    .certManager(statusOnly(k8s.getCertManager()))
                    .calicoNetwork(statusOnly(k8s.getCalicoNetwork()))
                    .coredns(statusOnly(k8s.getCoredns()))
                    .loadBalancer(k8s.getLoadBalancer() == null ? null
                            : InfrastructureHealthResponse.LoadBalancerHealth.builder()
                                    .status(k8s.getLoadBalancer().getStatus()).build())
                    .build());
        }
        if (full.getApplicationServices() != null) {
            out.setApplicationServices(full.getApplicationServices().stream()
                    .map(s -> InfrastructureHealthResponse.ServiceHealth.builder()
                            .name(s.getName()).status(s.getStatus()).responseTimeMs(s.getResponseTimeMs())
                            .publicHealthEndpoint(s.getPublicHealthEndpoint()).lastCheck(s.getLastCheck()).build())
                    .toList());
        }
        var deps = full.getDependencies();
        if (deps != null) {
            out.setDependencies(InfrastructureHealthResponse.DependencyHealth.builder()
                    .redis(deps.getRedis() == null ? null : InfrastructureHealthResponse.RedisHealth.builder()
                            .status(deps.getRedis().getStatus()).connected(deps.getRedis().isConnected()).build())
                    .postgresql(deps.getPostgresql() == null ? null : InfrastructureHealthResponse.DatabaseHealth.builder()
                            .status(deps.getPostgresql().getStatus())
                            .connected(deps.getPostgresql().isConnected()).build())
                    .build());
        }
        out.setConnectivityMatrix(List.of());
        out.setRecentEvents(List.of());
        return out;
    }

    private static InfrastructureHealthResponse.ComponentHealth statusOnly(
            InfrastructureHealthResponse.ComponentHealth full) {
        return full == null ? null : InfrastructureHealthResponse.ComponentHealth.builder()
                .status(full.getStatus()).pods(List.of()).build();
    }

    /**
     * Quick health check - lightweight endpoint
     * Returns just UP/DOWN for critical components with response times
     */
    @GetMapping("/health/quick")
    public ResponseEntity<Object> getQuickHealth() {
        return ResponseEntity.ok(diagnosticsService.getQuickHealth());
    }

    /**
     * Get detailed Kubernetes pod status for all namespaces
     * Includes: ingress-nginx, cert-manager, kube-system, default
     */
    @GetMapping("/kubernetes/pods")
    public ResponseEntity<Object> getKubernetesPodStatus(@RequestAttribute("user") CustomUserDetails user) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(diagnosticsService.getKubernetesPodStatus());
    }

    /**
     * Get inter-service connectivity status
     * Tests: auth↔admin, admin↔media, admin↔assessment, etc.
     */
    @GetMapping("/connectivity")
    public ResponseEntity<Object> getConnectivityStatus(@RequestAttribute("user") CustomUserDetails user) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(diagnosticsService.getConnectivityStatus());
    }

    /**
     * Get recent Kubernetes events (warnings/errors only)
     * Useful for diagnosing recent issues
     */
    @GetMapping("/kubernetes/events")
    public ResponseEntity<Object> getKubernetesEvents(@RequestAttribute("user") CustomUserDetails user) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(diagnosticsService.getRecentEvents());
    }

    /**
     * Get database connectivity status for all services
     */
    @GetMapping("/database")
    public ResponseEntity<Object> getDatabaseHealth(@RequestAttribute("user") CustomUserDetails user) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(diagnosticsService.getDatabaseHealth());
    }

    /**
     * Get Redis health and stats
     */
    @GetMapping("/redis")
    public ResponseEntity<Object> getRedisHealth(@RequestAttribute("user") CustomUserDetails user) {
        SuperAdminAuthUtil.requireSuperAdmin(user);
        return ResponseEntity.ok(diagnosticsService.getRedisHealth());
    }
}
