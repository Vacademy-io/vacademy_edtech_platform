package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderCapability;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.spi.TelephonyProviderDescriptor;
import vacademy.io.admin_core_service.features.telephony.spi.dto.CredentialField;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * MCUBE 2.0. Outbound click-to-call rings the agent's registered number first, then
 * the customer. MCUBE routes inbound calls through its own groups, so there is no
 * answer applet and no number pool: each counsellor is mapped to their MCUBE agent
 * number in telephony_counsellor_endpoint (the "extension" column), which both places
 * their calls and attributes calls MCUBE reports back.
 *
 * <p>Call events reach us two ways, each covering different calls:
 * <ul>
 *   <li>calls placed from the CRM: hangup only, on the {@code refurl} we pass when
 *       dialling (our usual {@code /webhook/status?provider=MCUBE&corr=…});</li>
 *   <li>account-wide, on the On Call / On Hangup push configured in the MCUBE panel to
 *       {@code /telephony/mcube/events/{instituteId}?key=<webhookSecret>}. This
 *       logs inbound calls and calls dialled from the MCUBE app, which the CRM never
 *       started.</li>
 * </ul>
 */
@Component
public class McubeProviderDescriptor implements TelephonyProviderDescriptor {

    /** Secret keys in provider_secrets_enc. */
    public static final String API_TOKEN = "apiToken";
    public static final String WEBHOOK_SECRET = "webhookSecret";
    /** Optional non-secret override of the API base. */
    public static final String BASE_URL = "baseUrl";

    @Override
    public String providerType() {
        return ProviderType.MCUBE;
    }

    @Override
    public String displayName() {
        return "MCUBE";
    }

    @Override
    public String authType() {
        return "TOKEN";
    }

    @Override
    public Set<ProviderCapability> capabilities() {
        // No REALTIME_EVENTS: MCUBE (12-10) sends only the hangup event to a call's refurl,
        // and does not send that call to the account-wide push. A call placed from the CRM
        // has no "connected" signal, so the UI must not promise live progress.
        return EnumSet.of(
                ProviderCapability.OUTBOUND_CALL,
                ProviderCapability.RECORDING);
    }

    @Override
    public List<CredentialField> credentialSchema() {
        return List.of(
                CredentialField.secret(API_TOKEN, "API Token", true,
                        "The token MCUBE support issued for your account (a long string starting with eyJ)."),
                CredentialField.secret(WEBHOOK_SECRET, "Webhook Secret", true,
                        "Any long random text you choose. In the MCUBE panel set the On Call and On Hangup "
                        + "URL to https://backend-stage.vacademy.io/admin-core-service/v1/telephony/mcube/events/"
                        + "<your institute id>?key=<this secret>. Inbound calls and calls dialled from the "
                        + "MCUBE app are logged through it."),
                CredentialField.config(BASE_URL, "API Base URL", false,
                        "Leave blank to use https://api.mcube.com."));
    }
}
