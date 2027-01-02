package vacademy.io.admin_core_service.features.site_plan.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.sql.Timestamp;

/** One plot of a {@link SitePlan}. */
@Entity
@Table(name = "site_plan_unit")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SitePlanUnit {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, length = 36)
    private String id;

    @Column(name = "site_plan_id", nullable = false, length = 36)
    private String sitePlanId;

    /** The number on the drawing, e.g. A-25. Unique in its plan. */
    @Column(name = "code", nullable = false, length = 32)
    private String code;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder;

    @Column(name = "dimensions", length = 64)
    private String dimensions;

    @Column(name = "area_sqft", precision = 12, scale = 2)
    private BigDecimal areaSqft;

    /** Sides on a road, front first: "W:9,S:12" (direction : width in metres). Two sides = corner. */
    @Column(name = "roads", length = 64)
    private String roads;

    /** Rupees; null = no price is shown. */
    @Column(name = "rate_per_sqft", precision = 10, scale = 2)
    private BigDecimal ratePerSqft;

    /** AVAILABLE | HOLD | BOOKED | ON_REQUEST. */
    @Column(name = "status", nullable = false, length = 16)
    private String status;

    /** Staff only (a buyer's name, say). Never sent to the public site. */
    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "updated_by", length = 36)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Timestamp updatedAt;
}
