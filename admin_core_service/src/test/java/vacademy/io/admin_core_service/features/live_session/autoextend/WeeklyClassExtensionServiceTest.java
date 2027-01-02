package vacademy.io.admin_core_service.features.live_session.autoextend;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WeeklyClassExtensionServiceTest {

    private static int months(String data) throws Exception {
        return WeeklyClassExtensionService.monthsAhead(
                "{\"setting\":{\"LIVE_SESSION_SETTING\":{\"data\":" + data + "}}}");
    }

    @Test
    void offUntilSwitchedOnAndSixMonthsUnlessAnotherLengthIsSet() throws Exception {
        assertThat(months("{}")).isZero();
        assertThat(months("{\"autoExtendEnabled\":false,\"autoExtendMonths\":3}")).isZero();
        assertThat(months("{\"autoExtendEnabled\":true}")).isEqualTo(6);
        assertThat(months("{\"autoExtendEnabled\":true,\"autoExtendMonths\":3}")).isEqualTo(3);
        assertThat(months("{\"autoExtendEnabled\":true,\"autoExtendMonths\":99}")).isEqualTo(6);
        assertThat(WeeklyClassExtensionService.monthsAhead("{}")).isZero();
    }
}
