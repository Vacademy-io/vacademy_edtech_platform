package vacademy.io.notification_service.features.combot.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.notification_service.features.announcements.security.InternalClientGuard;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotMessagingService;
import vacademy.io.notification_service.features.combot.service.MessageFilterChannelGuard;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CombotMessagingControllerTest {

    private static final String BASE = "/notification-service/v1/combot/";

    private final CombotMessagingService service = mock(CombotMessagingService.class);
    private final ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
    private final MessageFilterChannelGuard channelGuard =
            new MessageFilterChannelGuard(mock(ChannelToInstituteMappingRepository.class), "log");
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new CombotMessagingController(service, new InternalClientGuard(clients), channelGuard)).build();

    private static MockHttpServletRequestBuilder call(String route) {
        return post(BASE + route).contentType(MediaType.APPLICATION_JSON).content("{}");
    }

    @Test
    void sendingAndPhoneListsNeedOneOfOurServices() throws Exception {
        for (String route : new String[]{"send-template", "filter-inactive-phones"}) {
            mvc.perform(call(route)).andExpect(status().isUnauthorized());
            mvc.perform(call(route).header("clientName", "admin_core_service").header("Signature", "wrong"))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
    }

    @Test
    void ourServicesStillGetThrough() throws Exception {
        when(clients.validateClient("admin_core_service", "right")).thenReturn(true);
        for (String route : new String[]{"send-template", "filter-inactive-phones"}) {
            mvc.perform(call(route).header("clientName", "admin_core_service").header("Signature", "right"))
                    .andExpect(status().isOk());
        }
        verify(service).sendTemplateMessage(any());
        verify(service).findInactivePhones(any());
    }

    private static final String[] FILTERS = {"filter-adjacent-sequence", "filter-inactive-users", "filter-users-by-messages"};

    private MockMvc filtersIn(String mode) {
        CombotMessagingController controller =
                new CombotMessagingController(service, new InternalClientGuard(clients), channelGuard);
        ReflectionTestUtils.setField(controller, "filtersMode", mode);
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void userFiltersOnlyNoteUnsignedCallersInLogMode() throws Exception {
        MockMvc logMode = filtersIn("log");
        for (String route : FILTERS) {
            logMode.perform(call(route)).andExpect(status().isOk());
        }
    }

    @Test
    void userFiltersNeedOneOfOurServicesWhenEnforced() throws Exception {
        MockMvc enforced = filtersIn("enforce");
        for (String route : FILTERS) {
            enforced.perform(call(route)).andExpect(status().isUnauthorized());
            enforced.perform(call(route).header("clientName", "admin_core_service").header("Signature", "wrong"))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
        when(clients.validateClient("admin_core_service", "right")).thenReturn(true);
        for (String route : FILTERS) {
            enforced.perform(call(route).header("clientName", "admin_core_service").header("Signature", "right"))
                    .andExpect(status().isOk());
        }
        verify(service).filterUsersByStrictSequence(any());
        verify(service).findInactiveUsers(any());
        verify(service).findUsersByAllMessages(any());
    }
}
