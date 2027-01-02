package vacademy.io.notification_service.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.chatbot_flow.security.ChatbotItemOwner;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotFlowCrudService;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotFlowMigrationService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppInboxService;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The WhatsApp inbox is for staff of the institute it names. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StaffScreenRoutesTest {

    private static final String INBOX = "/notification-service/v1/inbox";

    @Autowired private MockMvc mockMvc;
    @MockBean private WhatsAppInboxService inboxService;
    @MockBean private ChatbotItemOwner itemOwner;
    @MockBean private ChatbotFlowCrudService crudService;
    @MockBean private ChatbotFlowMigrationService migrationService;

    private static RequestPostProcessor signedIn(String clientId, String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1@example.com");
        dto.setAuthorities(List.of(roles));
        CustomUserDetails principal = new CustomUserDetails(dto);
        return request -> {
            request.addHeader("clientId", clientId);
            return user(principal).postProcessRequest(request);
        };
    }

    @Test
    void learnerIsRefused() throws Exception {
        mockMvc.perform(get(INBOX + "/conversations").param("instituteId", "INST_1").with(signedIn("INST_1", "STUDENT")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(inboxService);
    }

    @Test
    void staffOfAnotherInstituteIsRefused() throws Exception {
        mockMvc.perform(get(INBOX + "/conversations").param("instituteId", "INST_2").with(signedIn("INST_1", "ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(INBOX + "/send").with(signedIn("INST_1", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"919999999999\",\"text\":\"hi\",\"instituteId\":\"INST_2\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(inboxService);
    }

    @Test
    void staffOfTheInstituteGetsThrough() throws Exception {
        when(inboxService.getConversations(anyString(), anyInt(), anyInt(), any())).thenReturn(null);
        mockMvc.perform(get(INBOX + "/conversations").param("instituteId", "INST_1").with(signedIn("INST_1", "TEACHER")))
                .andExpect(status().isOk());
    }

    @Test
    void flowOfAnotherInstituteIsRefusedById() throws Exception {
        when(itemOwner.flow("F2")).thenReturn("INST_2");
        when(itemOwner.flow("F1")).thenReturn("INST_1");
        mockMvc.perform(get("/notification-service/v1/chatbot-flow/F2").with(signedIn("INST_1", "ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/notification-service/v1/chatbot-flow/F2").with(signedIn("INST_1", "ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(crudService);
        mockMvc.perform(get("/notification-service/v1/chatbot-flow/F1").with(signedIn("INST_1", "ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void sendersAreVerifiedByStaffOfTheInstitute() throws Exception {
        String verify = "/notification-service/v1/email-verification/INST_1/verify";
        for (RequestPostProcessor other : List.of(signedIn("INST_1", "STUDENT"), signedIn("INST_2", "ADMIN"))) {
            mockMvc.perform(post(verify).with(other).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/notification-service/v1/email-verification/enabled").with(signedIn("INST_1", "ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void platformMigrationIsNotForInstituteStaff() throws Exception {
        mockMvc.perform(post("/notification-service/v1/chatbot-flow/migrate-legacy").with(signedIn("INST_1", "ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(migrationService);
    }
}
