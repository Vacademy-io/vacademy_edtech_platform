package vacademy.io.admin_core_service.features.onboarding.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

import java.util.Date;

@Entity
@Table(name = "onboarding_flow")
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class OnboardingFlow {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, unique = true)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "description")
    private String description;

    @Column(name = "status", nullable = false)
    private String status; // DRAFT, ACTIVE, ARCHIVED

    @Column(name = "start_mode", nullable = false)
    private String startMode; // MANUAL, AUTO, BOTH -- UI metadata only

    /** JSON: who the flow is for. Null = everyone. Read through OnboardingFlowRules. */
    @Column(name = "audience_rule")
    private String audienceRule;

    /** JSON: what starts the flow on its own. Null = by hand only. Read through OnboardingFlowRules. */
    @Column(name = "start_rule")
    private String startRule;

    @Column(name = "created_by_user_id")
    private String createdByUserId;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Date createdAt;

    /** Null on insert lets the column default apply; every later edit of the flow or a step sets it. */
    @Column(name = "updated_at", insertable = false)
    private Date updatedAt;
}
