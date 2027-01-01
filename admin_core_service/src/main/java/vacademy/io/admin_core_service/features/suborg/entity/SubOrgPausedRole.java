package vacademy.io.admin_core_service.features.suborg.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.sql.Timestamp;

/** A parent-institute role paused because the holder's last sub-org access ended. */
@Entity
@Table(name = "sub_org_paused_role")
@Getter
@Setter
@NoArgsConstructor
public class SubOrgPausedRole {

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "user_id")
    private String userId;

    /** The parent institute the role belongs to. */
    @Column(name = "institute_id")
    private String instituteId;

    /** The sub-org whose access ended last. */
    @Column(name = "sub_org_id")
    private String subOrgId;

    @Column(name = "role_name")
    private String roleName;

    @Column(name = "reason")
    private String reason;

    @Column(name = "paused_at")
    private Timestamp pausedAt;

    /** Null while the role is still paused. */
    @Column(name = "restored_at")
    private Timestamp restoredAt;
}
