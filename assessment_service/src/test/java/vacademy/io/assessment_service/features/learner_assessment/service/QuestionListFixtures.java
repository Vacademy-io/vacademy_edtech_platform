package vacademy.io.assessment_service.features.learner_assessment.service;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.service.JwtService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** What the tests of the question list share: the one read of its rule, answered from memory, and signed tokens. */
final class QuestionListFixtures {

    private QuestionListFixtures() {
    }

    /**
     * Who has an attempt of which test, and the institutes a test belongs to. {@link #jdbc} answers
     * the statements of {@link QuestionsBeforeStart} from them and refuses every other one; what the
     * statements themselves find is tested in {@link LearnerReportRulesDbTest}.
     */
    static final class Stored {

        final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        /** The statements sent, in their order. */
        final List<String> reads = new ArrayList<>();
        /** Set to make the read fail. */
        RuntimeException fails;

        private final Map<String, Set<String>> startedBy = new HashMap<>();
        private final Map<String, Set<String>> institutesOf = new HashMap<>();

        Stored() {
            doAnswer(call -> {
                reads.add(call.getArgument(0));
                if (fails != null) {
                    throw fails;
                }
                return found(call.getArgument(0), call.getArgument(1));
            }).when(jdbc).queryForList(anyString(), any(SqlParameterSource.class), eq(String.class));
        }

        Stored attempt(String user, String test) {
            startedBy.computeIfAbsent(test, t -> new TreeSet<>()).add(user);
            return this;
        }

        Stored belongs(String test, String... institutes) {
            institutesOf.computeIfAbsent(test, t -> new TreeSet<>()).addAll(Arrays.asList(institutes));
            return this;
        }

        boolean belongsTo(String test, String institute) {
            return institutesOf.getOrDefault(test, Set.of()).contains(institute);
        }

        private List<String> found(String sql, SqlParameterSource given) {
            Set<String> found = new TreeSet<>();
            for (Object test : (Collection<?>) given.getValue("tests")) {
                if (startedBy.getOrDefault(test.toString(), Set.of()).contains(String.valueOf(given.getValue("user")))) {
                    found.add(test.toString());
                }
                if (QuestionsBeforeStart.STARTED_OR_STAFF_SQL.equals(sql)) {
                    for (Object institute : (Collection<?>) given.getValue("institutes")) {
                        if (belongsTo(test.toString(), institute.toString())) {
                            found.add(test.toString());
                        }
                    }
                } else if (!QuestionsBeforeStart.STARTED_SQL.equals(sql)) {
                    throw new IllegalStateException("a statement the rule does not send");
                }
            }
            return new ArrayList<>(found);
        }
    }

    /** A role at an institute, as the token carries it. */
    static UserRole at(String institute, String role) {
        Role named = new Role();
        named.setName(role);
        UserRole held = new UserRole();
        held.setInstituteId(institute);
        held.setRole(named);
        return held;
    }

    /** The Authorization header of an account with these roles, with the token the platform issues. */
    static String bearer(String userId, UserRole... roles) {
        User user = new User();
        user.setId(userId);
        user.setUsername(userId);
        user.setRootUser(true);
        return "Bearer " + new JwtService().generateToken(user, List.of(roles), List.of());
    }
}
