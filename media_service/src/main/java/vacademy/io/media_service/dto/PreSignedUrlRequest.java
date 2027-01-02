package vacademy.io.media_service.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class PreSignedUrlRequest {
    private String fileName;
    private String fileType;
    private String source;
    private String sourceId;
    /**
     * Optional: the public form the upload belongs to (lead form audience id, live-class session
     * id, ...). On the open route the file is stored under {@code form-<id>/} so the submission
     * can tell which form the upload link was issued for.
     */
    private String formId;

    public PreSignedUrlRequest(String fileName, String fileType, String source, String sourceId) {
        this(fileName, fileType, source, sourceId, null);
    }
}