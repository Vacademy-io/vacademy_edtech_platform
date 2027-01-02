package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * The open lead routes take new leads from web forms. Changing a lead that exists is for staff of
 * the institute the lead belongs to and for our own services (signed). Applied or only logged as
 * {@link OpenRouteGuard} says ({@code security.open-routes.mode}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpenLeadUpdateGuard {

    static final String ROUTE = "audience/lead/update-with-enquiry";

    private final OpenRouteGuard openRouteGuard;
    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;

    public void requireStaffOfLead(String audienceResponseId, HttpServletRequest request) {
        if (openRouteGuard.isInternalClient(request)) {
            return;
        }
        CustomUserDetails caller = openRouteGuard.signedInUser();
        if (caller == null) {
            openRouteGuard.refuseOrLog(ROUTE, "not_signed_in", null);
            return;
        }
        List<String> institutes = institutesOf(audienceResponseId);
        if (institutes.stream().noneMatch(institute -> validator.isStaffOfInstitute(caller, institute))) {
            openRouteGuard.refuseOrLog(ROUTE, institutes.isEmpty() ? "institute_unresolved" : "not_staff_of_institute",
                    institutes.isEmpty() ? null : institutes.get(0));
        }
    }

    /** Empty for a lead that is not on record and when the lookup fails. */
    private List<String> institutesOf(String audienceResponseId) {
        try {
            return records.ofAudienceResponse(audienceResponseId);
        } catch (RuntimeException e) {
            log.warn("OPEN_ROUTE_LOOKUP_FAILED route={} error={}", ROUTE, e.getClass().getSimpleName());
            return List.of();
        }
    }
}
