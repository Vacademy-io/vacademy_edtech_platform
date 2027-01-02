package vacademy.io.notification_service.institute;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Saving an institute's email settings: the EMAIL_SETTING part is sent, and none of it is logged. */
class InstituteSettingsSaveTest {

    private static final String SETTINGS = """
            {"setting":{"WHATSAPP_SETTING":{"data":{"accessToken":"kestrel-42"}},
             "EMAIL_SETTING":{"data":{"UTILITY_EMAIL":{"password":"kestrel-42","from":"a@example.com"}}}}}""";

    private final InternalClientUtils client = mock(InternalClientUtils.class);
    private final InstituteInternalService service = new InstituteInternalService();
    private final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(InstituteInternalService.class);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "internalClientUtils", client);
        ReflectionTestUtils.setField(service, "clientName", "notification_service");
        ReflectionTestUtils.setField(service, "adminCoreServerBaseUrl", "http://admin-core");
        log.start();
        logger.addAppender(log);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(log);
    }

    private org.mockito.stubbing.OngoingStubbing<ResponseEntity<String>> onSave() {
        return when(client.makeHmacRequest(anyString(), eq("POST"), anyString(), contains("save-setting"), any()));
    }

    private void assertNothingSecretLogged() {
        for (ILoggingEvent event : log.list) {
            assertFalse(event.getFormattedMessage().contains("kestrel"), event.getFormattedMessage());
            if (event.getThrowableProxy() != null) {
                assertFalse(ThrowableProxyUtil.asString(event.getThrowableProxy()).contains("kestrel"));
            }
        }
    }

    @Test
    void sendsOnlyTheEmailSetting() throws Exception {
        onSave().thenReturn(ResponseEntity.ok(SETTINGS));

        assertTrue(service.updateInstituteSettings("inst-1", SETTINGS));

        ArgumentCaptor<Object> body = ArgumentCaptor.forClass(Object.class);
        verify(client).makeHmacRequest(anyString(), eq("POST"), anyString(),
                eq("/admin-core-service/institute/setting/v1/save-setting?instituteId=inst-1&settingKey=EMAIL_SETTING"),
                body.capture());
        JsonNode sent = new ObjectMapper().readTree((String) body.getValue());
        assertEquals("Email Setting", sent.path("setting_name").asText());
        assertEquals("a@example.com", sent.path("setting_data").path("UTILITY_EMAIL").path("from").asText());
        assertFalse(sent.toString().contains("accessToken"));
        assertNothingSecretLogged();
    }

    @Test
    void aRefusedSaveIsReportedWithoutItsContent() {
        onSave().thenThrow(HttpClientErrorException.create(HttpStatus.FORBIDDEN, "no " + SETTINGS, HttpHeaders.EMPTY,
                SETTINGS.getBytes(), null));
        assertFalse(service.updateInstituteSettings("inst-1", SETTINGS));

        onSave().thenReturn(ResponseEntity.status(500).body(SETTINGS));
        assertFalse(service.updateInstituteSettings("inst-1", SETTINGS));

        assertEquals(2, log.list.size());
        assertNothingSecretLogged();
    }

    @Test
    void brokenOrIncompleteSettingsAreNotSentOrLogged() {
        assertFalse(service.updateInstituteSettings("inst-1", "{\"setting\":{\"OTHER\":\"kestrel\"}}"));
        assertFalse(service.updateInstituteSettings("inst-1", "kestrel{"));
        verifyNoInteractions(client);
        assertNothingSecretLogged();
    }
}
