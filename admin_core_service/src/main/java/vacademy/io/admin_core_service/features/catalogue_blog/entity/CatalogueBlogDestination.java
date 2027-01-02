package vacademy.io.admin_core_service.features.catalogue_blog.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;
import vacademy.io.admin_core_service.core.crypto.EncryptedStringConverter;

import java.sql.Timestamp;

/**
 * An external website that shows the institute's blog posts: it reads the
 * destination's feed when it builds and is rebuilt through its deploy hook when
 * a post changes. See V856__Catalogue_blog_destinations.sql.
 *
 * DynamicUpdate: an admin edit writes only the fields it changed, so it never
 * puts back a pending_since or last result the sync job has moved meanwhile.
 */
@Entity
@DynamicUpdate
@Table(name = "catalogue_blog_destination")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CatalogueBlogDestination {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, unique = true)
    private String id;

    @Column(name = "institute_id", nullable = false, length = 36)
    private String instituteId;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    /** Where the site shows posts, e.g. https://telleo.ai/blog. A post lives at blog_url/slug. */
    @Column(name = "blog_url", nullable = false, columnDefinition = "TEXT")
    private String blogUrl;

    /** The site's deploy hook. Null = feed only, nothing is called. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "hook_url", columnDefinition = "TEXT")
    private String hookUrl;

    /** Optional; when set every hook call is signed with it (X-Vacademy-Signature). */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "hook_secret", columnDefinition = "TEXT")
    private String hookSecret;

    /** JSON array of categories; empty or null = every published post. */
    @Column(name = "categories", columnDefinition = "TEXT")
    private String categories;

    /** ACTIVE | PAUSED. A paused destination keeps its feed but is never rebuilt. */
    @Column(name = "status", nullable = false, length = 32)
    @Builder.Default
    private String status = "ACTIVE";

    /** First unsynced post change; the sync job rebuilds the site a minute after it. */
    @Column(name = "pending_since")
    private Timestamp pendingSince;

    /** When the site was last asked to rebuild (successfully or not). */
    @Column(name = "last_synced_at")
    private Timestamp lastSyncedAt;

    @Column(name = "last_triggered_at")
    private Timestamp lastTriggeredAt;

    /** OK | FAILED | BLOCKED. */
    @Column(name = "last_result", length = 32)
    private String lastResult;

    @Column(name = "last_http_status")
    private Integer lastHttpStatus;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "consecutive_failures", nullable = false)
    @Builder.Default
    private Integer consecutiveFailures = 0;

    @Column(name = "created_by", length = 36)
    private String createdBy;

    @Column(name = "updated_by", length = 36)
    private String updatedBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Timestamp updatedAt;
}
