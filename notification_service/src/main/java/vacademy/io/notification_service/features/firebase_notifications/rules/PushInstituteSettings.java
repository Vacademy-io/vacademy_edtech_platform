package vacademy.io.notification_service.features.firebase_notifications.rules;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.Instant;

@Entity
@Table(name = "push_institute_settings")
@Data
public class PushInstituteSettings {

    @Id
    @Column(name = "institute_id")
    private String instituteId;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "quiet_enabled", nullable = false)
    private boolean quietEnabled = true;

    /** HH:mm in {@link #timezone}. */
    @Column(name = "quiet_start", nullable = false, length = 5)
    private String quietStart = "21:00";

    @Column(name = "quiet_end", nullable = false, length = 5)
    private String quietEnd = "08:00";

    @Column(name = "timezone", nullable = false, length = 64)
    private String timezone = "Asia/Kolkata";

    /** JSON of use case name to on/off. A use case that is not in it follows its default. */
    @Column(name = "switches", nullable = false, columnDefinition = "TEXT")
    private String switches = "{}";

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
