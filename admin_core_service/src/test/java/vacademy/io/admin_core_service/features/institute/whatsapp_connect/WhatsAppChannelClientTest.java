package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppChannelClient.Claim;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** An unclear answer is never read as "free". */
class WhatsAppChannelClientTest {

    private final InternalClientUtils internal = mock(InternalClientUtils.class);
    private final WhatsAppChannelClient client = new WhatsAppChannelClient(internal, "http://n", "admin");

    private org.mockito.stubbing.OngoingStubbing<ResponseEntity<String>> call() {
        return when(internal.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()));
    }

    @Test
    void claimAnswers() {
        call().thenReturn(ResponseEntity.ok("{\"created\":true}"));
        assertThat(client.claim("1", "i", "d")).isEqualTo(Claim.NEW);
        call().thenReturn(ResponseEntity.ok("{\"created\":false}"));
        assertThat(client.claim("1", "i", "d")).isEqualTo(Claim.ALREADY_OURS);
        call().thenThrow(new HttpClientErrorException(HttpStatus.CONFLICT));
        assertThat(client.claim("1", "i", "d")).isEqualTo(Claim.IN_USE_ELSEWHERE);
        org.mockito.Mockito.reset(internal);
        call().thenThrow(HttpClientErrorException.create(HttpStatus.CONFLICT, "", new org.springframework.http.HttpHeaders(),
                "{\"code\":\"OLD_NUMBER_ON_RECORD\"}".getBytes(), null));
        assertThat(client.claim("1", "i", "d")).isEqualTo(Claim.OLD_NUMBER_ON_RECORD);
    }

    @Test
    void unclearAnswersAreErrors() {
        call().thenThrow(new HttpClientErrorException(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.claim("1", "i", "d")).isInstanceOf(IllegalStateException.class);
        assertThat(client.release("1", "i")).isFalse();
    }

    @Test
    void inUseMustBeAPlainYesOrNo() {
        call().thenReturn(ResponseEntity.ok("{\"in_use\":true}"));
        assertThat(client.anyInUse(List.of("1"))).isTrue();
        call().thenReturn(ResponseEntity.ok("{}"));
        assertThatThrownBy(() -> client.anyInUse(List.of("1"))).isInstanceOf(IllegalStateException.class);
    }
}
