package vacademy.io.notification_service.features.chatbot_flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.notification_service.config.StaffScreenGuard;
import vacademy.io.notification_service.features.chatbot_flow.controller.WhatsAppInboxController;
import vacademy.io.notification_service.features.chatbot_flow.inbox.InboxLeadClient;
import vacademy.io.notification_service.features.chatbot_flow.inbox.InboxLeadPhones;
import vacademy.io.notification_service.features.chatbot_flow.security.ChatbotItemOwner;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotEscalationService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppInboundMediaService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppInboxService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The Inbox's lead filters and name search, from the request to the call it makes to admin_core. */
class InboxLeadFilterControllerTest {

    private WhatsAppInboxService inbox;
    private MockRestServiceServer adminCore;
    private WhatsAppInboxController controller;
    private MockHttpServletRequest caller;

    @BeforeEach
    void setUp() {
        inbox = mock(WhatsAppInboxService.class);
        RestTemplate rest = new RestTemplate();
        adminCore = MockRestServiceServer.createServer(rest);
        InboxLeadClient client = new InboxLeadClient(rest);
        ReflectionTestUtils.setField(client, "adminCoreServiceBaseUrl", "http://admin");
        controller = new WhatsAppInboxController(mock(StaffScreenGuard.class), mock(ChatbotItemOwner.class), inbox,
                mock(ChatbotEscalationService.class), mock(WhatsAppInboundMediaService.class), client);
        caller = new MockHttpServletRequest();
        caller.addHeader(HttpHeaders.AUTHORIZATION, "Bearer theirs");
        caller.addHeader("clientId", "inst");
    }

    private void list(String tiers, Boolean notMarked) {
        controller.getConversations("inst", 0, 30, "UNANSWERED", tiers, notMarked, null, null, null, null, caller);
    }

    @Test
    @DisplayName("a lead filter is asked with the caller's own token and narrows the list")
    void filterCarriesTheCallersToken() {
        adminCore.expect(requestTo("http://admin/admin-core-service/v1/inbox-leads/phones"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer theirs"))
                .andExpect(header("clientId", "inst"))
                .andExpect(jsonPath("$.institute_id").value("inst"))
                .andExpect(jsonPath("$.tiers[1]").value("WARM"))
                .andRespond(withSuccess("{\"mode\":\"INCLUDE\",\"last10s\":[\"9000000001\"],\"truncated\":false}",
                        MediaType.APPLICATION_JSON));

        list("HOT, WARM", null);

        adminCore.verify();
        verify(inbox).getConversations("inst", 0, 30, "UNANSWERED",
                new InboxLeadPhones("INCLUDE", List.of("9000000001"), false));
    }

    @Test
    @DisplayName("no lead filter: admin_core is not asked")
    void withoutAFilterNothingIsAsked() {
        list(" ", false);
        verify(inbox).getConversations("inst", 0, 30, "UNANSWERED", null);
    }

    @Test
    @DisplayName("a filter that cannot be answered fails, it never shows every chat")
    void aFailedFilterIsNotEveryChat() {
        adminCore.expect(requestTo("http://admin/admin-core-service/v1/inbox-leads/phones")).andRespond(withServerError());
        assertThatThrownBy(() -> list(null, true)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(502));
        verify(inbox, never()).getConversations(anyString(), anyInt(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("search by name still works when admin_core is away, and a number does not ask it")
    void searchKeepsWorking() {
        adminCore.expect(requestTo("http://admin/admin-core-service/v1/inbox-leads/phones")).andRespond(withServerError());
        controller.searchConversations("inst", "riya", caller);
        verify(inbox).searchConversations(eq("inst"), eq("riya"), eq(null));
        controller.searchConversations("inst", "98765", caller);
        verify(inbox).searchConversations(eq("inst"), eq("98765"), eq(null));
    }
}
