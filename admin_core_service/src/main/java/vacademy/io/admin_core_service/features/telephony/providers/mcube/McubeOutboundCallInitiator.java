package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.enums.CorrelationStrategy;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderErrorCode;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.spi.OutboundCallInitiator;
import vacademy.io.admin_core_service.features.telephony.spi.dto.BridgeCallRequest;
import vacademy.io.admin_core_service.features.telephony.spi.dto.OutboundCallHandle;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderCredentials;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderError;
import vacademy.io.common.exceptions.VacademyException;

/**
 * MCUBE click-to-call. {@code req.from} is the counsellor's MCUBE agent number (from
 * McubeOriginationResolver), {@code req.to} the lead.
 *
 * <p>Correlation: we pass our status URL (carrying {@code ?corr=<row id>}) as
 * {@code refurl} and the row id as {@code refid}, and MCUBE returns its own call id
 * synchronously, which the orchestrator stores on the row. So a callback joins by
 * our id when MCUBE keeps the query string, and by MCUBE's call id when it arrives on
 * the account-wide push instead.
 */
@Component
public class McubeOutboundCallInitiator implements OutboundCallInitiator {

    @Autowired private McubeHttpClient httpClient;

    @Override
    public String providerType() {
        return ProviderType.MCUBE;
    }

    @Override
    public CorrelationStrategy correlationStrategy() {
        return CorrelationStrategy.ECHO_FIELD;
    }

    @Override
    public OutboundCallHandle initiate(BridgeCallRequest req, ProviderCredentials creds) {
        String agent = McubeNumbers.dialable(req.getFrom());
        String customer = McubeNumbers.dialable(req.getTo());
        if (agent == null) throw new VacademyException("Your MCUBE agent number is not set.");
        if (customer == null) throw new VacademyException("This lead has no valid phone number.");
        String callId = httpClient.outboundCall(creds, agent, customer,
                req.getStatusCallbackUrl(), req.getCorrelationId());
        return OutboundCallHandle.builder()
                .providerCallId(callId)
                .initialStatus("succ")
                .build();
    }

    @Override
    public ProviderError translateError(Exception e) {
        String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
        if (msg.contains("unauthorized") || msg.contains("token")) {
            return ProviderError.of(ProviderErrorCode.AUTH_FAILED,
                    "MCUBE did not accept the API token — check it under Settings → Calling.");
        }
        if (msg.contains("not opted") || msg.contains("oncall") || msg.contains("executive")) {
            return ProviderError.of(ProviderErrorCode.CALLER_ID_UNVERIFIED,
                    "MCUBE refused the call: your number is not an MCUBE agent enabled for outbound "
                            + "calls, or you are already on a call.");
        }
        if (msg.contains("balance") || msg.contains("recharge") || msg.contains("credit")) {
            return ProviderError.of(ProviderErrorCode.OUT_OF_BALANCE,
                    "Your MCUBE account is out of balance. Recharge it and try again.");
        }
        if (msg.contains("number")) {
            return ProviderError.of(ProviderErrorCode.INVALID_NUMBER,
                    "MCUBE rejected the phone number. Check the lead's number.");
        }
        return ProviderError.unknown(null);
    }
}
