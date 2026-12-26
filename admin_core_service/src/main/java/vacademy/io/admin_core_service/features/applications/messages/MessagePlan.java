package vacademy.io.admin_core_service.features.applications.messages;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.util.StringUtils;

import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** How one process writes to families: the language, and how enquiries are invited to apply. */
@Entity
@Table(name = "admission_message_plan")
@Getter
@Setter
@NoArgsConstructor
public class MessagePlan {

    @Id
    @Column(name = "flow_id")
    private String flowId;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(nullable = false)
    private String language = "en";

    @Column(name = "time_zone", nullable = false)
    private String timeZone = "Asia/Kolkata";

    @Column(name = "invite_on", nullable = false)
    private boolean inviteOn;

    /** Enquiries made before this are invited only when staff asked for everybody. */
    @Column(name = "invite_on_since")
    private Date inviteOnSince;

    @Column(name = "invite_everybody", nullable = false)
    private boolean inviteEverybody;

    @Column(name = "invite_after_days", nullable = false)
    private int inviteAfterDays = 2;

    @Column(name = "invite_every_days", nullable = false)
    private int inviteEveryDays = 4;

    @Column(name = "invite_stop_stages")
    private String inviteStopStages;

    @Column(name = "invite_then_staff", nullable = false)
    private boolean inviteThenStaff = true;

    @Column(nullable = false)
    private int version;

    @Column(name = "updated_by_user_id")
    private String updatedByUserId;

    @Column(name = "updated_at", nullable = false)
    private Date updatedAt = new Date();

    public ZoneId zone() {
        try {
            return ZoneId.of(timeZone);
        } catch (Exception e) {
            return ZoneId.of("Asia/Kolkata");
        }
    }

    /** The stages staff chose. */
    public List<String> chosenStopStages() {
        return StringUtils.hasText(inviteStopStages) ? List.of(inviteStopStages.split(",")) : List.of();
    }

    public Set<String> stopStages() {
        Set<String> all = new LinkedHashSet<>(List.of("CONVERTED", "LOST"));
        all.addAll(chosenStopStages());
        return all;
    }
}
