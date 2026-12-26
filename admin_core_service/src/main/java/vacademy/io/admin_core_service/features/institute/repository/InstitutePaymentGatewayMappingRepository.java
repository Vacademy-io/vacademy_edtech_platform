package vacademy.io.admin_core_service.features.institute.repository;

import org.apache.catalina.LifecycleState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.institute.entity.InstitutePaymentGatewayMapping;

import java.util.List;
import java.util.Optional;

public interface InstitutePaymentGatewayMappingRepository
        extends JpaRepository<InstitutePaymentGatewayMapping, String> {
    Optional<InstitutePaymentGatewayMapping> findByInstituteIdAndVendorAndStatusIn(String instituteId, String vendor,
            List<String> status);

    /**
     * Find the latest payment gateway mapping for an institute by createdAt date.
     * Used to get the vendor/vendorId for EnrollInvite entries.
     */
    Optional<InstitutePaymentGatewayMapping> findFirstByInstituteIdAndStatusInOrderByCreatedAtDesc(String instituteId,
            List<String> status);

    List<InstitutePaymentGatewayMapping> findAllByInstituteIdAndStatusIn(String instituteId, List<String> status);

    /** Every institute's mapping of one gateway, e.g. to find whose webhook secret signed an event. */
    List<InstitutePaymentGatewayMapping> findAllByVendorAndStatusIn(String vendor, List<String> status);

    /** Vendor, status and the public key id of a mapping: no secret field of the stored JSON is read out. */
    interface GatewayStatusRow {
        String getVendor();

        String getStatus();

        /** {@code apiKey}, else {@code keyId}, of the stored JSON; null when neither is there. */
        String getPublicKeyId();
    }

    /**
     * The status rows of an institute's mappings for a status screen. The public key id is cut out of the stored
     * JSON in the database, so the secret fields never reach the application.
     */
    @Query(value = "SELECT m.vendor AS vendor, m.status AS status, "
            + "COALESCE(substring(m.payment_gateway_specific_data from '\"apiKey\"\\s*:\\s*\"([^\"]*)\"'), "
            + "substring(m.payment_gateway_specific_data from '\"keyId\"\\s*:\\s*\"([^\"]*)\"')) "
            + "AS \"publicKeyId\" "
            + "FROM institute_payment_gateway_mapping m "
            + "WHERE m.institute_id = :instituteId AND m.status IN (:statuses)", nativeQuery = true)
    List<GatewayStatusRow> findStatusRows(@Param("instituteId") String instituteId,
                                          @Param("statuses") List<String> statuses);
}
