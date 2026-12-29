package vacademy.io.admin_core_service.features.slide.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.admin_core_service.features.slide.entity.ScormPageResponse;

@Repository
public interface ScormPageResponseRepository extends JpaRepository<ScormPageResponse, String> {

    /**
     * Saves one visit in a single statement. An existing visit is only overwritten for the same
     * institute and package, so a visit id cannot be used to write over another page answers.
     * Returns 0 when the id already belongs to a different institute or package.
     */
    @Modifying
    @Query(value = "INSERT INTO scorm_page_response (id, institute_id, catalogue_id, launch_url, "
            + "completion_status, success_status, score_raw, cmi_json) "
            + "VALUES (:id, :instituteId, :catalogueId, :launchUrl, :completionStatus, :successStatus, "
            + ":scoreRaw, CAST(:cmiJson AS jsonb)) "
            + "ON CONFLICT (id) DO UPDATE SET completion_status = EXCLUDED.completion_status, "
            + "success_status = EXCLUDED.success_status, score_raw = EXCLUDED.score_raw, "
            + "cmi_json = EXCLUDED.cmi_json, updated_at = now() "
            + "WHERE scorm_page_response.institute_id = EXCLUDED.institute_id "
            + "AND scorm_page_response.launch_url = EXCLUDED.launch_url", nativeQuery = true)
    int upsert(@Param("id") String id,
               @Param("instituteId") String instituteId,
               @Param("catalogueId") String catalogueId,
               @Param("launchUrl") String launchUrl,
               @Param("completionStatus") String completionStatus,
               @Param("successStatus") String successStatus,
               @Param("scoreRaw") Double scoreRaw,
               @Param("cmiJson") String cmiJson);

    Page<ScormPageResponse> findByInstituteIdAndLaunchUrlOrderByCreatedAtDescIdAsc(String instituteId,
                                                                                    String launchUrl,
                                                                                    Pageable pageable);
}
