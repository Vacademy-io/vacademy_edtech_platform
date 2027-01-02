package vacademy.io.admin_core_service.features.institute_learner.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The learner list's invite filter with the caller's centres: the SQL it builds, and (when
 * {@code LIST_SQL_PG_URL} names a local database holding the admin_core schema) what that SQL
 * returns on real rows. The database part writes inside a transaction it rolls back.
 */
class InstituteStudentListCentreArmTest {

    private static final String CENTRE_ARM = "OR COALESCE(ssigm.sub_org_id, "
            + "(SELECT ei_c.sub_org_id FROM enroll_invite ei_c WHERE ei_c.id = up.enroll_invite_id), "
            + "up.sub_org_id) IN (:serverCentreIds)";

    private InstituteStudentRepositoryImpl repository;
    private final List<String> countSql = new ArrayList<>();
    private final Map<String, Object> countParams = new HashMap<>();

    @BeforeEach
    void setUp() {
        repository = new InstituteStudentRepositoryImpl();
        EntityManager entityManager = mock(EntityManager.class);
        Query count = mock(Query.class);
        when(count.setParameter(anyString(), org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
            countParams.put(call.getArgument(0), call.getArgument(1));
            return count;
        });
        when(count.getSingleResult()).thenReturn(0L);
        when(entityManager.createNativeQuery(anyString())).thenAnswer(call -> {
            countSql.add(call.getArgument(0));
            return count;
        });
        Query rows = mock(Query.class);
        when(rows.getResultList()).thenReturn(List.of());
        when(entityManager.createNativeQuery(anyString(), eq(Tuple.class))).thenReturn(rows);
        ReflectionTestUtils.setField(repository, "entityManager", entityManager);
    }

    private void list(List<String> institutes, List<String> batches, List<String> invites, List<String> inviteBatches,
            List<String> subOrgIds, List<String> centres) {
        repository.getAllStudentV2WithFilterAndCustomFieldFilters(List.of("ACTIVE"), null, institutes, null, batches,
                null, List.of("ACTIVE"), null, null, null, null, null, null, subOrgIds, null, null, null,
                invites, inviteBatches, centres, null, null, null, null, PageRequest.of(0, 50));
    }

    @Test
    void withTheCallersCentresTheInviteFilterAlsoTakesTheirCentresEnrolments() {
        list(List.of("inst"), List.of("b1"), List.of("inv"), List.of("b1"), null, List.of("c1"));

        assertThat(countSql.get(0)).contains(CENTRE_ARM);
        assertThat(countParams).containsEntry("serverCentreIds", List.of("c1"));
    }

    @Test
    void withoutCentresTheSqlIsWhatItWas() {
        list(List.of("inst"), List.of("b1"), List.of("inv"), List.of("b1"), null, null);

        assertThat(countSql.get(0)).doesNotContain("serverCentreIds").doesNotContain("ei_c");
        assertThat(countParams).doesNotContainKey("serverCentreIds");
    }

    @Test
    void withoutAnInviteFilterCentresAddNothing() {
        list(List.of("inst"), null, null, null, null, List.of("c1"));

        assertThat(countSql.get(0)).doesNotContain("serverCentreIds");
    }

    /**
     * The generated count query run on real rows. A centre's staff member limited to their
     * centre's invite in a batch: before, only learners on that invite; now also the learner the
     * centre enrolled on the head office's fee plan, and still not the head office's own learner
     * or another centre's.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "LIST_SQL_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
    void onRealRowsTheCentresStaffNowCountTheirHeadOfficeFeePlanLearner() {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(System.getenv("LIST_SQL_PG_URL"),
                System.getenv().getOrDefault("LIST_SQL_PG_USER", "postgres"),
                System.getenv().getOrDefault("LIST_SQL_PG_PASSWORD", ""), true);
        JdbcTemplate db = new JdbcTemplate(dataSource);
        NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(db);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        String run = UUID.randomUUID().toString().substring(0, 8);
        String inst = "inst-" + run, centreA = "ca-" + run, centreB = "cb-" + run, batch = "b-" + run;
        String inviteHo = "iho-" + run, inviteA = "ia-" + run;

        tx.executeWithoutResult(status -> {
            for (String institute : List.of(inst, centreA, centreB)) {
                db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", institute, institute);
            }
            String pkg = "pkg-" + run;
            db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', 'Course')", pkg);
            db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
            db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
            db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) "
                    + "VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE')", batch, pkg);
            db.update("INSERT INTO enroll_invite (id, name, institute_id, status, sub_org_id) VALUES (?, 'HO', ?, 'ACTIVE', NULL)", inviteHo, inst);
            db.update("INSERT INTO enroll_invite (id, name, institute_id, status, sub_org_id) VALUES (?, 'A', ?, 'ACTIVE', ?)", inviteA, inst, centreA);
            // learner -> (plan invite, plan centre, enrolment row centre)
            Object[][] learners = {
                    {"l-centre-invite-" + run, inviteA, centreA, centreA},
                    {"l-ho-fee-plan-" + run, inviteHo, centreA, centreA},
                    {"l-head-office-" + run, inviteHo, null, null},
                    {"l-centre-b-" + run, inviteHo, centreB, centreB},
            };
            for (Object[] l : learners) {
                String plan = "p-" + l[0];
                db.update("INSERT INTO student (id, user_id, username, full_name) VALUES (?, ?, ?, ?)", "s-" + l[0], l[0], l[0], l[0]);
                db.update("INSERT INTO user_plan (id, user_id, status, enroll_invite_id, sub_org_id) VALUES (?, ?, 'ACTIVE', ?, ?)",
                        plan, l[0], l[1], l[2]);
                db.update("INSERT INTO student_session_institute_group_mapping (id, user_id, package_session_id, institute_id, "
                        + "status, user_plan_id, sub_org_id) VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?)",
                        "m-" + l[0], l[0], batch, inst, plan, l[3]);
            }

            list(List.of(inst), List.of(batch), List.of(inviteA), List.of(batch), null, null);
            list(List.of(inst), List.of(batch), List.of(inviteA), List.of(batch), null, List.of(centreA));
            assertThat(count(named, 0, inst, batch)).isEqualTo(1L);
            assertThat(count(named, 1, inst, batch)).isEqualTo(2L);
            assertThat(new HashSet<>(learners(named, 1, inst, batch)))
                    .isEqualTo(Set.of("l-centre-invite-" + run, "l-ho-fee-plan-" + run));
            status.setRollbackOnly();
        });
    }

    private long count(NamedParameterJdbcTemplate named, int call, String inst, String batch) {
        return named.queryForObject(countSql.get(call), params(call), Long.class);
    }

    private List<String> learners(NamedParameterJdbcTemplate named, int call, String inst, String batch) {
        String sql = countSql.get(call).replace("SELECT COUNT(DISTINCT s.id)", "SELECT DISTINCT s.user_id");
        return named.queryForList(sql, params(call), String.class);
    }

    private Map<String, Object> params(int call) {
        // Each run of list() re-binds the same names; only the centres differ between the two runs.
        Map<String, Object> p = new HashMap<>(countParams);
        if (call == 0) {
            p.remove("serverCentreIds");
        }
        return p;
    }
}
