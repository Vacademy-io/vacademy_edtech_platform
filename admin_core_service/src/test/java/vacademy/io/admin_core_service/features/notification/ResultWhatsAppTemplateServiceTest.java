package vacademy.io.admin_core_service.features.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.engagement.client.EngagementInternalClients;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.notification.service.ResultWhatsAppTemplateService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ResultWhatsAppTemplateServiceTest {

    private static final String INSTITUTE = "inst-1";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock
    private EngagementInternalClients notificationClient;
    @Mock
    private TemplateRepository templates;
    @InjectMocks
    private ResultWhatsAppTemplateService service;

    private static JsonNode builderTemplate(String status, String headerType) throws Exception {
        return JSON.readTree("{\"id\":\"wa-1\",\"name\":\"result_report\",\"status\":\"" + status + "\","
                + "\"headerType\":\"" + headerType + "\",\"category\":\"UTILITY\","
                + "\"bodyText\":\"Hi {{1}}, your {{2}} result is out.\","
                + "\"bodyVariableNames\":[\"first_name\",\"assessment_name\"]}");
    }

    @Test
    void createsTheRowForAnApprovedDocumentTemplate() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(builderTemplate("APPROVED", "DOCUMENT"));
        when(templates.findByInstituteIdAndName(INSTITUTE, "result_report")).thenReturn(Optional.empty());
        when(templates.save(any(Template.class))).thenAnswer(inv -> inv.getArgument(0));

        Template row = service.adopt(INSTITUTE, "result_report", null);

        assertEquals("WHATSAPP", row.getType());
        assertEquals("META", row.getVendorId());
        assertEquals(INSTITUTE, row.getInstituteId());
        assertEquals("result_report", row.getName());
        assertEquals("{\"language_code\":\"en\",\"header_type\":\"DOCUMENT\"}", row.getSettingJson());
        assertEquals("[\"first_name\",\"assessment_name\"]", row.getDynamicParameters());
        assertEquals("ACTIVE", row.getStatus());
        assertEquals("UTILITY", row.getTemplateCategory());
    }

    @Test
    void refreshesAnExistingWhatsAppRow() throws Exception {
        Template existing = Template.builder().id("t-1").type("WHATSAPP").instituteId(INSTITUTE)
                .name("result_report").status("INACTIVE").settingJson("{\"language_code\":\"en\"}").build();
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "hi"))
                .thenReturn(builderTemplate("APPROVED", "DOCUMENT"));
        when(templates.findByInstituteIdAndName(INSTITUTE, "result_report")).thenReturn(Optional.of(existing));
        when(templates.save(any(Template.class))).thenAnswer(inv -> inv.getArgument(0));

        Template row = service.adopt(INSTITUTE, "result_report", "hi");

        assertSame(existing, row);
        assertEquals("t-1", row.getId());
        assertEquals("ACTIVE", row.getStatus());
        assertEquals("{\"language_code\":\"hi\",\"header_type\":\"DOCUMENT\"}", row.getSettingJson());
    }

    @Test
    void refusesATemplateThatIsNotApproved() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(builderTemplate("PENDING", "DOCUMENT"));

        VacademyException e = assertThrows(VacademyException.class,
                () -> service.adopt(INSTITUTE, "result_report", "en"));
        assertTrue(e.getMessage().contains("PENDING"));
        verify(templates, never()).save(any());
    }

    @Test
    void refusesATemplateWithoutADocumentHeader() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(builderTemplate("APPROVED", "NONE"));

        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "result_report", "en"));
        verify(templates, never()).save(any());
    }

    @Test
    void parentTemplatesMayBeTextOnly() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(builderTemplate("APPROVED", "NONE"));
        when(templates.findByInstituteIdAndName(INSTITUTE, "result_report")).thenReturn(Optional.empty());
        when(templates.save(any(Template.class))).thenAnswer(inv -> inv.getArgument(0));

        Template row = service.adopt(INSTITUTE, "result_report", "en", true);

        assertEquals("{\"language_code\":\"en\",\"header_type\":\"NONE\"}", row.getSettingJson());
    }

    @Test
    void parentTemplatesStillRefuseAnImageHeader() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(builderTemplate("APPROVED", "IMAGE"));

        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "result_report", "en", true));
        verify(templates, never()).save(any());
    }

    @Test
    void parentTemplatesRefuseAVariableInATextHeader() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(JSON.readTree("{\"id\":\"wa-1\",\"status\":\"APPROVED\",\"headerType\":\"TEXT\","
                        + "\"headerText\":\"Result for {{1}}\",\"bodyText\":\"Hi\"}"));

        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "result_report", "en", true));
        verify(templates, never()).save(any());
    }

    @Test
    void refusesAMissingTemplate() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(JSON.readTree("{}"));

        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "result_report", "en"));
        verify(templates, never()).save(any());
    }

    @Test
    void refusesANameTakenByAnEmailTemplate() throws Exception {
        when(notificationClient.getWhatsAppTemplateByName(INSTITUTE, "result_report", "en"))
                .thenReturn(builderTemplate("APPROVED", "DOCUMENT"));
        when(templates.findByInstituteIdAndName(INSTITUTE, "result_report"))
                .thenReturn(Optional.of(Template.builder().type("EMAIL").name("result_report").build()));

        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "result_report", "en"));
        verify(templates, never()).save(any());
    }

    @Test
    void refusesNamesAndLanguagesThatAreNotMetaShaped() {
        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "Result Report", "en"));
        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "result_report&x=1", "en"));
        assertThrows(VacademyException.class, () -> service.adopt(INSTITUTE, "result_report", "en&x=1"));
        verifyNoInteractions(notificationClient, templates);
    }
}
