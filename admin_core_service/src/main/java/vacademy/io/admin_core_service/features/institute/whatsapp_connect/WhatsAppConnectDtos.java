package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** What the "Connect WhatsApp" screen sends and gets. No token, secret or PIN of ours is ever in an answer. */
public final class WhatsAppConnectDtos {

    private WhatsAppConnectDtos() {
    }

    /** {@code available} = the button may be shown; the app fields are set only then. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Status(@JsonProperty("available") boolean available,
                         @JsonProperty("app_id") String appId,
                         @JsonProperty("config_id") String configId,
                         @JsonProperty("origins") List<String> origins,
                         @JsonProperty("connection") Connection connection) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Connection(@JsonProperty("display_number") String displayNumber,
                             @JsonProperty("verified_name") String verifiedName,
                             @JsonProperty("connected_at") String connectedAt,
                             @JsonProperty("on_phone_app") boolean onPhoneApp) {
    }

    /** The number as Meta reports it now. {@code problem} is Meta's sentence when it cannot be read. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Health(@JsonProperty("working") boolean working,
                         @JsonProperty("number_status") String numberStatus,
                         @JsonProperty("quality_rating") String qualityRating,
                         @JsonProperty("problem") String problem) {
    }

    /**
     * {@code on_phone_app}: Meta's window said the number stays in the WhatsApp Business app, so it must
     * never be registered. {@code wants_phone_app}: that is what the customer clicked, said by nobody else.
     */
    public record CompleteRequest(@JsonProperty("code") String code,
                                  @JsonProperty("account_id") String accountId,
                                  @JsonProperty("phone_number_id") String phoneNumberId,
                                  @JsonProperty("on_phone_app") boolean onPhoneApp,
                                  @JsonProperty("wants_phone_app") boolean wantsPhoneApp) {
    }

    public record PinRequest(@JsonProperty("session_id") String sessionId, @JsonProperty("pin") String pin) {
    }

    /** CONNECTED, or PIN_NEEDED with the session to send the number's existing PIN with. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Result(@JsonProperty("state") String state,
                         @JsonProperty("session_id") String sessionId,
                         @JsonProperty("connection") Connection connection) {
        static final String CONNECTED = "CONNECTED";
        static final String PIN_NEEDED = "PIN_NEEDED";
    }
}
