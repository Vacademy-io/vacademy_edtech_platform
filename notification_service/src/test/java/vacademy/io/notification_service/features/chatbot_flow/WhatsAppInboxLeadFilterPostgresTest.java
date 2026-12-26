package vacademy.io.notification_service.features.chatbot_flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppSendFailureService;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The lead-filter query of the Inbox, as written on the repository, on a real Postgres. Runs only
 * when INBOX_LEAD_NOTIF_PG_URL names a scratch database on this machine; empties notification_log.
 */
@EnabledIfEnvironmentVariable(named = "INBOX_LEAD_NOTIF_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
class WhatsAppInboxLeadFilterPostgresTest {

    private static final String IN = "WHATSAPP_MESSAGE_INCOMING";
    private static final String OUT = "WHATSAPP_MESSAGE_OUTGOING";

    private JdbcTemplate jdbc;
    private int n;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("INBOX_LEAD_NOTIF_PG_URL"), "postgres", ""));
        jdbc.execute("TRUNCATE notification_log CASCADE");
        row("inst", "919000000001", OUT, "2026-12-01", "READ");
        row("inst", "919000000001", IN, "2026-12-02", null);          // 1: they wrote last
        row("inst", "919000000002", IN, "2026-12-01", null);
        row("inst", "919000000002", OUT, "2026-12-03", "DELIVERED");  // 2: answered
        row("inst", "919000000003", OUT, "2026-12-04", "FAILED");     // 3: not delivered
        row("other", "919000000004", IN, "2026-12-05", null);
        row("inst", "919000000001", "EMAIL", "2026-12-06", null);
    }

    private void row(String institute, String phone, String type, String day, String status) {
        jdbc.update("INSERT INTO notification_log (id, institute_id, channel_id, notification_type, notification_date, "
                + "delivery_status) VALUES (?, ?, ?, ?, CAST(? AS timestamp), ?)", "n" + n++, institute, phone, type, day, status);
    }

    private List<String> chats(String last10s, boolean exclude, String tab, int limit, int offset, String... waiting) {
        String sql = Arrays.stream(NotificationLogRepository.class.getMethods())
                .filter(m -> m.getName().equals("findConversationsByNumbers")).findFirst().orElseThrow()
                .getAnnotation(Query.class).value();
        return new NamedParameterJdbcTemplate(jdbc).query(sql, new MapSqlParameterSource("instituteId", "inst")
                        .addValue("last10sCsv", last10s).addValue("exclude", exclude).addValue("tab", tab)
                        .addValue("phones", waiting.length == 0 ? List.of("__none__") : List.of(waiting))
                        .addValue("failedMarker", WhatsAppSendFailureService.FAILED_PAYLOAD_LIKE)
                        .addValue("limit", limit).addValue("offset", offset),
                (rs, i) -> rs.getString("channel_id").substring(11));
    }

    @Test
    void keepsTheseNumbersNewestFirst() {
        assertThat(chats("9000000001,9000000002,9000000004", false, "ALL", 30, 0)).containsExactly("2", "1");
        assertThat(chats("9000000001,9000000002", false, "ALL", 1, 1)).containsExactly("1");
    }

    @Test
    void excludeKeepsEveryOtherChat() {
        assertThat(chats("9000000002", true, "ALL", 30, 0)).containsExactly("3", "1");
        assertThat(chats("", true, "ALL", 30, 0)).containsExactly("3", "2", "1");
    }

    @Test
    void tabsStillApply() {
        String all = "9000000001,9000000002,9000000003";
        assertThat(chats(all, false, "UNANSWERED", 30, 0)).containsExactly("1");
        assertThat(chats(all, false, "UNANSWERED", 30, 0, "919000000002")).containsExactly("2", "1");
        assertThat(chats(all, false, "HANDED_OVER", 30, 0, "919000000002")).containsExactly("2");
        assertThat(chats(all, false, "FAILED", 30, 0)).containsExactly("3");
        assertThat(chats("9000000001", false, "FAILED", 30, 0)).isEmpty();
        assertThat(chats("", true, "HANDED_OVER", 30, 0)).isEmpty();
    }
}
