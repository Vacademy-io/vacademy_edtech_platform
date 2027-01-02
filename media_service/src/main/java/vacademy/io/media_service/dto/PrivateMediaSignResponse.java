package vacademy.io.media_service.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class PrivateMediaSignResponse {

    private List<Item> items;

    /**
     * One answer per requested value, in request order.
     * status: SIGNED (signed_url set), NOT_PRIVATE (not a private-bucket link; use it as is),
     * REFUSED, INVALID, DISABLED (signing is switched off), ERROR.
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class Item {
        private String url;
        private String status;
        private String signedUrl;
        private Long expiresAt;
    }
}
