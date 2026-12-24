package vacademy.io.admin_core_service.features.slide.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import vacademy.io.admin_core_service.features.common.entity.RichTextData;
import vacademy.io.admin_core_service.features.slide.dto.AssignmentSlideDTO;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

@Entity
@Table(name = "assignment_slide")
@Getter
@Setter
public class AssignmentSlide {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    // Foreign Keys
    @OneToOne(cascade = CascadeType.ALL)
    @JoinColumn(name = "parent_rich_text_id", referencedColumnName = "id")
    private RichTextData parentRichText;

    @OneToOne(cascade = CascadeType.ALL)
    @JoinColumn(name = "text_id", referencedColumnName = "id")
    private RichTextData textData;

    @Column(name = "live_date")
    private Instant liveDate;

    @Column(name = "end_date")
    private Instant endDate;

    @Column(name = "re_attempt_count")
    private Integer reAttemptCount;

    @Column(name = "comma_separated_media_ids")
    private String commaSeparatedMediaIds;

    @Column(name = "total_marks")
    private Double totalMarks;

    @Column(name = "passing_marks")
    private Double passingMarks;

    /**
     * The teacher's criteria for the AI check of this assignment, as JSON
     * {@code {max_marks, criteria: [{name, description, max_marks}]}}; null lets the AI write its own.
     * Written only by {@code AssignmentSlideRepository#updateAiCriteriaJson} (and on insert, when a
     * slide is copied): a slide save never overwrites it.
     */
    @Column(name = "ai_criteria_json", columnDefinition = "TEXT", updatable = false)
    private String aiCriteriaJson;

    @OneToMany(mappedBy = "assignmentSlide", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<AssignmentSlideQuestion> assignmentSlideQuestions;

    // Timestamps
    @Column(name = "created_at", insertable = false, updatable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Timestamp updatedAt;

    public AssignmentSlide(AssignmentSlideDTO dto) {
        if (dto == null) return;

        this.id = dto.getId();
        if (dto.getParentRichText() != null) {
            this.parentRichText = new RichTextData(dto.getParentRichText());
        }
        if (dto.getTextData() != null) {
            this.textData = new RichTextData(dto.getTextData());
        }
        this.liveDate = dto.getLiveDate();
        this.endDate = dto.getEndDate();
        this.reAttemptCount = dto.getReAttemptCount();
        this.commaSeparatedMediaIds = dto.getCommaSeparatedMediaIds();
        this.totalMarks = dto.getTotalMarks();
        this.passingMarks = dto.getPassingMarks();
        if (dto.getQuestions() != null) {
            this.assignmentSlideQuestions = dto.getQuestions().stream()
                    .map(question -> new AssignmentSlideQuestion(question, this))
                    .collect(Collectors.toList());
        }
    }

    public AssignmentSlide() {
    }

}
