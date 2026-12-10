package vacademy.io.admin_core_service.features.learner_reports.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vacademy.io.admin_core_service.features.learner_reports.entity.BatchReportAi;

import java.util.Optional;

public interface BatchReportAiRepository extends JpaRepository<BatchReportAi, String> {

    Optional<BatchReportAi> findFirstByInstituteIdAndScopeKeyOrderByCreatedAtDesc(String instituteId, String scopeKey);

    Optional<BatchReportAi> findFirstByInstituteIdAndScopeKeyAndStatusOrderByCreatedAtDesc(
            String instituteId, String scopeKey, String status);

    Optional<BatchReportAi> findFirstByInstituteIdAndGroupKeyAndStatusOrderByCreatedAtDesc(
            String instituteId, String groupKey, String status);

    Optional<BatchReportAi> findByIdAndInstituteIdAndGroupKeyAndStatus(
            String id, String instituteId, String groupKey, String status);
}
