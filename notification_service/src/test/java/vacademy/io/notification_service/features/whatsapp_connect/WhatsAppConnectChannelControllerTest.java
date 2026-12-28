package vacademy.io.notification_service.features.whatsapp_connect;

import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.CombotMessageProvider;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier;
import vacademy.io.notification_service.features.whatsapp_connect.WhatsAppConnectChannelController.ChannelRequest;
import vacademy.io.notification_service.features.whatsapp_connect.WhatsAppConnectChannelController.InUseRequest;
import vacademy.io.notification_service.institute.InstituteInternalService;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A number has one owner, and only its owner can let it go. */
class WhatsAppConnectChannelControllerTest {

    private final ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
    private final CombotMessageProvider provider = mock(CombotMessageProvider.class);
    private final WhatsAppConnectChannelController controller = new WhatsAppConnectChannelController(repo,
            mock(WebhookSignatureVerifier.class), provider, mock(InstituteInternalService.class));

    private static ChannelRequest request(String institute) {
        return new ChannelRequest("CH", institute, "+91 1");
    }

    private void ownedBy(String institute) {
        ChannelToInstituteMapping mapping = row("CH", institute, null);
        when(repo.findById("CH")).thenReturn(Optional.of(mapping));
    }

    /** One row in the table, seen by every query of the repository. */
    private ChannelToInstituteMapping row(String channel, String institute, String number) {
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setChannelId(channel);
        mapping.setInstituteId(institute);
        mapping.setDisplayChannelNumber(number);
        when(repo.findAll()).thenReturn(List.of(mapping));
        when(repo.findAllByInstituteId(institute)).thenReturn(List.of(mapping));
        return mapping;
    }

    @Test
    void theSameNumberUnderAnotherIdIsInUse() {
        ChannelRequest wanted = new ChannelRequest("CH", "I1", "+91 90000 00001");
        for (String[] other : new String[][]{{"919000000001", null}, {"77", "+91-9000000001"}, {"9000000001", null}}) {
            row(other[0], "I2", other[1]);
            assertThat(controller.claim(wanted).getBody()).as(other[0]).containsEntry("code", "NUMBER_IN_USE");
        }
        row("919000000002", "I2", null);
        assertThat(controller.claim(wanted).getBody()).containsEntry("created", true);
    }

    @Test
    void anEarlierNumberOfTheInstituteIsNotLeftBesideTheNewOne() {
        row("919000000009", "I1", null);
        assertThat(controller.claim(request("I1")).getBody()).containsEntry("code", "OLD_NUMBER_ON_RECORD");
        verify(repo, never()).save(any());
    }

    @Test
    void aFreeNumberIsClaimed() {
        when(repo.findById("CH")).thenReturn(Optional.empty());
        assertThat(controller.claim(request("I1")).getBody()).containsEntry("created", true);
        verify(repo).save(any());
    }

    @Test
    void anotherInstitutesNumberIsNeitherTakenNorReleased() {
        ownedBy("I2");
        assertThat(controller.claim(request("I1")).getStatusCode().value()).isEqualTo(409);
        assertThat(controller.release(request("I1")).getBody()).containsEntry("released", false);
        verify(repo, never()).save(any());
        verify(repo, never()).delete(any());
    }

    @Test
    void theOwnerKeepsAndReleasesIt() {
        ownedBy("I1");
        assertThat(controller.claim(request("I1")).getBody()).containsEntry("created", false);
        assertThat(controller.release(request("I1")).getBody()).containsEntry("released", true);
        verify(repo).delete(any());
        verify(provider).evictConfig("I1");
    }

    @Test
    void inUseLooksAtEveryNumber() {
        when(repo.findAllById(List.of("A", "B"))).thenReturn(List.of(new ChannelToInstituteMapping()));
        assertThat(controller.inUse(new InUseRequest(List.of("A", "B"))).getBody()).containsEntry("in_use", true);
        assertThat(controller.inUse(new InUseRequest(List.of("C"))).getBody()).containsEntry("in_use", false);
        assertThat(controller.inUse(new InUseRequest(null)).getStatusCode().value()).isEqualTo(400);
        assertThat(controller.claim(new ChannelRequest(" ", "I1", null)).getStatusCode().value()).isEqualTo(400);
    }
}
