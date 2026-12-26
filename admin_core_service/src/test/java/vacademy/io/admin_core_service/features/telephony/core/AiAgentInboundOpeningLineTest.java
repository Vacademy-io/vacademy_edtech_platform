package vacademy.io.admin_core_service.features.telephony.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.telephony.core.dto.AiAgentDTO;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiAgent;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiAgentRepository;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Opening line for incoming calls (V869): kept on omission, cleared on blank, trimmed, returned. */
class AiAgentInboundOpeningLineTest {

    private AiAgentService service;
    private AiAgent stored;

    @BeforeEach
    void setUp() {
        AiAgentRepository repo = mock(AiAgentRepository.class);
        service = new AiAgentService(repo, mock(AiAgentSpeechWarmer.class),
                mock(AiCallQueueItemRepository.class), mock(AiCallingSettingsMutator.class));
        stored = AiAgent.builder().id("a-1").instituteId("inst-1").name("Riya").enabled(true)
                .direction("OUTBOUND").ttsModel("google").voice("hi-IN-Chirp3-HD-Achird")
                .openingLine("Hi, Riya here.").inboundOpeningLine("Thank you for calling, Riya here.")
                .build();
        when(repo.findByIdAndInstituteId("a-1", "inst-1")).thenReturn(Optional.of(stored));
        when(repo.save(any(AiAgent.class))).thenAnswer(i -> i.getArgument(0));
    }

    private static AiAgentDTO.AiAgentDTOBuilder dto() {
        return AiAgentDTO.builder().id("a-1").instituteId("inst-1").name("Riya").enabled(true)
                .systemPrompt("You are Riya.").openingLine("Hi, Riya here.");
    }

    @Test
    void aClientThatOmitsTheFieldKeepsTheStoredLine() throws Exception {
        // As it arrives from an older dashboard: the key is not in the JSON at all.
        AiAgentDTO older = new ObjectMapper().readValue(
                "{\"id\":\"a-1\",\"instituteId\":\"inst-1\",\"name\":\"Riya\",\"openingLine\":\"Hello.\"}",
                AiAgentDTO.class);
        AiAgentDTO out = service.saveWithResult(older).agent();
        assertEquals("Hello.", stored.getOpeningLine());
        assertEquals("Thank you for calling, Riya here.", stored.getInboundOpeningLine());
        assertEquals("Thank you for calling, Riya here.", out.getInboundOpeningLine());
    }

    @Test
    void aBlankClearsIt() {
        AiAgentDTO out = service.saveWithResult(dto().inboundOpeningLine("  ").build()).agent();
        assertNull(stored.getInboundOpeningLine());
        assertNull(out.getInboundOpeningLine());
        assertEquals("Hi, Riya here.", stored.getOpeningLine());
    }

    @Test
    void aNewValueIsTrimmedStoredAndReturned() {
        AiAgentDTO out = service.saveWithResult(dto().inboundOpeningLine("  You have reached Riya.  ").build()).agent();
        assertEquals("You have reached Riya.", stored.getInboundOpeningLine());
        assertEquals("You have reached Riya.", out.getInboundOpeningLine());
    }
}
