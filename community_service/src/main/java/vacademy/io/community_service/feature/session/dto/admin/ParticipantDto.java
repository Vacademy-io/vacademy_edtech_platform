package vacademy.io.community_service.feature.session.dto.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.PropertyNamingStrategy;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

@Data
@JsonNaming(PropertyNamingStrategy.SnakeCaseStrategy.class)
@NoArgsConstructor
@AllArgsConstructor
public class ParticipantDto {
    private String username;
    private String userId;
    private String name;
    private String email;
    private String status;
    private Date joinedAt;
    /**
     * Proves a learner is the one who first joined under this name. Read from the join body,
     * never written out with the participant (the teacher's participant list must not carry it);
     * the join response adds it at the top level.
     */
    @JsonProperty(value = "participant_token", access = JsonProperty.Access.WRITE_ONLY)
    private String participantToken;
    /** Game Show avatar id chosen at join (e.g. "tiger"); left out of the JSON when not set. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String avatar;

    public ParticipantDto(String username, String status) {
        this.username = username;
        this.status = status;
    }

    public ParticipantDto(String username, String status, Date joinedAt) {
        this.username = username;
        this.status = status;
        this.joinedAt = joinedAt;
    }
}