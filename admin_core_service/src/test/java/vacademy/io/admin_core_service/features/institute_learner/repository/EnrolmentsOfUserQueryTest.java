package vacademy.io.admin_core_service.features.institute_learner.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.institute_learner.dto.batch_enrollment.UserEnrolmentDto;

import java.beans.Introspector;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SQL contract of the query behind the internal enrolments-of-user lookup. These tests boot no
 * database, so the query is pinned as text.
 */
class EnrolmentsOfUserQueryTest {

    private static Method method() {
        List<Method> found = Arrays.stream(StudentSessionInstituteGroupMappingRepository.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("findEnrolmentsOfUser")).toList();
        assertThat(found).as("findEnrolmentsOfUser declared exactly once").hasSize(1);
        return found.get(0);
    }

    private static String sql() {
        Query query = method().getAnnotation(Query.class);
        assertThat(query.nativeQuery()).isTrue();
        return query.value().replaceAll("\\s+", " ").trim();
    }

    @Test
    @DisplayName("one statement on the enrolment table: learner, batches and institute, ordered by batch and status")
    void theWholeQuery() {
        assertThat(sql()).isEqualTo("SELECT ssigm.package_session_id AS packageSessionId, ssigm.status AS status"
                + " FROM student_session_institute_group_mapping ssigm"
                + " WHERE ssigm.user_id = :userId"
                + " AND ssigm.package_session_id IN (:psIds)"
                + " AND ssigm.institute_id = :instituteId"
                + " ORDER BY ssigm.package_session_id, ssigm.status");
    }

    @Test
    @DisplayName("every named parameter in the SQL has a @Param and every @Param is used")
    void parametersMatch() {
        Matcher matcher = Pattern.compile(":([A-Za-z]+)").matcher(sql().replaceAll("'[^']*'", "''"));
        Set<String> inSql = new HashSet<>();
        while (matcher.find()) {
            inSql.add(matcher.group(1));
        }
        Set<String> declared = Arrays.stream(method().getParameters())
                .map(Parameter::getDeclaredAnnotations)
                .flatMap(Arrays::stream)
                .filter(Param.class::isInstance)
                .map(a -> ((Param) a).value())
                .collect(Collectors.toSet());

        assertThat(inSql).isEqualTo(declared).containsExactlyInAnyOrder("userId", "psIds", "instituteId");
    }

    @Test
    @DisplayName("the parameters are the learner, the batches and the institute, in that order")
    void parameterOrder() {
        List<String> names = Arrays.stream(method().getParameters())
                .map(p -> p.getAnnotation(Param.class).value()).toList();

        assertThat(names).containsExactly("userId", "psIds", "instituteId");
        assertThat(method().getParameterTypes()).containsExactly(String.class, List.class, String.class);
    }

    @Test
    @DisplayName("every property of the projection has a column of that name in the SELECT list")
    void projectionNames() {
        Set<String> properties = Arrays.stream(UserEnrolmentDto.class.getMethods())
                .filter(m -> m.getName().startsWith("get") && m.getParameterCount() == 0)
                .map(m -> Introspector.decapitalize(m.getName().substring(3)))
                .collect(Collectors.toSet());
        String selectList = sql().substring("SELECT ".length(), sql().indexOf(" FROM "));
        Set<String> aliases = Arrays.stream(selectList.split(","))
                .map(column -> column.substring(column.indexOf(" AS ") + 4).trim())
                .collect(Collectors.toSet());

        assertThat(properties).containsExactlyInAnyOrder("packageSessionId", "status");
        assertThat(aliases).isEqualTo(properties);
    }

    @Test
    @DisplayName("the answer is a list of the projection")
    void returnType() {
        ParameterizedType type = (ParameterizedType) method().getGenericReturnType();

        assertThat(type.getRawType()).isEqualTo(List.class);
        assertThat(type.getActualTypeArguments()).containsExactly(UserEnrolmentDto.class);
    }

    @Test
    @DisplayName("every status is answered: the status is read and ordered by, never filtered on")
    void noStatusFilter() {
        String sql = sql();
        String where = sql.substring(sql.indexOf(" WHERE "), sql.indexOf(" ORDER BY "));

        assertThat(sql).contains("ssigm.status AS status");
        assertThat(where).doesNotContain("status");
        assertThat(sql).doesNotContain("DISTINCT", " JOIN ", "LIMIT");
    }
}
