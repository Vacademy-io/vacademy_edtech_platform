package vacademy.io.admin_core_service.features.site_plan.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.sql.Timestamp;

/** The drawing of a plot layout. What each plot's status is lives in {@link SitePlanUnit}. */
@Entity
@Table(name = "site_plan")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SitePlan {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, length = 36)
    private String id;

    @Column(name = "institute_id", nullable = false, length = 36)
    private String instituteId;

    @Column(name = "name", nullable = false)
    private String name;

    /** JSON, checked by SitePlanDrawing before it is stored. */
    @Column(name = "drawing", nullable = false, columnDefinition = "TEXT")
    private String drawing;

    @Column(name = "created_by", length = 36)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Timestamp createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Timestamp updatedAt;
}
