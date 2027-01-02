package vacademy.io.admin_core_service.features.fee_control.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * A period lock of an institute: fee payments dated on or before {@code lockedThrough} are
 * closed to change while the lock is in force ({@code releasedAt} is null). Rows are never
 * edited apart from being released, so the table is also the history.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "fee_period_lock")
public class FeePeriodLock {

    @Id
    @UuidGenerator
    @Column(name = "id")
    private String id;

    @Column(name = "institute_id", nullable = false, updatable = false)
    private String instituteId;

    @Column(name = "locked_through", nullable = false, updatable = false)
    private LocalDate lockedThrough;

    @Column(name = "note")
    private String note;

    @Column(name = "locked_by_user_id", updatable = false)
    private String lockedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "released_at")
    private LocalDateTime releasedAt;

    @Column(name = "released_by_user_id")
    private String releasedByUserId;
}
