package vacademy.io.auth_service.feature.login_sessions.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IpLocationLookupNetworkNameTest {

    @Test
    void providerNamesLoseTheirLegalForm() {
        assertThat(IpLocationLookup.cleanNetworkName("Reliance Jio Infocomm Limited")).isEqualTo("Reliance Jio");
        assertThat(IpLocationLookup.cleanNetworkName("Vodafone Idea Ltd. (VIL)")).isEqualTo("Vodafone Idea");
        assertThat(IpLocationLookup.cleanNetworkName("Bharti Airtel Ltd.")).isEqualTo("Bharti Airtel");
        assertThat(IpLocationLookup.cleanNetworkName("AIRNAT IT SOLUTIONS PVT LTD")).isEqualTo("AIRNAT IT SOLUTIONS");
        assertThat(IpLocationLookup.cleanNetworkName("Google LLC")).isEqualTo("Google");
    }

    @Test
    void aOneWordNameIsKept() {
        assertThat(IpLocationLookup.cleanNetworkName("Limited")).isEqualTo("Limited");
        assertThat(IpLocationLookup.cleanNetworkName("  ACT  ")).isEqualTo("ACT");
    }
}
