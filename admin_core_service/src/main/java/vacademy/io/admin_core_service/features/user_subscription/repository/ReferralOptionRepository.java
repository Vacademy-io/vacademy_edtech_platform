package vacademy.io.admin_core_service.features.user_subscription.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralOption;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ReferralOptionRepository extends JpaRepository<ReferralOption, String> {
    List<ReferralOption> findBySourceAndSourceIdAndStatusIn(String source, String sourceId, List<String> status);
    Optional<ReferralOption> findFirstBySourceAndSourceIdAndTagAndStatusInOrderByCreatedAtDesc(
            String source,
            String sourceId,
            String tag,
            List<String> status
    );

    /**
     * The options with these ids. Unlike {@code findAllById} it has no read-only transaction of its
     * own: a request that has not begun a transaction is answered where the writes go, which is where
     * a save reads the options it links.
     */
    List<ReferralOption> findByIdIn(Collection<String> ids);
}
