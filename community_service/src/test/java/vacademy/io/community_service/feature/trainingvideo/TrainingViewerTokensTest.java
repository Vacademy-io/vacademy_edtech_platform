package vacademy.io.community_service.feature.trainingvideo;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.AntPathMatcher;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.community_service.config.CommunityApplicationSecurityConfig;
import vacademy.io.community_service.feature.trainingvideo.publicview.PublicTrainingAccessService;
import vacademy.io.community_service.feature.trainingvideo.publicview.TrainingViewerTokens;

import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TrainingViewerTokensTest {

    private final TrainingViewerTokens tokens = new TrainingViewerTokens("secret-a");
    private final Instant now = Instant.parse("2026-11-30T10:00:00Z");

    @Test
    void issuedPassOpensForItsEmailUntilItExpires() {
        String token = tokens.issue("riya@school.in", now).token();
        assertThat(tokens.verify(token, now)).isEqualTo("riya@school.in");
        assertThat(tokens.verify(token, now.plusSeconds(29L * 24 * 3600))).isEqualTo("riya@school.in");
        assertThat(tokens.verify(token, now.plusSeconds(31L * 24 * 3600))).isNull();
    }

    @Test
    void forgedOrForeignPassesAreRefused() {
        String token = tokens.issue("riya@school.in", now).token();
        String[] p = token.split("\\.");
        // Same signature, different email.
        String swapped = p[0] + ".YXR0YWNrZXJAeC5jb20." + p[2] + "." + p[3];
        assertThat(tokens.verify(swapped, now)).isNull();
        // Longer expiry with the old signature.
        assertThat(tokens.verify(p[0] + "." + p[1] + ".9999999999." + p[3], now)).isNull();
        // Signed with another key.
        assertThat(new TrainingViewerTokens("secret-b").verify(token, now)).isNull();
        assertThat(tokens.verify("garbage", now)).isNull();
        assertThat(tokens.verify(null, now)).isNull();
    }

    @Test
    void emailIsNormalisedAndChecked() {
        assertThat((String) ReflectionTestUtils.invokeMethod(PublicTrainingAccessService.class,
                "normaliseEmail", "  Riya@School.IN ")).isEqualTo("riya@school.in");
        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(PublicTrainingAccessService.class,
                "normaliseEmail", "not-an-email")).isInstanceOf(VacademyException.class);
    }

    @Test
    void publicTrainingRoutesAreOpen() {
        String[] allowed = (String[]) ReflectionTestUtils.getField(CommunityApplicationSecurityConfig.class,
                "ALLOWED_PATHS");
        AntPathMatcher m = new AntPathMatcher();
        for (String path : new String[] { "/community-service/public/v1/training/otp/request",
                "/community-service/public/v1/training/otp/verify",
                "/community-service/public/v1/training/videos" }) {
            assertThat(Arrays.stream(allowed).anyMatch(p -> m.match(p, path))).as(path).isTrue();
        }
        // The signed-in admin listing and the super-admin writes stay closed.
        assertThat(Arrays.stream(allowed).anyMatch(p -> m.match(p, "/community-service/training/v1/videos")))
                .isFalse();
    }
}
