package vacademy.io.admin_core_service.features.learner_tracking.controller;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.embedding.controller.EmbeddingController;
import vacademy.io.admin_core_service.features.embedding.service.ApiDocEmbeddingService;
import vacademy.io.admin_core_service.features.embedding.service.EmbeddingService;
import vacademy.io.admin_core_service.features.learner_tracking.repository.ActivityLogRepository;
import vacademy.io.admin_core_service.features.learner_tracking.service.ActivityLogProcessorService;
import vacademy.io.admin_core_service.features.learner_tracking.service.LLMActivityAnalyticsService;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Analytics batch triggers and the embedding routes are platform operations: without a
 * platform super admin (the allowlist is unset in tests) they are refused before any work.
 */
class OperationsRoutesSuperAdminTest {

    private final ActivityLogProcessorService processor = mock(ActivityLogProcessorService.class);
    private final LearnerLLMAnalyticsController analytics = new LearnerLLMAnalyticsController(processor,
            mock(ActivityLogRepository.class), mock(LLMActivityAnalyticsService.class), mock(SlideRepository.class),
            mock(StaffRouteGuard.class), mock(vacademy.io.admin_core_service.core.security.SignedIntakeGuard.class));

    private final EmbeddingService embeddingService = mock(EmbeddingService.class);
    private final ApiDocEmbeddingService apiDocEmbeddingService = mock(ApiDocEmbeddingService.class);
    private final EmbeddingController embedding = new EmbeddingController(embeddingService, apiDocEmbeddingService);

    private static CustomUserDetails admin() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("admin-1");
        dto.setUsername("admin-1");
        dto.setRootUser(true);
        dto.setAuthorities(List.of("ADMIN"));
        return new CustomUserDetails(dto);
    }

    @Test
    void analyticsBatchRoutesRefuseEveryoneButSuperAdmins() {
        for (CustomUserDetails caller : new CustomUserDetails[] {null, admin()}) {
            assertThrows(VacademyException.class, () -> analytics.processAllRawLogs(caller));
            assertThrows(VacademyException.class, () -> analytics.reprocessActivityLog("log-1", caller));
            assertThrows(VacademyException.class, () -> analytics.getSchedulerStatus(caller));
            assertThrows(VacademyException.class, () -> analytics.triggerScheduler(caller));
        }
        verifyNoInteractions(processor);
    }

    @Test
    void embeddingRoutesRefuseEveryoneButSuperAdmins() {
        assertThrows(VacademyException.class, () -> embedding.generateApiDocEmbeddings(null, admin()));
        assertThrows(VacademyException.class, () -> embedding.updateApiDocEmbeddings(null, null));
        assertThrows(VacademyException.class, () -> embedding.loadEmbedding("x", admin()));
        verifyNoInteractions(embeddingService, apiDocEmbeddingService);
    }

    @Test
    void reportsNeedASignedInCaller() {
        assertThrows(VacademyException.class, () -> analytics.processOnDemand("u-1", "s-1", null));
        verify(processor, never()).processOnDemand(anyString(), anyString());
    }
}
