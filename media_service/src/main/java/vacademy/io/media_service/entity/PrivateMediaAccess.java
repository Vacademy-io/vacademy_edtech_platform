package vacademy.io.media_service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Who may read a private-bucket object whose key carries no institute id. One object can
 * have several rows (for example the same upload referenced by two records).
 */
@Entity
@Table(name = "private_media_access")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PrivateMediaAccess {

    public static final String AUDIENCE_STAFF = "STAFF";
    public static final String AUDIENCE_MEMBERS = "MEMBERS";

    @Id
    private String id;

    @Column(name = "object_key", nullable = false)
    private String objectKey;

    @Column(name = "institute_id")
    private String instituteId;

    @Column(name = "owner_user_id")
    private String ownerUserId;

    /** {@link #AUDIENCE_STAFF} or {@link #AUDIENCE_MEMBERS}. */
    @Column(name = "audience")
    private String audience;

    @Column(name = "source")
    private String source;
}
