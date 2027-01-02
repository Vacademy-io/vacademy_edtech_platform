package vacademy.io.admin_core_service.features.audience.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * DTO for a lead submitted from the public course catalogue / course-details
 * "Get Started" form. Unlike {@link SubmitLeadRequestDTO} the caller does not
 * know an audienceId — it only knows the institute. The service resolves (or
 * lazily creates) a per-institute "Course Catalogue Leads" audience and then
 * delegates to the normal v2 lead-submit pipeline so the lead shows up in
 * Audience Manager → Recent Leads and triggers any configured lead workflows.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CatalogueLeadRequestDTO {

    private String instituteId;

    /**
     * Optional destination campaign. When set (and it is an ACTIVE audience of
     * this institute) the lead lands in THAT campaign instead of the
     * auto-provisioned "Course Catalogue Leads" list — this is what lets a
     * website's contact form, newsletter box and event registrations each feed
     * their own audience list. Invalid/foreign ids fall back to the auto list
     * rather than failing: a mis-configured page must never lose a lead.
     */
    private String audienceId;

    /**
     * Optional capture-channel tag written to audience_response.source_type
     * (e.g. "WEBSITE_FORM", "NEWSLETTER", "POPUP_FORM"). Defaults to
     * COURSE_CATALOGUE for backward compatibility.
     */
    private String sourceType;

    private String fullName;

    private String email;

    private String mobileNumber;

    /** Course package_session id (or any context id) the lead came from. Optional. */
    private String sourceId;

    /** Extra form fields keyed by field name/key (e.g. "city", "level"). Optional. */
    private Map<String, String> customFieldValues;

    /**
     * Extra keys for the lead's "Lead submitted" timeline event (e.g. the Site Assistant's
     * lead_kind, reason and chat summary), so the counsellor sees why the lead came in.
     * Server-side only: never read from a request body.
     */
    @JsonIgnore
    private Map<String, Object> journeyMetadata;
}
