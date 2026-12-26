package vacademy.io.admin_core_service.features.intake.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDate;
import java.util.Date;

/** A session that is taking new people, with the dates it is open and the programmes on offer. */
@Entity
@Table(name = "intake")
@Getter
@Setter
@NoArgsConstructor
public class Intake {

    public static final String ACTIVE = "ACTIVE";
    public static final String ARCHIVED = "ARCHIVED";

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(nullable = false)
    private String name;

    /** Null until next year's session has been created. */
    @Column(name = "session_id")
    private String sessionId;

    /** The one centre taking people; null = the whole institute. */
    @Column(name = "sub_org_id")
    private String subOrgId;

    @Column(name = "opens_on")
    private LocalDate opensOn;

    @Column(name = "closes_on")
    private LocalDate closesOn;

    @Column(nullable = false)
    private String status = ACTIVE;

    /** The flow applicants go through; null = this intake takes enquiries only. */
    @Column(name = "application_flow_id")
    private String applicationFlowId;

    @Column(name = "application_max_choices", nullable = false)
    private int applicationMaxChoices = 3;

    /** Applicants get a login when they start, to fill the steps in themselves. */
    @Column(name = "applicants_fill_online", nullable = false)
    private boolean applicantsFillOnline;

    @Column(name = "created_by_user_id")
    private String createdByUserId;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Date createdAt;

    @Column(name = "updated_at", insertable = false)
    private Date updatedAt;
}
