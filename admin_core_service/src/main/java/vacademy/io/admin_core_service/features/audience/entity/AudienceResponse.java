package vacademy.io.admin_core_service.features.audience.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UuidGenerator;
import vacademy.io.admin_core_service.features.audience.dto.AudienceResponseDTO;

import java.sql.Timestamp;

/**
 * Entity representing a Lead/Response submission to an Audience Campaign
 * Captures leads from multiple sources (website forms, Google Ads, Facebook
 * Ads, etc.)
 *
 * <p>An update writes only the columns that changed, so two saves of different columns of
 * one row (or a save and a direct SQL update) never undo each other.
 */
@Entity
@org.hibernate.annotations.DynamicUpdate
@Table(name = "audience_response")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AudienceResponse {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, unique = true)
    private String id;

    @Column(name = "audience_id", nullable = true)
    private String audienceId;

    /**
     * The lead list this response was FIRST created in, set on the first migration and never
     * overwritten. NULL means the lead has never been moved, so {@link #audienceId} is still the
     * original.
     *
     * <p>Moving a lead rewrites campaign attribution — a list that acquired 500 leads reports 400
     * once some move out. Source-attribution reporting should read
     * {@code COALESCE(original_audience_id, audience_id)}. The full ordered chain of moves lives
     * in the timeline as LEAD_LIST_CHANGED events; this column is the part a query can join on.</p>
     */
    @Column(name = "original_audience_id")
    private String originalAudienceId;

    @Column(name = "user_id")
    private String userId; // Parent user ID (references auth_service.users)

    @Column(name = "student_user_id")
    private String studentUserId; // Child/Student user ID - explicitly stores which child this application is for

    @Column(name = "source_type", nullable = false, length = 50)
    private String sourceType; // WEBSITE, GOOGLE_ADS, FACEBOOK_ADS, LINKEDIN_ADS, etc.

    @Column(name = "source_id", length = 100)
    private String sourceId; // Landing page ID, Ad campaign ID, etc.

    @Column(name = "destination_package_session_id")
    private String destinationPackageSessionId;

    @Column(name = "enquiry_id")
    private String enquiryId;

    @Column(name = "parent_name")
    private String parentName;

    @Column(name = "parent_email")
    private String parentEmail;

    @Column(name = "parent_mobile", length = 20)
    private String parentMobile;

    /**
     * Date used for workflow day-difference filtering.
     * Can be offset from creation date based on audience
     * workflow_setting.offset_day
     */
    @Column(name = "workflow_activate_day_at")
    private Timestamp workflowActivateDayAt;

    @Column(name = "submitted_at", insertable = false, updatable = false)
    private Timestamp submittedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Timestamp createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private Timestamp updatedAt;

    @Column(name = "applicant_id")
    private String applicantId;

    /**
     * Staff member who entered this lead from the admin panel (single add or CSV
     * import) — Check Lead's "Enquired By". Null for every self-submitted lead.
     */
    @Column(name = "created_by_user_id")
    private String createdByUserId;

    @Column(name = "conversion_status", length = 50)
    private String conversionStatus;

    @Column(name = "overall_status", length = 50)
    private String overallStatus;

    /**
     * Soft-delete lifecycle — {@link vacademy.io.admin_core_service.features.audience.enums.AudienceStatusEnum}
     * as a bare String, matching how the other status columns on this row are stored.
     * NOT NULL DEFAULT 'ACTIVE' in the DB (V359), so existing rows and any insert path that
     * doesn't set it explicitly are ACTIVE.
     */
    @Column(name = "audience_status", length = 50, nullable = false)
    @Builder.Default
    private String audienceStatus = "ACTIVE";

    // ── Deduplication fields ──────────────────────────────────

    /** SHA-256 hash of normalized email+phone for dedup within campaign */
    @Column(name = "dedupe_key", length = 64)
    private String dedupeKey;

    /** True if this response is a known duplicate of another */
    @Column(name = "is_duplicate")
    @Builder.Default
    private Boolean isDuplicate = false;

    /** If duplicate, references the primary/original response ID */
    @Column(name = "primary_response_id")
    private String primaryResponseId;

    /**
     * When this lead last enquired again (newest later live duplicate), else null. Written only
     * by AudienceResponseRepository.refreshEnquiryDates, never by an entity save.
     */
    @Column(name = "last_enquiry_at", insertable = false, updatable = false)
    private Timestamp lastEnquiryAt;

    /**
     * When an admin last gave this lead to a counsellor: moved it from one counsellor to a
     * different one (V853) or, since V855, gave it its first counsellor. Else null. Lead lists
     * sort on GREATEST(submitted_at, this). Written only by
     * AudienceResponseRepository.markReassigned*, never by an entity save.
     */
    @Column(name = "last_reassigned_at", insertable = false, updatable = false)
    private Timestamp lastReassignedAt;

    /**
     * Which kind of stamp {@link #lastReassignedAt} is (V855): ASSIGNED = first counsellor,
     * REASSIGNED = moved to a different counsellor, null = no stamp or a pre-V855 one (those
     * were all reassignments). Written with lastReassignedAt, never by an entity save.
     */
    @Column(name = "last_assignment_kind", insertable = false, updatable = false)
    private String lastAssignmentKind;

    // ── TAT / Follow-up SLA reminder dedup state ──────────────
    // Linear stage machine: BEFORE_* -> OVERDUE -> FOLLOW_UP_DUE -> FOLLOW_UP_OVERDUE.
    // The scheduler only EMITS workflow triggers; these columns guarantee one emit per stage.

    /** Number of reminder stages emitted for this lead (monotonic). */
    @Column(name = "tat_reminder_count")
    @Builder.Default
    private Integer tatReminderCount = 0;

    /** Last stage emitted (e.g. BEFORE_30M, OVERDUE, FOLLOW_UP_DUE, FOLLOW_UP_OVERDUE). */
    @Column(name = "tat_reminder_stage", length = 40)
    private String tatReminderStage;

    /** Race guard: {leadId}_{counselorId}_{stage}; backed by a partial-unique index. */
    @Column(name = "tat_reminder_dedup_key", length = 255)
    private String tatReminderDedupKey;

    /** Counselor the last reminder was emitted for; a different current counselor resets the cycle. */
    @Column(name = "tat_reminder_assignee_id", length = 255)
    private String tatReminderAssigneeId;

    /** Scheduler-stamped TAT deadline (written when a reminder stage is claimed). */
    @Column(name = "tat_due_at")
    private Timestamp tatDueAt;

    /**
     * Admin-set TAT deadline for this lead. When non-null it replaces the computed deadline
     * everywhere (list badge, SLA filter, reports, scheduler). Null = automatic.
     */
    @Column(name = "tat_due_override_at")
    private Timestamp tatDueOverrideAt;

    @Column(name = "tat_due_override_by", length = 255)
    private String tatDueOverrideBy;

    @Column(name = "tat_due_override_set_at")
    private Timestamp tatDueOverrideSetAt;

    /** Current pipeline status (FK to lead_status.id). Replaces the JSON/enquiry_status approach. */
    @Column(name = "lead_status_id")
    private String leadStatusId;

    /** Snapshot of audience.defaultInitialScore at creation time. Null for leads created before this feature → treated as 0 in scoring. */
    @Column(name = "initial_score")
    private Integer initialScore;

    // ── Ad the lead came from (Meta Lead Ads, Google lead forms) ──
    // Written once when an ad-platform lead is created; null for every other source and
    // for leads created before these columns existed. Names are only set when the
    // platform returned them (Google never sends names).

    @Column(name = "ad_campaign_id", length = 100)
    private String adCampaignId;

    @Column(name = "ad_campaign_name", length = 255)
    private String adCampaignName;

    @Column(name = "ad_set_id", length = 100)
    private String adSetId;

    @Column(name = "ad_set_name", length = 255)
    private String adSetName;

    @Column(name = "ad_id", length = 100)
    private String adId;

    @Column(name = "ad_name", length = 255)
    private String adName;

    @Column(name = "ad_form_id", length = 100)
    private String adFormId;

    /**
     * Meta leadgen_id of the Instant Form submission that created this lead (V795). Set
     * only for META_LEAD_ADS leads, never overwritten. The Conversions API sender sends it
     * as user_data.lead_id so Meta can tie CRM stages back to the ad.
     */
    @Column(name = "platform_lead_id", length = 32)
    private String platformLeadId;

    /** The user this enquiry belonged to before a person merge moved it; cleared when the merge is undone. */
    @Column(name = "merged_from_user_id")
    private String mergedFromUserId;

    /**
     * Constructor from DTO
     */
    public AudienceResponse(AudienceResponseDTO dto) {
        this.id = dto.getId();
        this.audienceId = dto.getAudienceId();
        this.userId = dto.getUserId();
        this.sourceType = dto.getSourceType();
        this.sourceId = dto.getSourceId();
    }
}
