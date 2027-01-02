package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.entity.OAuthConnectState;
import vacademy.io.admin_core_service.features.audience.repository.OAuthConnectStateRepository;
import vacademy.io.admin_core_service.features.audience.service.OAuthRedirectResolver;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiAgentRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ZohoCrmConnectServiceTest {

    private final ZohoCrmStore store = mock(ZohoCrmStore.class);
    private final ZohoCrmClient zoho = mock(ZohoCrmClient.class);
    private final OAuthConnectStateRepository states = mock(OAuthConnectStateRepository.class);
    private final OAuthRedirectResolver redirects = mock(OAuthRedirectResolver.class);
    private final ZohoCrmConnectService service = new ZohoCrmConnectService(store,
            mock(ZohoCrmChatStore.class), mock(ZohoWhatsAppClient.class), zoho, new ZohoCrmAccess("inst"), states,
            redirects, new TokenEncryptionService(""), mock(AiAgentRepository.class), new ObjectMapper());
    private final OAuthConnectState state = OAuthConnectState.builder().id("s1").instituteId("inst").vendor("ZOHO_CRM")
            .initiatedBy("admin").sessionStatus("PENDING").expiresAt(LocalDateTime.now().plusMinutes(5)).build();

    @BeforeEach
    void setUp() throws Exception {
        when(zoho.isConfigured()).thenReturn(true);
        when(states.findById("s1")).thenReturn(Optional.of(state));
        when(states.findValidById(eq("s1"), any())).thenReturn(Optional.of(state));
        when(zoho.exchangeCode(any(), eq("code"))).thenReturn(
                new ZohoCrmClient.Tokens("acc", "ref", "https://www.zohoapis.in", Instant.now().plusSeconds(3600)));
        when(zoho.org(any(), any())).thenReturn(new ObjectMapper().readTree("{\"zgid\":\"77\",\"company_name\":\"Acme\"}"));
    }

    private String approve() {
        String url = service.callback("code", "s1", "https://accounts.zoho.in", null);
        assertTrue(url.startsWith("https://dash.vacademy.io/settings?selectedTab=aiCalling#zoho_session=s1&zoho_proof="), url);
        return url.substring(url.indexOf("zoho_proof=") + 11);
    }

    @Test
    void approvalAloneStoresNoConnection() {
        approve();
        verifyNoInteractions(store);
        assertFalse(state.getUserTokenEnc().contains("ref\""));
    }

    @Test
    void theAdminWhoStartedCompletesItOnce() {
        String proof = approve();
        service.complete("inst", "admin", "s1", proof);
        verify(store).connect(eq("inst"), eq("77"), eq("Acme"), eq("https://accounts.zoho.in"), eq("https://www.zohoapis.in"), any(), any(), any(), eq("admin"));
        assertThrows(VacademyException.class, () -> service.complete("inst", "admin", "s1", proof));
    }

    @Test
    void aForwardedApprovalLinkCannotBeCompletedByTheSender() {
        String proof = approve();
        assertThrows(VacademyException.class, () -> service.complete("inst", "admin", "s1", "guess"));
        assertThrows(VacademyException.class, () -> service.complete("inst", "admin", "s1", null));
        assertThrows(VacademyException.class, () -> service.complete("inst", "someone-else", "s1", proof));
        verify(store, never()).connect(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void usedExpiredAndUnknownStatesAreRefused() {
        approve();
        assertTrue(service.callback("code", "s1", "https://accounts.zoho.in", null).endsWith("zoho_error=expired"));
        assertTrue(service.callback("code", "nope", null, null).endsWith("zoho_error=expired"));
        assertTrue(service.callback(null, null, null, null).endsWith("zoho_error=expired"));
    }

    @Test
    void institutesNotSwitchedOnGetNothing() {
        assertEquals(false, service.view("other").get("available"));
        assertThrows(VacademyException.class, () -> service.start("other", "u", null));
    }
}
