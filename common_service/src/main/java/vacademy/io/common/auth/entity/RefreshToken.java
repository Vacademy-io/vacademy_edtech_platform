package vacademy.io.common.auth.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;

@Entity
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class RefreshToken {

    @Id
    @UuidGenerator
    private String id;
    private String token;
    private String clientName;
    private Instant expiryDate;
    /** Names this login; its access tokens carry the same value. Null for a login from before it existed. */
    private String loginKey;
    /** The token this one replaced. Still accepted: the answer carrying the new one may have been lost. */
    private String previousToken;
    /**
     * How the second sign-in step was met for this login: CODE, TOTP, RECOVERY, DEVICE, ONE_TIME,
     * PAUSED, NO_CHANNEL or NOT_ASKED. Null for a login issued before the step existed.
     */
    private String secondStep;
    @ManyToOne
    @JoinColumn(name = "user_id", referencedColumnName = "id")
    private User userInfo;
}