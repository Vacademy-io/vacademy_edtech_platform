package vacademy.io.admin_core_service.features.telephony.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.telephony.enums.ConfigRole;
import vacademy.io.admin_core_service.features.telephony.ivr.IvrMenuService;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.InstituteTelephonyConfig;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.IvrMenu;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyProviderNumber;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.InstituteTelephonyConfigRepository;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SharedNumberCallbackResolverTest {

    private static final String DIALLED = "918000000001";
    private static final String CALLER = "919000000002";

    @Mock InstituteTelephonyConfigRepository configRepo;
    @Mock TelephonyCallLogRepository callLogRepo;
    @Mock IvrMenuService ivrMenus;
    @InjectMocks SharedNumberCallbackResolver resolver;

    private final TelephonyProviderNumber ownerRow = TelephonyProviderNumber.builder()
            .instituteId("owner").phoneNumber("+918000000001").build();

    @BeforeEach
    void aiLineSharesTheNumber() {
        when(configRepo.findByRoleAndEnabledTrue(ConfigRole.AI_VOICE)).thenReturn(List.of(
                aiLine("ai-only", "+91 80000 00001"), aiLine("other-line", "+918000000009")));
        IvrMenu menu = IvrMenu.builder().rootNodeId("root").build();
        when(ivrMenus.resolveMenu(any(), any(), any())).thenReturn(Optional.of(menu));
    }

    @Test
    void callbackGoesToTheInstituteThatCalledLast() {
        when(callLogRepo.findLastOutboundAmongInstitutes(eq(List.of("owner", "ai-only")), eq(CALLER), any()))
                .thenReturn(List.of("ai-only"));

        assertEquals(Optional.of("ai-only"), resolver.lastCaller(List.of(ownerRow), DIALLED, CALLER));
    }

    @Test
    void aCallerNobodyRangIsLeftWithTheFirstOwner() {
        when(callLogRepo.findLastOutboundAmongInstitutes(any(), any(), any())).thenReturn(List.of());

        assertTrue(resolver.lastCaller(List.of(ownerRow), DIALLED, CALLER).isEmpty());
    }

    /** A shared number where only one institute answers must route exactly as before. */
    @Test
    void oneInstituteWithAMenuLeavesRoutingUnchanged() {
        when(ivrMenus.resolveMenu(eq("ai-only"), any(), any())).thenReturn(Optional.empty());

        assertTrue(resolver.lastCaller(List.of(ownerRow), DIALLED, CALLER).isEmpty());
        verify(callLogRepo, never()).findLastOutboundAmongInstitutes(any(), any(), any());
    }

    @Test
    void aNumberWithOneInstituteIsLeftAlone() {
        when(configRepo.findByRoleAndEnabledTrue(ConfigRole.AI_VOICE)).thenReturn(List.of());

        assertTrue(resolver.lastCaller(List.of(ownerRow), DIALLED, CALLER).isEmpty());
        verify(ivrMenus, never()).resolveMenu(any(), any(), any());
        verify(callLogRepo, never()).findLastOutboundAmongInstitutes(any(), any(), any());
    }

    @Test
    void aHiddenCallerNumberSkipsTheLookup() {
        assertTrue(resolver.lastCaller(List.of(ownerRow), DIALLED, "anonymous").isEmpty());
        verify(callLogRepo, never()).findLastOutboundAmongInstitutes(any(), any(), any());
    }

    private static InstituteTelephonyConfig aiLine(String instituteId, String callerId) {
        InstituteTelephonyConfig c = new InstituteTelephonyConfig();
        c.setInstituteId(instituteId);
        c.setProviderConfig("{\"callerId\":\"" + callerId + "\"}");
        return c;
    }
}
