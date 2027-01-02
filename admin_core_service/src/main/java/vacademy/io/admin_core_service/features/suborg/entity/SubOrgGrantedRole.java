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

/** A parent-institute role the person first got by being added to a sub-org's team. */
@Entity
@Table(name = "sub_org_granted_role")
@Getter
@Setter
@NoArgsConstructor
public class SubOrgGrantedRole {

    @Id
    @UuidGenerator
    private String id;

    @Column(name = "user_id")
    private String userId;

    /** The parent institute the role belongs to. */
    @Column(name = "institute_id")
    private String instituteId;

    @Column(name = "sub_org_id")
    private String subOrgId;

    @Column(name = "role_name")
    private String roleName;

    @Column(name = "granted_at")
    private Timestamp grantedAt;
}
