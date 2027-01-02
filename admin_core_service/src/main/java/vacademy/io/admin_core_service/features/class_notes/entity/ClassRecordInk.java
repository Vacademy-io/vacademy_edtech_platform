package vacademy.io.admin_core_service.features.class_notes.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** The pen strokes a class left on one deck slide. Written and read by the apps; opaque here. */
@Entity
@Table(name = "class_record_ink")
@Getter
@Setter
@NoArgsConstructor
public class ClassRecordInk {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "record_id", length = 36, nullable = false)
    private String recordId;

    /** Zero-based deck slide index. */
    @Column(name = "page_key", nullable = false)
    private int pageKey;

    @Column(name = "strokes_json", columnDefinition = "TEXT", nullable = false)
    private String strokesJson;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
