package vacademy.io.admin_core_service.features.class_notes.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One press of Teach: who taught, when, and which slides were covered. */
@Entity
@Table(name = "class_record_sitting")
@Getter
@Setter
@NoArgsConstructor
public class ClassRecordSitting {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "record_id", length = 36, nullable = false)
    private String recordId;

    @Column(name = "teacher_user_id", nullable = false)
    private String teacherUserId;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "from_slide", nullable = false)
    private int fromSlide;

    @Column(name = "to_slide", nullable = false)
    private int toSlide;
}
