package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.core.UserMobileResolver;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCounsellorEndpoint;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCounsellorEndpointRepository;
import vacademy.io.admin_core_service.features.telephony.spi.OutboundOriginationResolver;
import vacademy.io.admin_core_service.features.telephony.spi.dto.OriginationContext;
import vacademy.io.admin_core_service.features.telephony.spi.dto.OriginationPlan;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Optional;

/**
 * MCUBE origination: the first leg is the caller's MCUBE agent number. It comes from
 * the user's mapping (Settings → Calling → agent numbers); when they have none, their
 * profile mobile is used, since MCUBE agents are usually registered on their own
 * mobile. MCUBE itself rejects a number that is not an outbound-enabled agent.
 */
@Component
public class McubeOriginationResolver implements OutboundOriginationResolver {

    static final String NO_AGENT_NUMBER =
            "No MCUBE agent number is mapped to you — ask an admin to add it under Settings → Calling.";

    @Autowired private TelephonyCounsellorEndpointRepository endpointRepo;
    @Autowired private UserMobileResolver userMobileResolver;

    @Override
    public String providerType() {
        return ProviderType.MCUBE;
    }

    @Override
    public Optional<String> callerBlockedReason(String instituteId, String callerUserId) {
        if (callerUserId == null || callerUserId.isBlank()) return Optional.of(NO_AGENT_NUMBER);
        if (mappedNumber(instituteId, callerUserId) != null) return Optional.empty();
        // Strict: an auth_service blip throws, and the caller of this probe fails open.
        return userMobileResolver.findVerifiedMobileStrict(callerUserId).isPresent()
                ? Optional.empty()
                : Optional.of(NO_AGENT_NUMBER);
    }

    @Override
    public OriginationPlan resolve(OriginationContext ctx) {
        TelephonyCounsellorEndpoint ep = endpoint(ctx.getInstituteId(), ctx.getCounsellorUserId());
        String agent = ep == null || isBlank(ep.getExtension())
                ? userMobileResolver.findVerifiedMobile(ctx.getCounsellorUserId()).orElse(null)
                : ep.getExtension().trim();
        if (isBlank(agent)) throw new VacademyException(NO_AGENT_NUMBER);
        return OriginationPlan.builder()
                .from(agent)
                .callerId(ep == null ? null : ep.getDid())
                .providerNumberId(null)
                .build();
    }

    private String mappedNumber(String instituteId, String userId) {
        TelephonyCounsellorEndpoint ep = endpoint(instituteId, userId);
        return ep == null || isBlank(ep.getExtension()) ? null : ep.getExtension();
    }

    /** The user's MCUBE row, only if it belongs to THIS institute and is enabled. */
    private TelephonyCounsellorEndpoint endpoint(String instituteId, String userId) {
        if (instituteId == null || userId == null) return null;
        return endpointRepo.findByCounsellorUserIdAndProviderType(userId, ProviderType.MCUBE)
                .filter(e -> Boolean.TRUE.equals(e.getEnabled()))
                .filter(e -> instituteId.equals(e.getInstituteId()))
                .orElse(null);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
