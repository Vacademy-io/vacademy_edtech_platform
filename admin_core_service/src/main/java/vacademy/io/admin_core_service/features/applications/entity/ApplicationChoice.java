package vacademy.io.admin_core_service.features.applications.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDate;
import java.util.Date;

/** One course and level on an application. */
@Entity
@Table(name = "admission_application_choice")
@Getter
@Setter
@NoArgsConstructor
public class ApplicationChoice {

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "application_id", nullable = false)
    private String applicationId;

    @Column(name = "programme_id", nullable = false)
    private String programmeId;

    @Column(nullable = false)
    private int preference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Decision decision = Decision.PENDING;

    /** The last day an offer can be accepted; null = no limit. */
    @Column(name = "offer_expires_on")
    private LocalDate offerExpiresOn;

    @Column(name = "decided_by_user_id")
    private String decidedByUserId;

    @Column(name = "decided_at")
    private Date decidedAt;

    @Column(name = "responded_at")
    private Date respondedAt;

    /** The batch they were enrolled in. */
    @Column(name = "package_session_id")
    private String packageSessionId;

    public ApplicationChoice(String applicationId, String programmeId, int preference) {
        this.applicationId = applicationId;
        this.programmeId = programmeId;
        this.preference = preference;
    }

    public boolean isOpenOffer(LocalDate today) {
        return decision == Decision.OFFERED && (offerExpiresOn == null || !offerExpiresOn.isBefore(today));
    }
}
