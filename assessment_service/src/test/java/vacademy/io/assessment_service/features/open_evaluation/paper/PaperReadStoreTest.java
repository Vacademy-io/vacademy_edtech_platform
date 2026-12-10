package vacademy.io.assessment_service.features.open_evaluation.paper;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The SQL of the paper-read table: scoped by institute, and finishing a read only ever acts on a reading one. */
class PaperReadStoreTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final PaperReadStore store = new PaperReadStore(jdbc);

    private String lastSql(String verb) {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        if (verb.equals("query")) {
            verify(jdbc).query(sql.capture(), any(SqlParameterSource.class), any(RowMapper.class));
        } else {
            verify(jdbc).update(sql.capture(), any(SqlParameterSource.class));
        }
        return sql.getValue();
    }

    @Test
    void reads_are_scoped_by_institute_and_the_import_read_takes_the_row_lock() {
        store.find("inst-1", "exam-1");
        assertThat(lastSql("query")).contains("institute_id = :inst").contains("assessment_id = :exam").doesNotContain("FOR UPDATE");
    }

    @Test
    void the_locking_read_is_for_update() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        store.findForUpdate("inst-1", "exam-1");
        assertThat(lastSql("query")).endsWith("FOR UPDATE");
    }

    @Test
    void ready_and_failed_only_move_a_row_that_is_still_reading() {
        store.markReady("exam-1", 11, "[]", new BigDecimal("4"));
        assertThat(lastSql("update")).contains("SET status = 'ready'").contains("status = 'reading'");
    }

    @Test
    void failed_is_guarded_the_same_way() {
        store.markFailed("exam-1", "paper_read_failed", "msg", null);
        assertThat(lastSql("update")).contains("SET status = 'failed'").contains("AND status = 'reading'");
    }

    @Test
    void a_failed_read_frees_its_uploads() {
        store.findActiveByUploads("inst-1", List.of("up-1"));
        assertThat(lastSql("query")).contains("status <> 'failed'").contains("paper_upload_id IN (:ids)")
                .contains("answer_key_upload_id IN (:ids)");
    }

    @Test
    void the_migration_is_additive_and_matches_the_columns_the_store_uses() throws Exception {
        String sql = Files.readString(Path.of("src/main/resources/db/migration/V81__api_exam_paper_read.sql"));
        assertThat(sql).contains("CREATE TABLE IF NOT EXISTS api_exam_paper_read")
                .contains("CREATE UNIQUE INDEX IF NOT EXISTS ux_api_exam_paper_read_upload")
                .contains("WHERE status <> 'failed'")
                .doesNotContainIgnoringCase("DROP ").doesNotContainIgnoringCase("ALTER TABLE")
                .doesNotContainIgnoringCase("DELETE ").doesNotContainIgnoringCase("UPDATE ");
        for (String column : List.of("assessment_id", "institute_id", "key_id", "task_id", "paper_upload_id",
                "answer_key_upload_id", "status", "pages", "quoted_credits", "credits_charged", "questions_imported",
                "warnings", "error_code", "error_message", "started_at", "completed_at")) {
            assertThat(sql).as(column).contains(column);
        }
        // no apostrophe, semicolon or :name token inside a comment line (they crash @Query scanning elsewhere)
        for (String line : sql.split("\n")) {
            if (line.trim().startsWith("--")) {
                assertThat(line).doesNotContain("'").doesNotContain(";");
                assertThat(line).doesNotContainPattern(":[a-z]");
            }
        }
    }
}
