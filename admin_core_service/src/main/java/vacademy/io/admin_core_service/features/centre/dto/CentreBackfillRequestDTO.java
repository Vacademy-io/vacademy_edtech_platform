package vacademy.io.admin_core_service.features.centre.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.Data;

/** One call of the centre backfill. Everything is optional; the default is a dry run. */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class CentreBackfillRequestDTO {
    /** One institute; null = every institute that has at least one centre. */
    private String instituteId;
    /** Count only, write nothing. Defaults to true. */
    private Boolean dryRun;
    /** Rows per batch (1-1000, default 200). Each batch is one short transaction. */
    private Integer batchSize;
    /** Wait between batches in milliseconds (0-5000, default 200). */
    private Integer pauseMs;
    /** Batches this call may run before it returns with done=false (1-2000, default 300). */
    private Integer maxBatches;
    /** Cursors from a previous call that returned done=false ("DONE" = that table is finished). */
    private String billCursor;
    private String paymentCursor;
    private String invoiceCursor;
}
