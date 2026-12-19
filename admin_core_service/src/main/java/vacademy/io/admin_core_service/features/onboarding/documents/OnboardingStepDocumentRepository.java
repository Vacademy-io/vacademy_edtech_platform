package vacademy.io.admin_core_service.features.onboarding.documents;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OnboardingStepDocumentRepository extends JpaRepository<OnboardingStepDocument, String> {

    List<OnboardingStepDocument> findByStepInstanceIdAndStatusNot(String stepInstanceId, String status);

    Optional<OnboardingStepDocument> findByStepInstanceIdAndDocumentKeyAndStatusNot(
            String stepInstanceId, String documentKey, String status);
}
