package vacademy.io.admin_core_service.features.hr_attendance.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDate;
import java.time.LocalDateTime;

@AllArgsConstructor
@NoArgsConstructor
@Getter
@Setter
@Entity
@Table(name = "hr_holiday")
public class Holiday {

    @Id
    @UuidGenerator
    @Column(name = "id")
    private String id;

    @Column(name = "institute_id", nullable = false)
    private String instituteId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "date", nullable = false)
    private LocalDate date;

    @Column(name = "type", length = 20)
    private String type;

    @Column(name = "is_optional")
    private Boolean isOptional;

    @Column(name = "max_optional_allowed")
    private Integer maxOptionalAllowed;

    @Column(name = "year", nullable = false)
    private Integer year;

    /** EVERYONE, STUDENTS (no classes, staff work) or STAFF (staff off, classes run). */
    @Column(name = "applies_to", nullable = false, length = 20)
    private String appliesTo = "EVERYONE";

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", insertable = false)
    private LocalDateTime updatedAt;

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = java.time.LocalDateTime.now();
    }
}
