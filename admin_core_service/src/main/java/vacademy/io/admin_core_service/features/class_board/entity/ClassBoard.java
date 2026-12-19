package vacademy.io.admin_core_service.features.class_board.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * One named board of a batch. Read through JPA; every write is a targeted statement in
 * {@code ClassBoardRepository}, so a rename can never write back a stale {@code version}.
 */
@Entity
@Table(name = "class_board")
@Getter
@Setter
@NoArgsConstructor
public class ClassBoard {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "package_session_id", nullable = false)
    private String packageSessionId;

    @Column(name = "sub_org_id")
    private String subOrgId;

    @Column(length = 200, nullable = false)
    private String name;

    /** ACTIVE or DELETED. */
    @Column(length = 20, nullable = false)
    private String status;

    @Column(name = "shared_with_learners", nullable = false)
    private boolean sharedWithLearners;

    /** Scene version: 0 for a new board, plus one on every scene save. */
    @Column(nullable = false)
    private int version;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
