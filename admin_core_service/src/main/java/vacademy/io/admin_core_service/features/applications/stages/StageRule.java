package vacademy.io.admin_core_service.features.applications.stages;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

import java.util.Date;

/** At this moment of the process, the lead goes to this stage. */
@Entity
@Table(name = "admission_stage_rule")
@Getter
@Setter
@NoArgsConstructor
public class StageRule {

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "flow_id", nullable = false)
    private String flowId;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private StageMoment moment;

    @Column(name = "step_id")
    private String stepId;

    @Column(name = "lead_status_id", nullable = false)
    private String leadStatusId;

    @Column(name = "on_since", nullable = false)
    private Date onSince = new Date();
}
