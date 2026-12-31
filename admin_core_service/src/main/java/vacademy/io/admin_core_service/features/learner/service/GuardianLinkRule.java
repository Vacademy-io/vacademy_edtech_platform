package vacademy.io.admin_core_service.features.learner.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.features.content_scope.service.LearnerLoginGrants;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Set;
import java.util.function.Supplier;

/**
 * A guardian sees what the learner they are linked to sees, so linking the two takes the right to
 * change a learner's login: an admin has it, and a role an admin allowed it in Display Settings
 * ({@link LearnerLoginGrants#EDIT}). Asked by the guardian screens through
 * {@link LearnerProfileEditGuard#requireCanLinkGuardian}.
 *
 * <p>{@code security.guardian-link.mode} (env SECURITY_GUARDIAN_LINK_MODE), which follows
 * {@code security.learner-contact.mode} when it is not set: {@code log} (default) lets every change
 * through and writes {@code GUARDIAN_LINK_WOULD_REFUSE} where it would have refused; {@code enforce}
 * refuses and writes the same line; {@code off} does neither.
 */
@Component
public class GuardianLinkRule {

    static final String REFUSED = "Your role cannot link a guardian to a learner. "
            + "An admin can allow it in Settings, under Display Settings.";

    private static final Logger log = LoggerFactory.getLogger(GuardianLinkRule.class);

    private final LearnerLoginGrants grants;
    private final RuleMode mode;

    public GuardianLinkRule(LearnerLoginGrants grants,
                            @Value("${security.guardian-link.mode:${security.learner-contact.mode:log}}") String mode) {
        this.grants = grants;
        this.mode = RuleMode.of(mode);
        log.info("security.guardian-link.mode={}", this.mode);
    }

    boolean isOff() {
        return mode == RuleMode.OFF;
    }

    /**
     * @param staffRoleIds the ids of the staff roles the caller holds in the institute, or null for
     *                     an admin of it
     */
    void requireAllowed(String route, String callerId, String instituteId, Supplier<Set<String>> staffRoleIds) {
        boolean allowed;
        try {
            Set<String> roleIds = staffRoleIds.get();
            allowed = roleIds == null || grants.allows(instituteId, roleIds, LearnerLoginGrants.EDIT);
        } catch (RuntimeException e) {
            log.warn("GUARDIAN_LINK_CHECK_FAILED route={} user={} error={}", route, callerId,
                    e.getClass().getSimpleName());
            if (mode == RuleMode.ENFORCE) {
                throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Could not check whether you can link a guardian, please try again");
            }
            return;
        }
        if (allowed) {
            return;
        }
        log.warn("GUARDIAN_LINK_WOULD_REFUSE route={} user={} institute={} mode={}", route, callerId, instituteId, mode);
        if (mode == RuleMode.ENFORCE) {
            throw new VacademyException(HttpStatus.FORBIDDEN, REFUSED);
        }
    }
}
