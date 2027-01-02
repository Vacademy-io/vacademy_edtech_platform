package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.Map;
import java.util.Set;

/**
 * Whether a caller is staff of an institute by the service's rule
 * ({@link AssessmentInstituteGuard#isStaffOf}), with a third answer: {@link Answer#UNKNOWN} when
 * the rule had to read the caller's roles or the institute's setting and that read failed. The
 * rule itself answers "not staff" then; here the two are told apart, so that a line can say which
 * of them it was.
 *
 * <p>The rule is asked as it is, through a lookup that passes every call on and remembers a failed
 * one. Nothing is read that the rule would not read itself: a caller holding learner roles only,
 * or staff roles only, is answered from the authorities.
 */
@Component
public class StaffOfInstitute {

    public enum Answer { YES, NO, UNKNOWN }

    private final AssessmentInstituteGuard rule;
    private final ThreadLocal<Boolean> readFailed = new ThreadLocal<>();

    public StaffOfInstitute(InstituteRoleLookup lookup) {
        // isStaffOf is the same in every mode and reads no records.
        this.rule = new AssessmentInstituteGuard("off", new Watched(lookup), null);
    }

    public Answer ask(CustomUserDetails user, String instituteId) {
        readFailed.remove();
        try {
            if (rule.isStaffOf(user, instituteId)) {
                return Answer.YES;
            }
            return Boolean.TRUE.equals(readFailed.get()) ? Answer.UNKNOWN : Answer.NO;
        } catch (RuntimeException e) {
            return Answer.UNKNOWN;
        } finally {
            readFailed.remove();
        }
    }

    /** Every public method of the lookup is passed on; a new one must be added here too. */
    final class Watched extends InstituteRoleLookup {

        private final InstituteRoleLookup lookup;

        Watched(InstituteRoleLookup lookup) {
            super(null);
            this.lookup = lookup;
        }

        /** The copy that reads through {@code reader} is watched in the same way. */
        @Override
        public InstituteRoleLookup through(Reader reader) {
            return new Watched(lookup.through(reader));
        }

        @Override
        public Set<String> activeRoles(String instituteId, String userId) {
            try {
                return lookup.activeRoles(instituteId, userId);
            } catch (RuntimeException e) {
                readFailed.set(Boolean.TRUE);
                throw e;
            }
        }

        @Override
        public Map<String, Set<String>> activeRolesByInstitute(String userId) {
            try {
                return lookup.activeRolesByInstitute(userId);
            } catch (RuntimeException e) {
                readFailed.set(Boolean.TRUE);
                throw e;
            }
        }

        @Override
        public boolean learnersMayCreateCourses(String instituteId) {
            try {
                return lookup.learnersMayCreateCourses(instituteId);
            } catch (RuntimeException e) {
                readFailed.set(Boolean.TRUE);
                throw e;
            }
        }
    }
}
