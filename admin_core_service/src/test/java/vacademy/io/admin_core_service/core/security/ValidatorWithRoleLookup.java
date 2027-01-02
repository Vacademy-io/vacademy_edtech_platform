package vacademy.io.admin_core_service.core.security;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Test support: the real {@link InstituteAccessValidator}, where the test gives the two answers it
 * gets from elsewhere: the role names auth_service has for a person at an institute, and whether
 * the institute lets learners create courses. For a person it was not told about the role names
 * cannot be read. Both switches are off ({@link ValidatorSwitches}).
 */
public class ValidatorWithRoleLookup extends InstituteAccessValidator {

    private final Map<String, Set<String>> roleNames = new HashMap<>();
    private boolean learnersCreateCourses = true;

    public ValidatorWithRoleLookup() {
        ValidatorSwitches.off(this);
    }

    /** From now on auth_service has the roles this person holds in each institute. */
    public void knows(SignedInCaller person) {
        person.roles().forEach((institute, names) ->
                roleNames.put(institute + "::" + person.userId(), Set.copyOf(names)));
    }

    /** What the institutes let learners do; true until a test says otherwise. */
    public void learnersCreateCourses(boolean allowed) {
        learnersCreateCourses = allowed;
    }

    @Override
    protected Optional<Set<String>> activeRoleNamesAt(String instituteId, String userId) {
        return Optional.ofNullable(roleNames.get(instituteId + "::" + userId));
    }

    @Override
    protected boolean learnersMayCreateCourses(String instituteId) {
        return learnersCreateCourses;
    }
}
