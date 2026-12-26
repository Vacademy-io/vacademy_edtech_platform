package vacademy.io.admin_core_service.features.live_session.provider.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderConfigDisplayTest {

    @ParameterizedTest
    @ValueSource(strings = {"clientSecret", "accessToken", "refreshToken", "clientSecretEnc", "accessTokenEnc",
            "refreshTokenEnc", "apiKey", "apiSecret", "password", "sdkSecret", "webhookSecretToken"})
    void aSecretFieldIsNotShown(String field) {
        assertThat(LiveSessionProviderService.holdsSecret(field)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"clientId", "accountId", "email", "enabled", "status", "domain", "provider",
            "organizationId", "zsoid", "region"})
    void otherFieldsStay(String field) {
        assertThat(LiveSessionProviderService.holdsSecret(field)).isFalse();
    }
}
