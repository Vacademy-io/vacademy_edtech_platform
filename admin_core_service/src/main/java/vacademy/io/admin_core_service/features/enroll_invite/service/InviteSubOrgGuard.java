package vacademy.io.admin_core_service.features.enroll_invite.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

/**
 * The sub-organisation a request gives a new invite ({@code sub_org_id} in the body of
 * {@code POST /v1/enroll-invite}) is one of the invite's institute: the table
 * {@code institute_suborg} has a row for the two. A body without one is inside the rule. The
 * institute is the one the body names, which is the one the invite is stored with.
 *
 * <p>Only that route stores a sub-organisation from a request body. An update of an invite leaves
 * the one it has, and the sub-organisation features give their invites one in code.
 *
 * <p>{@code security.invite-sub-org.mode} (env SECURITY_INVITE_SUB_ORG_MODE), read at startup:
 * {@code log} (default) creates the invite and writes
 * {@code INVITE_SUB_ORG_OTHER_INSTITUTE route=create user=... institute=... invite=- mode=...};
 * {@code enforce} writes the same line and answers 403 before anything is stored; {@code off}
 * looks at nothing. Any other value means log. {@code institute} is the invite's, and
 * {@code invite} is {@code -} because a new invite has no id yet.
 *
 * <p>A body that names a sub-organisation costs one statement; any other body costs nothing. When
 * that statement fails nobody is refused: {@code INVITE_SUB_ORG_LOOKUP_FAILED route=... mode=...
 * error=...} is written with the class of the error and the invite is created. The route asks
 * before the transaction the invite is stored in begins, so a statement that fails here does not
 * end it.
 */
@Slf4j
@Component
public class InviteSubOrgGuard implements InitializingBean {

    public static final String PROPERTY = "security.invite-sub-org.mode";

    private static final String CREATE = "create";

    private final InstituteSubOrgRepository subOrganisations;
    private final RuleMode mode;

    public InviteSubOrgGuard(InstituteSubOrgRepository subOrganisations, @Value("${" + PROPERTY + ":log}") String mode) {
        this.subOrganisations = subOrganisations;
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("The sub-organisation a new invite is given is one of the invite's institute: {}={}.", PROPERTY, mode);
    }

    /**
     * Call with the body of a new invite before the service stores it.
     *
     * @throws ForbiddenException (403) in enforce mode, when the body names a sub-organisation that is
     *                            not one of the institute it names
     */
    public void checkCreate(CustomUserDetails user, EnrollInviteDTO body) {
        if (mode == RuleMode.OFF || body == null || !StringUtils.hasText(body.getSubOrgId())) {
            return;
        }
        boolean ofTheInstitute;
        try {
            ofTheInstitute = StringUtils.hasText(body.getInstituteId())
                    && subOrganisations.existsByInstituteIdAndSuborgId(body.getInstituteId(), body.getSubOrgId());
        } catch (RuntimeException e) {
            log.warn("INVITE_SUB_ORG_LOOKUP_FAILED route={} mode={} error={}", CREATE, mode, e.getClass().getSimpleName());
            return;
        }
        if (ofTheInstitute) {
            return;
        }
        log.warn("INVITE_SUB_ORG_OTHER_INSTITUTE route={} user={} institute={} invite={} mode={}", CREATE,
                InstituteStaffCheck.logId(user == null ? null : user.getUserId()),
                InstituteStaffCheck.logId(body.getInstituteId()), InstituteStaffCheck.logId(null), mode);
        if (mode == RuleMode.ENFORCE) {
            throw new ForbiddenException("Access denied: this sub-organisation is not one of the invite's institute");
        }
    }
}
