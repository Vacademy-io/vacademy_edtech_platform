package vacademy.io.notification_service.features.firebase_notifications.rules;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PushLandingTest {

    private static String learner(Map<String, String> data) {
        return PushLanding.pathFor(data, false);
    }

    private static String admin(Map<String, String> data) {
        return PushLanding.pathFor(data, true);
    }

    @Test
    void opensTheThingThePushIsAbout() {
        assertThat(learner(Map.of("type", "LIVE_CLASS"))).isEqualTo("/study-library/live-class");
        assertThat(learner(Map.of("type", "ENGAGEMENT", "actionUrl", "/engagement?slot=s1"))).isEqualTo("/engagement?slot=s1");
        assertThat(learner(Map.of("event", "DOUBT_RESOLVED", "doubt_id", "d1"))).isEqualTo("/dashboard?doubtId=d1");
        assertThat(learner(Map.of("push_use_case", "REPORT_READY", "path", "/my-reports/r1"))).isEqualTo("/my-reports/r1");
        assertThat(admin(Map.of("event", "DOUBT_RAISED", "doubt_id", "d1")))
                .isEqualTo("/study-library/doubt-management?doubtId=d1");
        assertThat(admin(Map.of("type", "chat", "conversationId", "c 1"))).isEqualTo("/chat?conversationId=c+1");
    }

    @Test
    void neverOpensAnAdminPageInTheLearnerApp() {
        assertThat(learner(Map.of("event", "DOUBT_RAISED", "doubt_id", "d1"))).isEqualTo("/dashboard");
        assertThat(learner(Map.of("type", "ABSENCE_FOLLOWUP"))).isEqualTo("/dashboard");
        assertThat(admin(Map.of("source", "BADGE_AWARD"))).isEqualTo("/dashboard");
    }

    @ParameterizedTest
    @EnumSource(PushUseCase.class)
    void everyKindHasAPageOnBothSites(PushUseCase useCase) {
        Map<String, String> data = Map.of(PushUseCase.DATA_KEY, useCase.name());
        assertThat(learner(data)).startsWith("/");
        assertThat(admin(data)).startsWith("/");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.test", "//evil.test", "/\\evil.test", "/a/../b", "/%2e%2e/b", "/a b", ""})
    void ignoresAnUnsafePath(String path) {
        assertThat(learner(Map.of("click_action", path))).isEqualTo("/dashboard");
    }

    @Test
    void noDataOpensTheDashboard() {
        assertThat(learner(null)).isEqualTo("/dashboard");
    }
}
