package vacademy.io.admin_core_service.core.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The children of a guardian, as {@code GET /parent-link/v1/children} lists them for staff. A
 * guardian's children need not all belong to one institute, so the answer holds the children known
 * in the institute the caller works in (the one the {@code clientId} header names). Known means
 * what {@link RecordInstituteResolver#ofPerson} means: an enrolment row of any status, a form
 * response of their own or about them, or, for someone with neither, a lead profile.
 *
 * <p>A platform super admin gets every child. When none of the children is known in the caller's
 * institute nothing is left out here: whether such a caller is answered at all stays with the
 * check the route makes before. When at least one is known there, the others are left out, a
 * child on record nowhere included. The children are looked up with one statement
 * ({@link RecordInstituteResolver#ofPeople}); one child alone is not looked up, because the answer
 * could only be that child or what the route's own check decides.
 *
 * <p>{@code security.guardian-children.mode} (env SECURITY_GUARDIAN_CHILDREN_MODE), read at
 * startup: {@code log} (default) answers with every child and writes
 * {@code GUARDIAN_CHILDREN_WOULD_NARROW user=... institute=... left=... nowhere=... of=... mode=...}
 * when some would be left out, where {@code left} is how many of the {@code of} children are left
 * out and {@code nowhere} is how many of those are on record in no institute at all;
 * {@code enforce} writes the same line and leaves them out; {@code off} looks nobody up. Any other
 * value means log.
 *
 * <p>A lookup that fails leaves nobody out in any mode:
 * {@code GUARDIAN_CHILDREN_LOOKUP_FAILED user=... institute=... of=... mode=... error=...} is
 * written with the class of the error.
 */
@Component
public class GuardianChildrenGuard implements InitializingBean {

    public static final String PROPERTY = "security.guardian-children.mode";

    private static final Logger log = LoggerFactory.getLogger(GuardianChildrenGuard.class);

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final RuleMode mode;

    public GuardianChildrenGuard(InstituteAccessValidator validator, RecordInstituteResolver records,
                                 @Value("${" + PROPERTY + ":log}") String mode) {
        this.validator = validator;
        this.records = records;
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("A guardian's children are listed for the institute the caller works in: {}={}.", PROPERTY, mode);
    }

    /** True when the children outside the rule are left out of the answer. */
    public boolean enforces() {
        return mode == RuleMode.ENFORCE;
    }

    /**
     * Call after the route's own checks, with the children it is about to answer with.
     *
     * @return the children to answer with: in enforce mode those known in the caller's institute
     *         when there is at least one, in every other case {@code children} itself
     */
    public List<UserDTO> within(CustomUserDetails user, List<UserDTO> children) {
        if (mode == RuleMode.OFF || children == null || children.size() < 2 || validator.isPlatformSuperAdmin(user)) {
            return children;
        }
        String own = validator.clientInstituteId();
        if (!StringUtils.hasText(own)) {
            return children;
        }
        String caller = user == null ? null : InstituteAccessValidator.logId(user.getUserId());
        String institute = InstituteAccessValidator.logId(own);
        List<UserDTO> knownHere = new ArrayList<>();
        int nowhere = 0;
        try {
            List<String> ids = new ArrayList<>();
            for (UserDTO child : children) {
                if (child != null) {
                    ids.add(child.getId());
                }
            }
            Map<String, Set<String>> knownIn = records.ofPeople(ids);
            for (UserDTO child : children) {
                Set<String> institutes = child == null ? null : knownIn.get(child.getId());
                if (institutes != null && institutes.contains(own)) {
                    knownHere.add(child);
                } else if (institutes == null || institutes.isEmpty()) {
                    nowhere++;
                }
            }
        } catch (RuntimeException e) {
            log.warn("GUARDIAN_CHILDREN_LOOKUP_FAILED user={} institute={} of={} mode={} error={}", caller,
                    institute, children.size(), mode, e.getClass().getSimpleName());
            return children;
        }
        if (knownHere.isEmpty() || knownHere.size() == children.size()) {
            return children;
        }
        log.info("GUARDIAN_CHILDREN_WOULD_NARROW user={} institute={} left={} nowhere={} of={} mode={}", caller,
                institute, children.size() - knownHere.size(), nowhere, children.size(), mode);
        return mode == RuleMode.ENFORCE ? knownHere : children;
    }
}
