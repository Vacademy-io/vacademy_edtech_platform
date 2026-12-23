package vacademy.io.admin_core_service.features.workflow.spel;

import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.name_split.NameParts;
import vacademy.io.admin_core_service.features.name_split.PersonNameService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * {@code #names} in workflow expressions: a person's first and last name, read the same way
 * eWay and the payment emails read them.
 *
 * <pre>
 *   #names.first(#ctx['user'])      "Mary Anne"
 *   #names.last(#ctx['user'])       "Smith"
 *   #names.first('Mary Smith')      "Mary"  (a plain full name is split at its first space)
 * </pre>
 *
 * A person may be a UserDTO or a map (contexts restored after a DELAY hold maps); the id is
 * read from userId / user_id / id and the name from fullName / full_name / name. When the
 * institute collects names separately, the person's stored Last Name is used, so a
 * multi-word first name stays whole. Never throws: an unreadable person gives "".
 */
public class WorkflowNameFunctions {

    private final PersonNameService personNameService;
    private final String instituteId;

    public WorkflowNameFunctions(PersonNameService personNameService, Map<String, Object> contextVars) {
        this(personNameService, contextVars, UnaryOperator.identity());
    }

    /** @param institute the institute to read names in, for the one the context names */
    WorkflowNameFunctions(PersonNameService personNameService, Map<String, Object> contextVars,
                          UnaryOperator<String> institute) {
        this.personNameService = personNameService;
        Object inst = contextVars == null ? null : contextVars.get("instituteId");
        this.instituteId = institute.apply(inst == null ? null : String.valueOf(inst));
    }

    public String first(Object person) {
        return parts(person).first();
    }

    public String last(Object person) {
        return parts(person).last();
    }

    /** "First Last" for the person (the stored full name, tidied). */
    public String full(Object person) {
        return parts(person).full();
    }

    NameParts parts(Object person) {
        try {
            if (person == null) {
                return new NameParts("", "");
            }
            if (person instanceof CharSequence text) {
                return NameParts.splitFullName(text.toString());
            }
            String id = null;
            String fullName = null;
            if (person instanceof UserDTO user) {
                id = user.getId();
                fullName = user.getFullName();
            } else if (person instanceof Map<?, ?> map) {
                // userId / user_id first: a row (an enrolment, a membership) has its own id
                // next to the learner's; a user map has only id.
                id = firstText(map, "userId", "user_id", "id");
                fullName = firstText(map, "fullName", "full_name", "name");
            }
            if (personNameService != null && StringUtils.hasText(id)) {
                return personNameService.resolve(id, instituteId, fullName);
            }
            return NameParts.splitFullName(fullName);
        } catch (Exception e) {
            return new NameParts("", "");
        }
    }

    private static String firstText(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            Object v = map.get(key);
            if (v != null && StringUtils.hasText(String.valueOf(v))) {
                return String.valueOf(v);
            }
        }
        return null;
    }
}
