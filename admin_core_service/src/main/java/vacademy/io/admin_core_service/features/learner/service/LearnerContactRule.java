package vacademy.io.admin_core_service.features.learner.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.features.content_scope.dto.LearnerLoginGrantsDTO;
import vacademy.io.admin_core_service.features.content_scope.service.LearnerLoginGrants;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * A learner signs in with their e-mail, mobile number or username, so changing one of them takes the
 * same right as changing the login itself: an admin has it, and a role an admin allowed it in Display
 * Settings ({@link LearnerLoginGrants#EDIT}). {@link LearnerProfileEditGuard} asks after its own rules,
 * so this one only ever takes away.
 *
 * <p>{@code security.learner-contact.mode} (env SECURITY_LEARNER_CONTACT_MODE): {@code log} (default)
 * lets every change through and writes {@code LEARNER_CONTACT_WOULD_REFUSE} where it would have
 * refused; {@code enforce} refuses and writes the same line; {@code off} does neither.
 */
@Component
public class LearnerContactRule {

    static final String REFUSED = "Your role cannot change a learner's email, mobile number or username. "
            + "An admin can allow it in Settings, under Display Settings.";

    private static final Logger log = LoggerFactory.getLogger(LearnerContactRule.class);

    private final LearnerLoginGrants grants;
    private final RuleMode mode;

    public LearnerContactRule(LearnerLoginGrants grants,
                              @Value("${security.learner-contact.mode:log}") String mode) {
        this.grants = grants;
        this.mode = RuleMode.of(mode);
        log.info("security.learner-contact.mode={}", this.mode);
    }

    boolean isOff() {
        return mode == RuleMode.OFF;
    }

    /**
     * @param staffRoleIds for each institute the learner belongs to where the caller is staff, the ids
     *                     of the staff roles they hold there
     */
    void requireAllowed(String route, String callerId, String learnerId,
                        Map<String, ? extends Collection<String>> staffRoleIds) {
        boolean allowed;
        try {
            allowed = staffRoleIds.entrySet().stream().anyMatch(e -> allows(e.getKey(), e.getValue()));
        } catch (RuntimeException e) {
            log.warn("LEARNER_CONTACT_CHECK_FAILED route={} user={} error={}", route, callerId,
                    e.getClass().getSimpleName());
            if (mode == RuleMode.ENFORCE) {
                throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Could not check access to this profile, please try again");
            }
            return;
        }
        if (allowed) {
            return;
        }
        log.warn("LEARNER_CONTACT_WOULD_REFUSE route={} user={} institute={} person={} mode={}", route, callerId,
                staffRoleIds.keySet().stream().sorted().findFirst().orElse(null), learnerId, mode);
        if (mode == RuleMode.ENFORCE) {
            throw new VacademyException(HttpStatus.FORBIDDEN, REFUSED);
        }
    }

    /** A role with a card of its own follows that card, every other one the Teacher card. */
    private boolean allows(String instituteId, Collection<String> roleIds) {
        if (roleIds.isEmpty()) {
            return false;
        }
        LearnerLoginGrantsDTO saved = grants.of(instituteId);
        return roleIds.stream().anyMatch(id -> {
            List<String> own = saved.roles().get(id);
            return (own == null ? saved.teacher() : own).contains(LearnerLoginGrants.EDIT);
        });
    }
}
