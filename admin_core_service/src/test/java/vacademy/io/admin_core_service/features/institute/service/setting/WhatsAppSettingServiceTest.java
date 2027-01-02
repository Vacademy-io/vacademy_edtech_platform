package vacademy.io.admin_core_service.features.institute.service.setting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.admin_activity_logs.service.PayloadRedactor;
import vacademy.io.admin_core_service.features.institute.controller.InstituteWhatsAppSettingController;
import vacademy.io.admin_core_service.features.institute.dto.settings.WhatsAppProviderCredentialsRequest;
import vacademy.io.admin_core_service.features.institute.dto.settings.WhatsAppProviderStatusResponse;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The provider keys are shown to the institute's admins only, and a form that leaves one blank keeps it. */
class WhatsAppSettingServiceTest {

    private static final String INSTITUTE = "inst-1";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String STORED = """
            {"setting":{"WHATSAPP_SETTING":{"data":{"UTILITY_WHATSAPP":{"provider":"WATI",
              "wati":{"apiKey":"stored-key","apiUrl":"https://live-1.wati.io","whatsappNumber":"919800000001"},
              "meta":{"access_token":"stored-token","app_secret":"stored-secret","app_id":"77","phoneNumberId":"55"}
            }}}}}""";

    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final InstituteSettingWriter writer = mock(InstituteSettingWriter.class);
    private final WhatsAppSettingService service = new WhatsAppSettingService(institutes, MAPPER, writer);

    @BeforeEach
    void anInstituteWithTwoProviders() {
        Institute institute = new Institute();
        institute.setSetting(STORED);
        when(institutes.findById(INSTITUTE)).thenReturn(Optional.of(institute));
    }

    private static Map<String, String> credentials(WhatsAppProviderStatusResponse status, String provider) {
        return status.getProviders().stream().filter(p -> provider.equals(p.getName())).findFirst().orElseThrow()
                .getCredentials();
    }

    private void save(String provider, Map<String, String> credentials) {
        WhatsAppProviderCredentialsRequest request = new WhatsAppProviderCredentialsRequest();
        request.setProviderName(provider);
        request.setCredentials(credentials);
        service.updateCredentials(INSTITUTE, request);
    }

    private JsonNode saved(String provider) throws Exception {
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(writer).save(any(Institute.class), json.capture());
        return MAPPER.readTree(json.getValue()).at("/setting/WHATSAPP_SETTING/data/UTILITY_WHATSAPP/" + provider);
    }

    @Test
    void theStatusLeavesTheKeysBlankAndKeepsTheRest() {
        WhatsAppProviderStatusResponse status = service.getProviderStatus(INSTITUTE);
        assertEquals(Map.of("apiKey", "", "apiUrl", "https://live-1.wati.io", "whatsappNumber", "919800000001"),
                credentials(status, "WATI"));
        assertEquals(Map.of("access_token", "", "app_secret", "", "app_id", "77", "phoneNumberId", "55"),
                credentials(status, "META"));
        assertTrue(status.getProviders().stream().filter(p -> "WATI".equals(p.getName())).findFirst().orElseThrow()
                .isConfigured(), "a blank key still counts as set up");
        assertEquals("stored-key", credentials(service.getProviderStatusWithKeys(INSTITUTE), "WATI").get("apiKey"));
    }

    @Test
    void theStatusNamesTheKeysThatAreStored() {
        Institute institute = new Institute();
        institute.setSetting(STORED.replace("stored-secret", ""));
        when(institutes.findById(INSTITUTE)).thenReturn(Optional.of(institute));
        WhatsAppProviderStatusResponse status = service.getProviderStatus(INSTITUTE);
        assertEquals(List.of("access_token"), status.getProviders().stream()
                .filter(p -> "META".equals(p.getName())).findFirst().orElseThrow().getSavedKeys());
        assertEquals(List.of(), status.getProviders().stream()
                .filter(p -> "COMBOT".equals(p.getName())).findFirst().orElseThrow().getSavedKeys());
    }

    @Test
    void onlyAnAdminIsAnsweredWithTheKeys() {
        InstituteSettingAccessGuard guard = mock(InstituteSettingAccessGuard.class);
        InstituteWhatsAppSettingController controller = new InstituteWhatsAppSettingController(service, guard);
        CustomUserDetails staff = new CustomUserDetails();
        CustomUserDetails admin = new CustomUserDetails();
        when(guard.canSeeProviderKeys(any(), anyString())).thenAnswer(call -> call.getArgument(0) == admin);

        assertEquals("", credentials(controller.getProviderStatus(staff, INSTITUTE).getBody(), "WATI").get("apiKey"));
        assertEquals("stored-key",
                credentials(controller.getProviderStatus(admin, INSTITUTE).getBody(), "WATI").get("apiKey"));
        verify(guard).requireCanReadKey(staff, INSTITUTE, "WHATSAPP_SETTING");
    }

    @Test
    void aKeyLeftBlankIsKept() throws Exception {
        Map<String, String> sent = new HashMap<>();
        sent.put("access_token", "");
        sent.put("app_secret", null);
        sent.put("app_id", "77");
        sent.put("phoneNumberId", "66");
        save("META", sent);
        JsonNode meta = saved("meta");
        assertEquals("stored-token", meta.path("access_token").asText());
        assertEquals("stored-secret", meta.path("app_secret").asText());
        assertEquals("66", meta.path("phoneNumberId").asText());
    }

    @Test
    void aNewKeyReplacesTheStoredOne() throws Exception {
        save("wati", Map.of("apiKey", "new-key", "apiUrl", "https://live-2.wati.io", "whatsappNumber", "919800000001"));
        JsonNode wati = saved("wati");
        assertEquals("new-key", wati.path("apiKey").asText());
        assertEquals("https://live-2.wati.io", wati.path("apiUrl").asText());
    }

    @Test
    void aNewAddressNeedsTheKeyAgain() {
        assertThrows(VacademyException.class,
                () -> save("wati", Map.of("apiKey", "", "apiUrl", "https://other.example.com")));
        assertThrows(VacademyException.class, () -> save("wati", Map.of("apiUrl", "https://other.example.com")));
        verify(writer, never()).save(any(Institute.class), anyString());

        save("wati", Map.of("apiKey", "", "apiUrl", "https://live-1.wati.io ", "whatsappNumber", "919800000002"));
        verify(writer).save(any(Institute.class), anyString());
    }

    @Test
    void theWebhookSecretIsKeptWhenTheAddressChanges() throws Exception {
        Institute institute = new Institute();
        institute.setSetting(STORED.replace("\"whatsappNumber\"", "\"webhook_secret\":\"hook\",\"whatsappNumber\""));
        when(institutes.findById(INSTITUTE)).thenReturn(Optional.of(institute));
        save("wati", Map.of("apiKey", "new-key", "apiUrl", "https://live-2.wati.io", "webhook_secret", ""));
        assertEquals("new-key", saved("wati").path("apiKey").asText());
        assertEquals("hook", saved("wati").path("webhook_secret").asText());
    }

    @Test
    void theActivityLogBlanksProviderSecrets() {
        PayloadRedactor redactor = new PayloadRedactor();
        assertEquals(Map.of("app_secret", "***", "access_token", "***", "phoneNumberId", "55"), redactor.redact(
                Map.of("app_secret", "stored-secret", "access_token", "stored-token", "phoneNumberId", "55")));
        assertFalse(redactor.isSensitive("app_id"));
    }

    // ------------------------------------------------ numbers connected through Meta's sign-up window

    private static final ConnectedWhatsAppNumber NUMBER = new ConnectedWhatsAppNumber("tok-9", "app-9", "11111111",
            "22222222", "+91 90000 00001", "Demo School", "123456", "2026-12-28T00:00:00Z",
            false, "");

    private Institute instituteWith(String setting) {
        Institute institute = new Institute();
        institute.setSetting(setting);
        when(institutes.findById(INSTITUTE)).thenReturn(Optional.of(institute));
        when(institutes.findByIdForUpdate(INSTITUTE)).thenReturn(Optional.of(institute));
        return institute;
    }

    /** The institute after the connected number was saved. */
    private void connectOnAnEmptyInstitute() {
        instituteWith("{\"setting\":{\"OTHER\":{\"data\":1}}}");
        service.saveConnectedNumber(INSTITUTE, NUMBER);
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(writer).save(any(Institute.class), json.capture());
        assertTrue(json.getValue().contains("\"OTHER\""), "other settings stay");
        instituteWith(json.getValue());
        org.mockito.Mockito.clearInvocations(writer);
    }

    @Test
    void anyOlderShapeCountsAsSetUpAndIsNeverWrittenOver() {
        String whatsapp = "{\"setting\":{\"WHATSAPP_SETTING\":{\"data\":%s}}}";
        for (String data : List.of(
                "{\"UTILITY_WHATSAPP\":{\"provider\":\"META\",\"meta\":{\"access_token\":\"t\"}}}",
                "{\"UTILITY_WHATSAPP\":{\"access_token\":\"t\"}}",
                "{\"UTILITY_WHATSAPP\":{\"wati\":{\"apiKey\":\"k\"}}}",
                "{\"UTILITY_META_WHATSAPP\":{\"access_token\":\"t\"}}")) {
            instituteWith(whatsapp.formatted(data));
            assertTrue(service.hasAnyProvider(INSTITUTE), data);
            assertTrue(service.connectedNumber(INSTITUTE).isEmpty(), data);
            assertThrows(VacademyException.class, () -> service.saveConnectedNumber(INSTITUTE, NUMBER), data);
            service.removeConnectedNumber(INSTITUTE);
        }
        verify(writer, never()).save(any(), anyString());
        for (String setting : new String[]{null, "", "{}", whatsapp.formatted("{\"UTILITY_WHATSAPP\":{\"provider\":\"\"}}")}) {
            instituteWith(setting);
            assertFalse(service.hasAnyProvider(INSTITUTE), String.valueOf(setting));
        }
    }

    @Test
    void aConnectedNumberIsActiveAndItsKeysAreShownToNobody() {
        connectOnAnEmptyInstitute();
        assertEquals(NUMBER, service.connectedNumber(INSTITUTE).orElseThrow());
        WhatsAppProviderStatusResponse status = service.getProviderStatusWithKeys(INSTITUTE);
        assertEquals("META", status.getActiveProvider());
        Map<String, String> shown = credentials(status, "META");
        assertFalse(shown.containsValue("tok-9"), shown.toString());
        assertFalse(shown.containsValue("123456"), shown.toString());
    }

    @Test
    void aNumberOnThePhoneAppKeepsThatAndHowFarItsDataGot() {
        instituteWith("{}");
        service.saveConnectedNumber(INSTITUTE, new ConnectedWhatsAppNumber("tok-9", "app-9", "11111111", "22222222",
                "+91 90000 00001", "Demo School", "", "2026-12-28T00:00:00Z", true, ""));
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(writer).save(any(Institute.class), json.capture());
        instituteWith("{}");
        service.savePhoneSync(INSTITUTE, ConnectedWhatsAppNumber.SYNC_DONE);
        verify(writer).save(any(), anyString());
        instituteWith(json.getValue());
        assertTrue(service.connectedNumber(INSTITUTE).orElseThrow().onPhoneApp());
        org.mockito.Mockito.clearInvocations(writer);
        service.savePhoneSync(INSTITUTE, ConnectedWhatsAppNumber.SYNC_DONE);
        verify(writer).save(any(Institute.class), json.capture());
        instituteWith(json.getValue());
        assertEquals(ConnectedWhatsAppNumber.SYNC_DONE, service.connectedNumber(INSTITUTE).orElseThrow().phoneSync());
    }

    @Test
    void aConnectedNumberIsOnlyChangedByDisconnecting() throws Exception {
        connectOnAnEmptyInstitute();
        assertThrows(VacademyException.class, () -> save("META", new HashMap<>(Map.of("access_token", "typed"))));
        verify(writer, never()).save(any(), anyString());
        service.removeConnectedNumber(INSTITUTE);
        assertTrue(saved("meta").isMissingNode());
    }
}
