package vacademy.io.admin_core_service.features.inbox_lead.repository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.AccountNumber;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.LeadRow;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.PhoneQuery;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The SQL of {@link InboxLeadDao} on a real Postgres. Runs only when INBOX_LEAD_PG_URL names a
 * scratch database on this machine holding the lead tables; it empties them.
 */
@EnabledIfEnvironmentVariable(named = "INBOX_LEAD_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
class InboxLeadDaoPostgresTest {

    private JdbcTemplate jdbc;
    private InboxLeadDao dao;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("INBOX_LEAD_PG_URL"), "postgres", ""));
        dao = new InboxLeadDao(new NamedParameterJdbcTemplate(jdbc));
        jdbc.execute("SET session_replication_role = replica");
        jdbc.execute("TRUNCATE audience_response, audience, user_lead_profile, lead_status, linked_users, "
                + "lead_followup, timeline_event CASCADE");
        list("A", "inst");
        list("B", "inst");
        list("X", "other");
        // riya: number on the enquiry, marked hot, has a counsellor. In list A.
        lead("r1", "A", "riya", "+91 98765-43210", "Riya Jain", "2026-04-01");
        profile("riya", "inst", "HOT", "c1");
        // riya again in list B, newer.
        lead("r2", "B", "riya", "9876543210", "Riya Jain", "2026-05-01");
        // mohan: number only on the account, not marked, nobody has him.
        lead("m1", "A", "mohan", null, "Mohan 50%", "2026-06-01");
        // Not to be found: another institute, deleted, repeat entry.
        lead("x1", "X", "riya", "9876543210", "Riya Jain", "2026-07-01");
        lead("d1", "A", "gone", "9000000009", "Gone", "2026-07-01");
        jdbc.update("UPDATE audience_response SET audience_status = 'INACTIVE' WHERE id = 'd1'");
        lead("p1", "A", "twice", "9876543210", "Twice", "2026-07-01");
        jdbc.update("UPDATE audience_response SET is_duplicate = TRUE WHERE id = 'p1'");
    }

    private void list(String id, String institute) {
        jdbc.update("INSERT INTO audience (id, institute_id, campaign_name) VALUES (?, ?, ?)", id, institute, "List " + id);
    }

    private void lead(String id, String list, String user, String mobile, String name, String day) {
        jdbc.update("INSERT INTO audience_response (id, audience_id, user_id, parent_mobile, parent_name, source_type, "
                + "submitted_at) VALUES (?, ?, ?, ?, ?, 'WEBSITE', CAST(? AS timestamp))", id, list, user, mobile, name, day);
    }

    private void profile(String user, String institute, String tier, String counsellor) {
        jdbc.update("INSERT INTO user_lead_profile (id, user_id, institute_id, lead_tier, assigned_counselor_id, "
                + "assigned_counselor_name) VALUES (?, ?, ?, ?, ?, 'Asha')", user + institute, user, institute, tier, counsellor);
    }

    @Test
    void findsByEnquiryAndByAccountNumberInThisInstituteOnly() {
        List<LeadRow> rows = dao.findByNumbers("inst", List.of("9876543210", "9111111111", "9000000009"),
                List.of(new AccountNumber("9111111111", "mohan"), new AccountNumber("9876543210", "riya")));

        assertEquals(List.of("r2", "r1", "m1"), rows.stream().map(LeadRow::responseId).toList());
        assertTrue(rows.get(0).direct());
        assertEquals("HOT", rows.get(1).leadTier());
        assertEquals("Asha", rows.get(1).profileCounsellorName());
        assertEquals("9111111111", rows.get(2).last10());
        assertNull(rows.get(2).leadTier());
        assertNull(rows.get(2).profileCounsellorId());
    }

    @Test
    void worksWithNoAccounts() {
        assertEquals(2, dao.findByNumbers("inst", List.of("9876543210"), List.of()).size());
    }

    @Test
    void nextFollowUpIsTheEarliestOpenOne() {
        followUp("f1", "r1", "2026-12-30", false);
        followUp("f2", "r1", "2026-12-28", false);
        followUp("f3", "r1", "2026-12-01", true);
        assertEquals("2026-12-28", dao.nextFollowUps(List.of("r1", "r2")).get("r1").toString().substring(0, 10));
        assertEquals(1, dao.nextFollowUps(List.of("r1", "r2")).size());
    }

    private void followUp(String id, String lead, String day, boolean closed) {
        jdbc.update("INSERT INTO lead_followup (id, audience_response_id, institute_id, schedule_time, is_closed) "
                + "VALUES (?, ?, 'inst', CAST(? AS timestamp), ?)", id, lead, day, closed);
    }

    @Test
    void lastNoteStaysInItsInstitute() {
        note("n1", "inst", "first", "2026-05-01");
        note("n2", "inst", "second", "2026-05-02");
        note("n3", "other", "not ours", "2026-05-03");
        note("n4", null, "unknown institute", "2026-05-04");
        assertEquals("second", dao.lastNotes("inst", List.of("riya", "mohan")).get("riya").text());
    }

    private void note(String id, String institute, String text, String day) {
        jdbc.update("INSERT INTO timeline_event (id, type, type_id, action_type, actor_type, title, description, "
                + "student_user_id, institute_id, created_at) VALUES (?, 'STUDENT', 'riya', 'NOTE', 'ADMIN', 'Note', ?, "
                + "'riya', ?, CAST(? AS timestamp))", id, text, institute, day);
    }

    private Set<String> users(List<String> tiers, boolean notMarked, boolean any, List<String> lists,
                              List<String> counsellors, boolean unassigned, String name, List<String> nameIds,
                              List<String> owners, boolean seesUnassigned, List<String> seesLists) {
        return dao.findPhones(new PhoneQuery("inst", tiers, notMarked, any, lists, null, counsellors, unassigned,
                        name, nameIds, owners, seesUnassigned, seesLists, 100)).stream()
                .map(InboxLeadDao.PhoneRow::userId).collect(Collectors.toSet());
    }

    @Test
    void filtersNarrowEachOther() {
        assertEquals(Set.of("riya", "mohan"), users(null, false, false, null, null, false, null, null, null, true, null));
        assertEquals(Set.of("riya"), users(List.of("HOT"), false, false, null, null, false, null, null, null, true, null));
        assertEquals(Set.of("mohan"), users(null, true, false, null, null, false, null, null, null, true, null));
        assertEquals(Set.of("riya", "mohan"), users(List.of("HOT"), true, false, null, null, false, null, null, null, true, null));
        assertEquals(Set.of("riya"), users(null, false, true, null, null, false, null, null, null, true, null));
        assertEquals(Set.of("riya"), users(null, false, false, List.of("B"), null, false, null, null, null, true, null));
        assertEquals(Set.of("riya"), users(null, false, false, null, List.of("c1"), false, null, null, null, true, null));
        assertEquals(Set.of("mohan"), users(null, false, false, null, null, true, null, null, null, true, null));
    }

    @Test
    void aStageFindsTheStatusesUnderIt() {
        status("lost", "LOST", null);
        status("fees", "FEES_TOO_HIGH", "lost");
        jdbc.update("UPDATE audience_response SET lead_status_id = 'fees' WHERE id = 'm1'");
        jdbc.update("UPDATE user_lead_profile SET conversion_status = 'LEAD' WHERE user_id = 'riya'");
        assertEquals(Set.of("mohan"), withStatus("LOST"));
        assertEquals(Set.of("mohan"), withStatus("FEES_TOO_HIGH"));
        assertEquals(Set.of("riya"), withStatus("LEAD"));
    }

    private void status(String id, String key, String parent) {
        jdbc.update("INSERT INTO lead_status (id, institute_id, status_key, label, group_key, parent_id) "
                + "VALUES (?, 'inst', ?, ?, ?, ?)", id, key, key, key, parent);
    }

    private Set<String> withStatus(String key) {
        return dao.findPhones(new PhoneQuery("inst", null, false, false, null, List.of(key), null, false, null, null,
                null, true, null, 100)).stream().map(InboxLeadDao.PhoneRow::userId).collect(Collectors.toSet());
    }

    @Test
    void nameTreatsPercentAsItself() {
        assertEquals(Set.of("mohan"), users(null, false, false, null, null, false, "50%", null, null, true, null));
        assertEquals(Set.of(), users(null, false, false, null, null, false, "9%", null, null, true, null));
        assertEquals(Set.of("riya"), users(null, false, false, null, null, false, "zzz", List.of("riya"), null, true, null));
    }

    @Test
    void visibilityIsAlwaysOnTop() {
        assertEquals(Set.of("riya"), users(null, false, false, null, null, false, null, null, List.of("c1"), false, null));
        assertEquals(Set.of("mohan"), users(null, false, false, null, null, false, null, null, List.of("c2"), true, null));
        assertEquals(Set.of(), users(null, false, false, null, List.of("c1"), false, null, null, List.of("c2"), false, null));
        assertEquals(Set.of(), users(null, false, false, null, null, false, null, null, null, true, List.of()));
        assertEquals(Set.of("riya"), users(null, false, false, null, null, false, null, null, null, true, List.of("B")));
    }

    @Test
    void aLeadWithoutANumberOnTheEnquiryHasNullLast10() {
        assertEquals(1, dao.findPhones(new PhoneQuery("inst", null, true, false, null, null, null, false, null, null,
                null, true, null, 100)).stream().filter(r -> r.parentLast10() == null).count());
    }
}
