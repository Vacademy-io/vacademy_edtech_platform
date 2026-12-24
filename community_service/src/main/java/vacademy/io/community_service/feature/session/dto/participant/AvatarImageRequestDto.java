package vacademy.io.community_service.feature.session.dto.participant;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Body of the learner's photo-avatar upload; image is a data URL (WebP, JPEG or PNG). */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class AvatarImageRequestDto {
    private String username;
    private String participantToken;
    private String image;

    /** Keeps the image data out of logs. */
    @Override
    public String toString() {
        return "AvatarImageRequestDto(username=" + username + ", image=" + (image != null ? image.length() + " chars" : null) + ")";
    }
}
