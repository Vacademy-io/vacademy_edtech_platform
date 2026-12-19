package vacademy.io.admin_core_service.features.applications.link;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.util.Date;

/** The link one enquiry applies with. It says who is applying; it never signs an existing account in. */
@Entity
@Table(name = "admission_apply_link")
@Getter
@Setter
@NoArgsConstructor
public class ApplyLink {

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "intake_id", nullable = false)
    private String intakeId;

    /** The enquiry (audience_response). */
    @Column(name = "response_id", nullable = false)
    private String responseId;

    @Column(nullable = false)
    private String code;

    @Column(name = "first_opened_at")
    private Date firstOpenedAt;

    @Column(name = "applied_at")
    private Date appliedAt;
}
