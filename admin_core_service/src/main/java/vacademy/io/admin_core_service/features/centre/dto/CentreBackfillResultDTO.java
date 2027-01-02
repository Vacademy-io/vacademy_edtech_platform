package vacademy.io.admin_core_service.features.centre.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What one call of the centre backfill did (or, for a dry run, would do).
 *
 * <p>{@code examined}: rows with no centre that were read. {@code set}: rows a centre was
 * (or would be) written to. {@code skipped}: rows left empty because no centre can be derived
 * (head-office rows, mostly). {@code done} is false when the call stopped at its batch limit;
 * pass the returned cursors back to continue.
 */
@Data
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CentreBackfillResultDTO {

    private boolean dryRun;
    private boolean done;
    private int batches;
    private Counts bills = new Counts();
    private Counts payments = new Counts();
    private Counts invoices = new Counts();
    /** Per institute id; rows whose institute could not be read are under "UNKNOWN". */
    private Map<String, InstituteCounts> perInstitute = new LinkedHashMap<>();
    /** Where to continue: the last row id read in each table; "DONE" once a table is finished. */
    private String billCursor;
    private String paymentCursor;
    private String invoiceCursor;

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Counts {
        private long examined;
        private long set;
        private long skipped;

        public void add(boolean wasSet) {
            examined++;
            if (wasSet) {
                set++;
            } else {
                skipped++;
            }
        }
    }

    @Data
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class InstituteCounts {
        private Counts bills = new Counts();
        private Counts payments = new Counts();
        private Counts invoices = new Counts();
    }

    public InstituteCounts institute(String instituteId) {
        return perInstitute.computeIfAbsent(instituteId == null ? "UNKNOWN" : instituteId, k -> new InstituteCounts());
    }
}
