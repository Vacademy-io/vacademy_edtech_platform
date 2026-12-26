package vacademy.io.admin_core_service.features.applications.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

import java.util.Date;

/** Somebody applying to an intake. Who, and how far they are, is on the onboarding run. */
@Entity
@Table(name = "admission_application")
@Getter
@Setter
@NoArgsConstructor
public class AdmissionApplication {

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "intake_id", nullable = false)
    private String intakeId;

    @Column(name = "onboarding_instance_id", nullable = false)
    private String onboardingInstanceId;

    /** Counts up per institute; what staff and families quote. */
    @Column(nullable = false)
    private long number;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Date createdAt;
}
