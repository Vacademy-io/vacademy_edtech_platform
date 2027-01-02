package vacademy.io.assessment_service.features.assessment.dto.export;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One learner-profile column the admin ticked in the Export CSV dialog: which value fills
 * it and the header to print.
 *
 * <p>The header comes from the dialog on purpose. The dialog labels system fields the way
 * the institute renamed them in Settings → Custom Fields and keeps every label distinct
 * from the other columns, so printing exactly what it showed means the file can never
 * drift from the tick-list.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ExportProfileColumn {
    /** A system-field key (CITY, FATHER_NAME, …) or an institute custom_fields.id. */
    private String key;
    /** The CSV column title. */
    private String header;
}
