package vacademy.io.admin_core_service.features.telephony.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueDrainJob;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Staff edits change only the fields sent, and nothing unreadable is ever stored. */
class AiCallingSettingsAdminServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> PROVIDERS = Set.of("AAVTAAR", "VACADEMY_AI");

    private static ObjectNode data(String json) throws Exception {
        return (ObjectNode) JSON.readTree(json);
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlyTheSentFieldsChangeAndANullRemovesOne() throws Exception {
        AiCallingSettingsMutator mutator = mock(AiCallingSettingsMutator.class);
        InstituteRepository institutes = mock(InstituteRepository.class);
        AiVoiceProviderRegistry registry = mock(AiVoiceProviderRegistry.class);
        when(registry.outboundProviderTypes()).thenReturn(PROVIDERS);
        Institute inst = new Institute();
        inst.setSetting("{}");
        when(institutes.findById("inst-1")).thenReturn(Optional.of(inst));
        AiCallQueueItemRepository queue = mock(AiCallQueueItemRepository.class);
        AiCallingSettingsAdminService service = new AiCallingSettingsAdminService(mutator, institutes, registry, queue);

        service.update("inst-1", Map.of(
                "maxRetries", JSON.getNodeFactory().numberNode(2),
                "timezone", JSON.getNodeFactory().nullNode()), "staff-1");

        ArgumentCaptor<Consumer<ObjectNode>> change = ArgumentCaptor.forClass(Consumer.class);
        verify(mutator).update(eq("inst-1"), change.capture(), any(InstituteSettingWriter.Actor.class));
        ObjectNode stored = data("{\"maxRetries\":3,\"timezone\":\"Asia/Dubai\",\"provider\":\"AAVTAAR\",\"uiOnly\":1}");
        change.getValue().accept(stored);
        assertEquals(2, stored.get("maxRetries").asInt());
        assertFalse(stored.has("timezone"), "null removes the field so its default applies");
        assertEquals("AAVTAAR", stored.get("provider").asText());
        assertEquals(1, stored.get("uiOnly").asInt(), "fields the server does not model are kept");
        verifyNoInteractions(queue);

        service.update("inst-1", Map.of("maxCallsPerDay", JSON.getNodeFactory().numberNode(25000)), "staff-1");
        verify(queue).releaseDailyCapHold("inst-1", AiCallQueueDrainJob.DAILY_CAP_HOLD_REASON);
    }

    @Test
    void unknownFieldsAndEmptyEditsAreRefused() {
        AiCallingSettingsAdminService service = new AiCallingSettingsAdminService(
                mock(AiCallingSettingsMutator.class), mock(InstituteRepository.class), mock(AiVoiceProviderRegistry.class),
                mock(AiCallQueueItemRepository.class));
        assertThrows(VacademyException.class, () -> service.update("inst-1", Map.of(), "s"));
        assertThrows(VacademyException.class, () -> service.update("inst-1",
                Map.of("billing", JSON.getNodeFactory().numberNode(1)), "s"));
    }

    @Test
    void aValueTheCallPathsCannotReadIsRefused() throws Exception {
        // Would make AiCallingSettingsService fall back to defaults: enabled=false.
        assertThrows(VacademyException.class, () -> AiCallingSettingsAdminService.validate(
                data("{\"maxRetries\":\"lots\"}"), Set.of("maxRetries"), PROVIDERS));
        assertThrows(VacademyException.class, () -> AiCallingSettingsAdminService.validate(
                data("{\"timezone\":\"Mars/Base\"}"), Set.of("timezone"), PROVIDERS));
        assertThrows(VacademyException.class, () -> AiCallingSettingsAdminService.validate(
                data("{\"callingShifts\":[{\"start\":\"9\",\"end\":\"21:00\"}]}"), Set.of("callingShifts"), PROVIDERS));
        assertThrows(VacademyException.class, () -> AiCallingSettingsAdminService.validate(
                data("{\"provider\":\"NOPE\"}"), Set.of("provider"), PROVIDERS));
        assertThrows(VacademyException.class, () -> AiCallingSettingsAdminService.validate(
                data("{\"maxCallsPerDayPerLead\":0}"), Set.of("maxCallsPerDayPerLead"), PROVIDERS));
        assertThrows(VacademyException.class, () -> AiCallingSettingsAdminService.validate(
                data("{\"callbackNoTimeDelayMinutes\":-1}"), Set.of("callbackNoTimeDelayMinutes"), PROVIDERS));
        assertThrows(VacademyException.class, () -> AiCallingSettingsAdminService.validate(
                data("{\"campaigns\":[{\"name\":\"x\"}]}"), Set.of("campaigns"), PROVIDERS));
    }

    @Test
    void anOddStoredValueDoesNotBlockAnUnrelatedEdit() throws Exception {
        JsonNode d = data("{\"provider\":\"RETIRED_PROVIDER\",\"maxRetries\":2,"
                + "\"callingShifts\":[{\"start\":\"09:00\",\"end\":\"18:30\"}],\"timezone\":\"Asia/Kolkata\"}");
        assertDoesNotThrow(() -> AiCallingSettingsAdminService.validate(
                (ObjectNode) d, Set.of("maxRetries", "callingShifts", "timezone"), PROVIDERS));
    }
}
