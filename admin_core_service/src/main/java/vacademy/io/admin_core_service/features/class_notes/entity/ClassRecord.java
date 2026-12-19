package vacademy.io.admin_core_service.features.class_notes.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** What one batch did with one lecture in class: where it stopped and how far it got. */
@Entity
@Table(name = "class_record")
@Getter
@Setter
@NoArgsConstructor
public class ClassRecord {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "package_session_id", nullable = false)
    private String packageSessionId;

    @Column(name = "slide_id", nullable = false)
    private String slideId;

    @Column(name = "chapter_id")
    private String chapterId;

    @Column(name = "sub_org_id")
    private String subOrgId;

    /** Flat build-step index in the deck. */
    @Column(name = "position_index", nullable = false)
    private int positionIndex;

    /** Zero-based deck slide. */
    @Column(name = "position_slide", nullable = false)
    private int positionSlide;

    @Column(name = "total_slides")
    private Integer totalSlides;

    @Column(name = "max_slide_reached", nullable = false)
    private int maxSlideReached;

    @Column(name = "shared_with_learners", nullable = false)
    private boolean sharedWithLearners;

    @Column(name = "last_teacher_user_id")
    private String lastTeacherUserId;

    @Column(name = "last_taught_at")
    private Instant lastTaughtAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
