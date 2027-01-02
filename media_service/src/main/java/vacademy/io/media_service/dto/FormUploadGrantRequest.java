package vacademy.io.media_service.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** Body of {@code POST /media-service/internal/private-media/form-upload-grants}. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class FormUploadGrantRequest {
    /** Institute whose staff may open the files: the one that owns the form. */
    private String instituteId;
    /** The form the files were uploaded for (the {@code form_id} sent to get-signed-url). */
    private String formId;
    /** The submitted answers that hold file links; non-matching values are ignored. */
    private List<String> urls;
}
