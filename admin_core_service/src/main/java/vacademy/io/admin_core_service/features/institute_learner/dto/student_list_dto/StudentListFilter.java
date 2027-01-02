package vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class StudentListFilter {
    private String name;
    private List<String> statuses;
    private List<String> instituteIds;
    private List<String> packageSessionIds;
    private List<String> groupIds;
    private List<String> gender;
    private List<String> paymentStatuses;
    private List<String> customFields;
    private Map<String, String> sortColumns;
    private List<String> sources;
    private List<String> types;
    private List<String> typeIds;
    private List<String> destinationPackageSessionIds;
    private List<String> levelIds;
    private List<String> subOrgUserTypes;
    // Sub-org filter (from request body) — restricts to learners enrolled under these sub-orgs
    // (matched on ssigm.sub_org_id).
    private List<String> subOrgIds;
    /**
     * Set by the learner-list CSV export when the Password column is picked: attach each row's
     * login password. The normal list never carries it.
     */
    private Boolean includeCredentials;
    private Map<String, List<String>> customFieldFilters;
    // Operator-aware custom-field filters ([{field_id, operator, values}] —
    // CONTAINS / IS_EMPTY / NOT_EMPTY / BETWEEN / GTE / LTE; see
    // CustomFieldListFilterDTO). Coexists with the legacy values-IN map above;
    // both AND together when sent.
    private List<vacademy.io.admin_core_service.features.common.dto.CustomFieldListFilterDTO> customFieldTypedFilters;
    // Campaign (UTM) attribution filter — same shape on every list surface.
    // Pre-resolved into user ids and folded into cfTypedMatchedUserIds /
    // cfTypedExcludedUserIds below, so it rides the same custom-repo path.
    private vacademy.io.admin_core_service.features.utm_attribution.dto.UtmListFilterDTO utmFilters;
    /** TRIAL and/or PAID. Empty = no membership filter; a learner with no plan never matches. */
    private List<String> membershipTypes;
    private LocalDate startDate;
    private LocalDate endDate;

    // User-facing invite filter (from request body)
    private List<String> enrollInviteIds;

    // Audience filter — when set, restrict to learners who have an audience_response
    // in one of these audiences (and that response isn't OPTED_OUT).
    private List<String> audienceIds;

    // Learner city / region (state) filters, matched on student.city / student.region
    // ignoring case and surrounding spaces. Empty or absent = no filter. Like gender,
    // these are user-scoped and do not drop audience-only rows.
    private List<String> cities;
    private List<String> regions;

    // Journey status keys (JOURNEY_STATUS_SETTING). Learners with a current batch on one of these
    // statuses; pre-resolved into cfTypedMatchedUserIds. Ignored while the setting is off.
    private List<String> journeyStatuses;
    // Reasons from a status's reason list (status_reasons). With journey_statuses the same batch
    // must match both; alone, any batch given one of these reasons. Ignored while the setting is off.
    private List<String> journeyReasons;

    // Internal fields - auto-injected by server for faculty ENROLL_INVITE filtering
    @JsonIgnore
    private List<String> serverEnrollInviteIds;
    @JsonIgnore
    private List<String> enrollInvitePackageSessionIds;
    // Internal field - the centres (sub-orgs) behind the caller's ENROLL_INVITE access. In those
    // invites' batches a learner whose enrolment belongs to one of these centres is listed even
    // when enrolled through another invite (e.g. a head-office fee plan). Server-set only.
    @JsonIgnore
    private List<String> serverCentreIds;

    // Internal fields — the typed custom-field filters above, pre-resolved by
    // CustomFieldListFilterResolver into user-id sets before the repository call.
    @JsonIgnore
    private List<String> cfTypedMatchedUserIds;
    @JsonIgnore
    private List<String> cfTypedExcludedUserIds;

    // Internal fields — custom-field sort, extracted server-side from a
    // sortColumns entry keyed "cf:<custom_field_id>" (the students table sends
    // that key when sorting a custom-field column). Forces the heavy
    // custom-repo path, which orders by the learner's latest USER-scoped answer.
    @JsonIgnore
    private String sortCustomFieldId;
    @JsonIgnore
    private String sortCustomFieldDirection;
}