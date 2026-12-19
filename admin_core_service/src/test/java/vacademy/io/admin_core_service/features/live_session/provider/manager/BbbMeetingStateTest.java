package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.provider.entity.BbbServerPool;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbMeetingManager.MeetingState;
import vacademy.io.admin_core_service.features.live_session.provider.repository.LiveSessionProviderConfigRepository;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbActivenessTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbCameraBackgroundService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbServerRouter;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A refused or failed check is UNKNOWN, never "the class is not running". */
class BbbMeetingStateTest {

    private static BbbMeetingManager managerAnswering(Mono<ClientResponse> answer) {
        BbbServerRouter router = mock(BbbServerRouter.class);
        when(router.getServer("srv-1")).thenReturn(BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build());
        return new BbbMeetingManager(new ObjectMapper(), mock(LiveSessionProviderConfigRepository.class),
                WebClient.builder().exchangeFunction(request -> answer), mock(InstituteRepository.class),
                mock(MediaService.class), router, mock(BbbActivenessTokenService.class),
                mock(BbbMediaUploadTokenService.class), mock(BbbCameraBackgroundService.class));
    }

    private static MeetingState stateFor(String xml) {
        return managerAnswering(Mono.just(ClientResponse.create(HttpStatus.OK).body(xml).build()))
                .getMeetingState("meet-1", null, "srv-1");
    }

    @Test
    @DisplayName("BBB's own answer decides running or not running")
    void answered() {
        assertEquals(MeetingState.RUNNING,
                stateFor("<response><returncode>SUCCESS</returncode><running>true</running></response>"));
        assertEquals(MeetingState.NOT_RUNNING,
                stateFor("<response><returncode>SUCCESS</returncode><running>false</running></response>"));
    }

    @Test
    @DisplayName("wrong secret: BBB refuses the request, so the state is unknown")
    void refused() {
        assertEquals(MeetingState.UNKNOWN, stateFor("<response><returncode>FAILED</returncode>"
                + "<messageKey>checksumError</messageKey></response>"));
    }

    @Test
    @DisplayName("server unreachable: unknown, and isMeetingRunning stays false")
    void unreachable() {
        BbbMeetingManager manager = managerAnswering(Mono.error(new java.net.ConnectException("refused")));
        assertEquals(MeetingState.UNKNOWN, manager.getMeetingState("meet-1", null, "srv-1"));
        assertFalse(manager.isMeetingRunning("meet-1", null, "srv-1"));
    }
}
