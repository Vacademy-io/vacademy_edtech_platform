package vacademy.io.admin_core_service.features.free_preview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One lesson of a course that visitors may open before enrolling. */
@Entity
@Table(name = "course_free_preview")
@Getter
@Setter
@NoArgsConstructor
public class CourseFreePreview {

    @Id
    @Column(length = 36, nullable = false)
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "package_id", nullable = false)
    private String packageId;

    @Column(name = "slide_id", nullable = false)
    private String slideId;

    /** Minutes of a video, pages of a PDF. Null: the whole lesson. */
    @Column(name = "limit_value")
    private Integer limitValue;

    @Column(name = "preview_file_id")
    private String previewFileId;

    @Column(name = "preview_source_file_id")
    private String previewSourceFileId;

    @Column(name = "preview_pages")
    private Integer previewPages;

    @Column(name = "created_by")
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
