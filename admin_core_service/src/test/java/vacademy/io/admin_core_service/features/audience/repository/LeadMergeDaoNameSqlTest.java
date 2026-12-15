package vacademy.io.admin_core_service.features.audience.repository;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The name expression is spliced between text blocks; the joins must keep their spaces. */
class LeadMergeDaoNameSqlTest {

    @Test
    void nameSqlKeepsSpacesAroundTheSplicedExpression() throws Exception {
        for (String sql : new String[]{LeadMergeDao.NAME_SQL, LeadMergeDao.SIMILAR_NAMES_SQL}) {
            String flat = sql.replaceAll("\\s+", " ");
            assertFalse(flat.contains("SELECTCASE"), "SELECT glued to CASE");
            assertFalse(flat.contains("ENDFROM"), "END glued to FROM");
            assertTrue(flat.contains("SELECT CASE WHEN l.value IS NULL"));
            assertTrue(flat.contains(" END FROM (SELECT btrim(v.value) AS value"));
        }
        // Written out so the exact compiled SQL can be run against a real database.
        Path out = Path.of("target", "lead-merge-name-sql.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, LeadMergeDao.NAME_SQL);
    }
}
