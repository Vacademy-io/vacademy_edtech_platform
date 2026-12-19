package vacademy.io.notification_service.features.whatsapp_calling.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WhatsAppCallAiHandoffTest {

    private static final String BODY = "{\"entry\":[]}";
    private final ObjectMapper om = new ObjectMapper();
    private final InstituteInternalService institutes = mock(InstituteInternalService.class);
    private final InternalClientUtils internal = mock(InternalClientUtils.class);
    private final WhatsAppCallAiHandoff handoff = new WhatsAppCallAiHandoff(institutes, internal, om);
    private JsonNode metadata;
    private JsonNode call;

    @BeforeEach
    void setUp() throws Exception {
        ReflectionTestUtils.setField(handoff, "adminCoreServiceUrl", "http://core");
        ReflectionTestUtils.setField(handoff, "clientName", "notification_service");
        savedSecret("secret");
        metadata = om.readTree("{\"phone_number_id\":\"pn\",\"display_phone_number\":\"919755500000\"}");
        call = om.readTree("{\"id\":\"wacid.1\",\"from\":\"919876543210\",\"session\":{\"sdp\":\"v=0\"}}");
        when(internal.makeHmacRequest(any(), any(), any(), any(), any()))
                .thenReturn(ResponseEntity.ok("{\"answering\":true}"));
    }

    private void savedSecret(String secret) {
        when(institutes.getInstituteByInstituteIdCached("inst")).thenReturn(InstituteInfoDTO.builder().setting(
                "{\"setting\":{\"WHATSAPP_SETTING\":{\"data\":{\"UTILITY_WHATSAPP\":{\"meta\":{\"app_secret\":\""
                        + secret + "\"}}}}}}").build());
    }

    private static WhatsAppCallAiHandoff.Signed signed(String body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(), "HmacSHA256"));
        return new WhatsAppCallAiHandoff.Signed(body, "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSignedCallIsOfferedToTheAi() throws Exception {
        assertTrue(handoff.offer("inst", signed(BODY, "secret"), metadata, call));
        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(internal).makeHmacRequest(eq("notification_service"), eq("POST"), eq("http://core"),
                eq("/admin-core-service/internal/whatsapp-call/event"), body.capture());
        Map<String, Object> b = (Map<String, Object>) body.getValue();
        assertEquals("connect", b.get("event"));
        assertEquals("wacid.1", b.get("callId"));
        assertEquals("pn", b.get("phoneNumberId"));
        assertEquals("v=0", b.get("sdp"));
    }

    @Test
    void withoutAGoodSignatureTheAiNeverHearsOfIt() throws Exception {
        assertFalse(handoff.offer("inst", null, metadata, call));
        assertFalse(handoff.offer("inst", new WhatsAppCallAiHandoff.Signed(BODY, null), metadata, call));
        assertFalse(handoff.offer("inst", signed(BODY, "another app's secret"), metadata, call));
        assertFalse(handoff.offer("inst", new WhatsAppCallAiHandoff.Signed("{\"entry\":[1]}",
                signed(BODY, "secret").signature()), metadata, call));
        savedSecret("");
        assertFalse(handoff.offer("inst", signed(BODY, "secret"), metadata, call));
        verifyNoInteractions(internal);
    }

    @Test
    void anInstituteWithoutAiAnsweringOrAnUnreachableAdminCoreLeavesTheCallRinging() throws Exception {
        when(internal.makeHmacRequest(any(), any(), any(), any(), any()))
                .thenReturn(ResponseEntity.ok("{\"answering\":false}"));
        assertFalse(handoff.offer("inst", signed(BODY, "secret"), metadata, call));
        when(internal.makeHmacRequest(any(), any(), any(), any(), any())).thenThrow(new RuntimeException("down"));
        assertFalse(handoff.offer("inst", signed(BODY, "secret"), metadata, call));
    }
}
