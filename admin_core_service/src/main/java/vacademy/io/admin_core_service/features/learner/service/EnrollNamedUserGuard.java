package vacademy.io.admin_core_service.features.learner.service;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.learner.dto.v2.LearnerPackageSessionEnrollmentItemDTO;
import vacademy.io.admin_core_service.features.learner.dto.v2.MultiPackageLearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerPackageSessionsEnrollDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The enrol routes that need no login ({@code POST /v1/learner/enroll} and
 * {@code POST /v2/learner/enroll}) enrol the account a request names by its id, when it names
 * one: {@code user.id} on both routes, and {@code userId} on v2 when the request carries no
 * user. No other field of the two requests picks the account. Who may name an account that way:
 * <ul>
 *   <li>the account itself, signed in (a bearer token sent to the open route, read as
 *       {@link OpenRouteGuard#signedInUser} reads it);</li>
 *   <li>one of our own services, with valid client credentials
 *       ({@link OpenRouteGuard#isInternalClient}). The service that sends the request answers for
 *       the id in it: the register flow of the sign-in service hands on the id of the account it
 *       found or created by what the person typed;</li>
 *   <li>staff of the institute the enrolment is for, or a platform super admin
 *       ({@link InstituteAccessValidator#isStaffOfInstitute},
 *       {@link InstituteAccessValidator#isPlatformSuperAdmin}).</li>
 * </ul>
 * The institute is the enrol link's when the link has one, as the enrol service decides it,
 * else the request's. An order with several lines needs staff of the institute of every line.
 * Of a link only the institute's id is read, as a single value; the link itself is left to the
 * enrol service, which reads it later in the same request. A request that names no account by its
 * id is not looked at.
 *
 * <p>{@code security.enrol-named-user.mode} (env SECURITY_ENROL_NAMED_USER_MODE): {@code off}
 * looks at nothing. {@code log} (default) lets every request through and writes
 * {@code ENROL_NAMED_USER_NOT_CALLER route=v1|v2 signed_in=true|false institute=... mode=log}
 * for a caller outside the rule. {@code enforce} writes the same line with {@code mode=enforce}
 * and answers that caller 403, before anything is stored. Any other value means log. The line
 * carries fixed words and one institute id: the enrol link's, or the request's own when there is
 * no such link or it has none. The id is written as {@code -} when it is empty, and as
 * {@code invalid} when it is not made of 1 to 64 letters, digits, {@code _} and {@code -}.
 *
 * <p>When the caller, the link or the staff rule cannot be read, the caller does not count as
 * outside the rule. {@code ENROL_NAMED_USER_LOOKUP_FAILED route=v1|v2 error=... mode=...} is
 * written, with the class name of the failure and nothing else of it: {@code log} lets the
 * request through, {@code enforce} answers 503 so the caller can try again. Client credentials
 * that cannot be checked count as none.
 */
@Slf4j
@Component
public class EnrollNamedUserGuard {

    static final String OFF = "off";
    static final String LOG = "log";
    static final String ENFORCE = "enforce";

    static final String REFUSAL =
            "Access denied: only the account itself or staff of the institute can enrol an account by its id";
    static final String NOT_CHECKED = "Your access could not be checked just now. Please try again.";

    private final OpenRouteGuard openRouteGuard;
    private final InstituteAccessValidator instituteAccessValidator;
    private final EnrollInviteRepository enrollInviteRepository;
    private final String mode;

    public EnrollNamedUserGuard(OpenRouteGuard openRouteGuard,
                                InstituteAccessValidator instituteAccessValidator,
                                EnrollInviteRepository enrollInviteRepository,
                                @Value("${security.enrol-named-user.mode:log}") String mode) {
        this.openRouteGuard = openRouteGuard;
        this.instituteAccessValidator = instituteAccessValidator;
        this.enrollInviteRepository = enrollInviteRepository;
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = OFF.equals(value) || ENFORCE.equals(value) ? value : LOG;
    }

    @PostConstruct
    void logSetting() {
        log.info("Enrolment of an account named by its id: security.enrol-named-user.mode={}.", mode);
    }

    /**
     * {@code POST /v1/learner/enroll}, before anything is stored. Not for a gateway's payment
     * confirmation: that completes the enrolment of the payment's own account, and the
     * request's user id picks nobody.
     *
     * @throws ForbiddenException (403) in enforce mode, for a caller outside the rule
     * @throws VacademyException  (503) in enforce mode, when the caller could not be checked
     */
    public void checkV1(LearnerEnrollRequestDTO request) {
        if (OFF.equals(mode) || request == null) {
            return;
        }
        UserDTO user = request.getUser();
        String namedUserId = user != null ? user.getId() : null;
        if (!StringUtils.hasText(namedUserId)) {
            return;
        }
        LearnerPackageSessionsEnrollDTO enrol = request.getLearnerPackageSessionEnroll();
        List<String> inviteIds = new ArrayList<>();
        inviteIds.add(enrol != null ? enrol.getEnrollInviteId() : null);
        check("v1", namedUserId, request.getInstituteId(), inviteIds);
    }

    /**
     * {@code POST /v2/learner/enroll}, before anything is stored. The enrol service reads
     * {@code userId} only when the request carries no user.
     *
     * @throws ForbiddenException (403) in enforce mode, for a caller outside the rule
     * @throws VacademyException  (503) in enforce mode, when the caller could not be checked
     */
    public void checkV2(MultiPackageLearnerEnrollRequestDTO request) {
        if (OFF.equals(mode) || request == null) {
            return;
        }
        UserDTO user = request.getUser();
        String namedUserId = user != null ? user.getId() : request.getUserId();
        if (!StringUtils.hasText(namedUserId)) {
            return;
        }
        List<String> inviteIds = new ArrayList<>();
        if (request.getLearnerPackageSessionEnrollments() != null) {
            for (LearnerPackageSessionEnrollmentItemDTO item : request.getLearnerPackageSessionEnrollments()) {
                inviteIds.add(item != null ? item.getEnrollInviteId() : null);
            }
        }
        if (inviteIds.isEmpty()) {
            inviteIds.add(null);
        }
        check("v2", namedUserId, request.getInstituteId(), inviteIds);
    }

    /**
     * @param inviteIds the enrol link of each line, null for a line without one; never empty
     */
    private void check(String route, String namedUserId, String requestInstituteId, List<String> inviteIds) {
        boolean signedIn;
        // The line names the first line's institute, or that of the line the caller is no staff of.
        String institute;
        try {
            CustomUserDetails caller = openRouteGuard.signedInUser();
            signedIn = caller != null;
            if (caller != null && (namedUserId.equals(caller.getUserId())
                    || instituteAccessValidator.isPlatformSuperAdmin(caller))) {
                return;
            }
            if (isInternalClient()) {
                return;
            }
            institute = instituteOf(inviteIds.get(0), requestInstituteId);
            if (caller != null) {
                boolean staffOfEveryLine = true;
                for (int line = 0; line < inviteIds.size() && staffOfEveryLine; line++) {
                    String ofLine = line == 0 ? institute : instituteOf(inviteIds.get(line), requestInstituteId);
                    if (!instituteAccessValidator.isStaffOfInstitute(caller, ofLine)) {
                        institute = ofLine;
                        staffOfEveryLine = false;
                    }
                }
                if (staffOfEveryLine) {
                    return;
                }
            }
        } catch (RuntimeException e) {
            log.warn("ENROL_NAMED_USER_LOOKUP_FAILED route={} error={} mode={}",
                    route, e.getClass().getSimpleName(), mode);
            if (ENFORCE.equals(mode)) {
                throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE, NOT_CHECKED);
            }
            return;
        }
        log.warn("ENROL_NAMED_USER_NOT_CALLER route={} signed_in={} institute={} mode={}",
                route, signedIn, logId(institute), mode);
        if (ENFORCE.equals(mode)) {
            throw new ForbiddenException(REFUSAL);
        }
    }

    /** A call of one of our own services; credentials that cannot be checked are none. */
    private boolean isInternalClient() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return false;
        }
        try {
            return openRouteGuard.isInternalClient(servletAttributes.getRequest());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The institute a line enrols into: its enrol link's when the link has one, else the request's. */
    private String instituteOf(String inviteId, String requestInstituteId) {
        if (StringUtils.hasText(inviteId)) {
            String ofInvite = enrollInviteRepository.findInstituteIdById(inviteId).orElse(null);
            if (StringUtils.hasText(ofInvite)) {
                return ofInvite;
            }
        }
        return requestInstituteId;
    }

    /** An id as the line writes it: letters, digits, {@code _} and {@code -}; {@code -} when there is none; else {@code invalid}. */
    private static String logId(String id) {
        if (id == null || id.isBlank()) {
            return "-";
        }
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
