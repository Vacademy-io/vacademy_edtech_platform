package vacademy.io.admin_core_service.features.billing_profile.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/** The billing profile a centre (sub-organisation) issues its documents under. One row per centre. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "billing_profile_centre")
public class BillingProfileCentre {

    @Id
    @Column(name = "sub_org_id")
    private String subOrgId;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "billing_profile_id", nullable = false)
    private String billingProfileId;

    @Column(name = "created_by")
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
