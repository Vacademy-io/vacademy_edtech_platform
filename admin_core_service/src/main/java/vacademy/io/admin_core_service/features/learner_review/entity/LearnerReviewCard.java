package vacademy.io.admin_core_service.features.learner_review.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One item in a learner's review queue. Only its owner ever reads it. */
@Entity
@Table(name = "learner_review_card")
@Getter
@Setter
@NoArgsConstructor
public class LearnerReviewCard {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "course_id")
    private String courseId;

    @Column(name = "package_session_id")
    private String packageSessionId;

    @Column(name = "chapter_id")
    private String chapterId;

    @Column(name = "chapter_name", length = 500)
    private String chapterName;

    @Column(name = "course_name", length = 500)
    private String courseName;

    @Column(name = "slide_id", nullable = false)
    private String slideId;

    @Column(name = "slide_title", length = 500)
    private String slideTitle;

    /** The question's id within its slide (a quiz question id, or a key the HTML slide chooses). */
    @Column(name = "source_key", nullable = false)
    private String sourceKey;

    /** MCQ | FLASHCARD. */
    @Column(nullable = false, length = 20)
    private String kind;

    /** The question or term (limited HTML, sanitised by the app when shown). */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String front;

    /** The answer, definition or explanation. */
    @Column(columnDefinition = "TEXT")
    private String back;

    /** MCQ options as a JSON array of strings. */
    @Column(name = "options_json", columnDefinition = "TEXT")
    private String optionsJson;

    @Column(name = "correct_index")
    private Integer correctIndex;

    @Column(name = "review_stage", nullable = false)
    private int reviewStage;

    @Column(name = "next_review_at")
    private Instant nextReviewAt;

    @Column(name = "last_reviewed_at")
    private Instant lastReviewedAt;

    @Column(name = "times_correct", nullable = false)
    private int timesCorrect;

    @Column(name = "times_wrong", nullable = false)
    private int timesWrong;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
