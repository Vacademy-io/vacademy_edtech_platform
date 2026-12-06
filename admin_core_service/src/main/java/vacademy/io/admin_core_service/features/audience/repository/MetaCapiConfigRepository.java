package vacademy.io.admin_core_service.features.audience.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiConfig;

import java.util.List;
import java.util.Optional;

/**
 * Institute Meta Conversions API settings. The writes are native and each touches only
 * its own columns, so an admin save and a sender status update never undo each other.
 */
@Repository
public interface MetaCapiConfigRepository extends JpaRepository<MetaCapiConfig, String> {

    Optional<MetaCapiConfig> findByInstituteId(String instituteId);

    List<MetaCapiConfig> findByEnabledTrue();

    /**
     * Create or update the admin settings of an institute. A null tokenEnc keeps the
     * stored token, so other settings can change without pasting it again. enabled_at
     * is stamped only when the switch goes from off to on.
     */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value =
        "INSERT INTO meta_capi_config (id, institute_id, enabled, dataset_id, access_token_enc, " +
        "    stage_config_json, status, status_detail, enabled_at, created_at, updated_at) " +
        "VALUES (:id, :instituteId, :enabled, CAST(:datasetId AS VARCHAR), CAST(:tokenEnc AS TEXT), " +
        "    CAST(:stageConfigJson AS TEXT), CAST(:status AS VARCHAR), NULL, " +
        "    CASE WHEN :enabled THEN now() END, now(), now()) " +
        "ON CONFLICT (institute_id) DO UPDATE SET " +
        "    enabled_at = CASE WHEN EXCLUDED.enabled AND NOT meta_capi_config.enabled THEN now() " +
        "                      ELSE meta_capi_config.enabled_at END, " +
        "    enabled = EXCLUDED.enabled, " +
        "    dataset_id = EXCLUDED.dataset_id, " +
        "    access_token_enc = COALESCE(EXCLUDED.access_token_enc, meta_capi_config.access_token_enc), " +
        "    stage_config_json = EXCLUDED.stage_config_json, " +
        "    status = EXCLUDED.status, " +
        "    status_detail = NULL, " +
        "    updated_at = now()")
    int upsertSettings(@Param("id") String id,
                       @Param("instituteId") String instituteId,
                       @Param("enabled") boolean enabled,
                       @Param("datasetId") String datasetId,
                       @Param("tokenEnc") String tokenEnc,
                       @Param("stageConfigJson") String stageConfigJson,
                       @Param("status") String status);

    /** Record a sender outcome, e.g. TOKEN_INVALID with the reason Meta gave. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value =
        "UPDATE meta_capi_config SET status = CAST(:status AS VARCHAR), " +
        "status_detail = CAST(:detail AS TEXT) WHERE id = :id")
    int updateStatus(@Param("id") String id, @Param("status") String status, @Param("detail") String detail);

    /** Meta accepted events: stamp the time and mark the setup healthy. */
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query(nativeQuery = true, value =
        "UPDATE meta_capi_config SET last_sent_at = now(), status = 'ACTIVE', status_detail = NULL " +
        "WHERE id = :id")
    int markSent(@Param("id") String id);
}
