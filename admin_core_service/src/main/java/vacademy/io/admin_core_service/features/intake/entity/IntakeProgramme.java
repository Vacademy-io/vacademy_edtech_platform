package vacademy.io.admin_core_service.features.intake.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

/** A course and level people can join in an intake. */
@Entity
@Table(name = "intake_programme")
@Getter
@Setter
@NoArgsConstructor
public class IntakeProgramme {

    public static final String ACTIVE = "ACTIVE";
    /** Taken off the intake, kept because leads already asked about it. */
    public static final String REMOVED = "REMOVED";

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "intake_id", nullable = false)
    private String intakeId;

    @Column(name = "package_id", nullable = false)
    private String packageId;

    @Column(name = "level_id", nullable = false)
    private String levelId;

    /** Null = no limit set. */
    private Integer seats;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(nullable = false)
    private String status = ACTIVE;
}
