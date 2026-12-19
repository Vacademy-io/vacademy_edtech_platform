package vacademy.io.admin_core_service.features.applications.messages;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.util.Date;

/** One message of a process, in the institute's own words. */
@Entity
@Table(name = "admission_message")
@Getter
@Setter
@NoArgsConstructor
public class Message {

    public static final String ACTIVE = "ACTIVE";
    public static final String DELETED = "DELETED";

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "flow_id", nullable = false)
    private String flowId;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Moment moment;

    /** The step this is about; only for {@link Moment#STEP}. */
    @Column(name = "step_id")
    private String stepId;

    /** Days after the moment; days before the last day for {@link Moment#OFFER_EXPIRING}. Invitations follow the plan. */
    @Column(name = "after_days", nullable = false)
    private int afterDays;

    @Column(nullable = false)
    private int position;

    @Column(name = "is_on", nullable = false)
    private boolean on;

    /** What was already due before this is never sent. */
    @Column(name = "on_since")
    private Date onSince;

    @Column(name = "by_whatsapp", nullable = false)
    private boolean byWhatsapp;

    @Column(name = "by_email", nullable = false)
    private boolean byEmail;

    @Column(nullable = false)
    private String subject;

    @Column(nullable = false)
    private String body;

    @Column(name = "whatsapp_template")
    private String whatsappTemplate;

    @Column(name = "whatsapp_waiting")
    private String whatsappWaiting;

    @Column(nullable = false)
    private String status = ACTIVE;

    /** A chaser, held to one a day per family. News they are waiting for is not. */
    boolean isReminder() {
        return moment == Moment.INVITE || moment == Moment.OFFER_EXPIRING || (moment == Moment.STEP && afterDays > 0);
    }
}
