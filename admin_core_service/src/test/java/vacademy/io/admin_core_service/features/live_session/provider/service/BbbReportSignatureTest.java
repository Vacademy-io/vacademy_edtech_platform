package vacademy.io.admin_core_service.features.live_session.provider.service;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Tokens built as BBB's post_events_analytics_callback.rb builds them. */
class BbbReportSignatureTest {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    // 42 characters, the usual length of a BBB secret and too short for jjwt.
    private static final String SECRET = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEF";
    private static final List<String> SECRETS = List.of("another-server", SECRET);

    @Test
    void acceptsOnlyATokenSignedByOneOfOurServers() {
        String good = token("HS512", NOW.plusSeconds(86400), SECRET);
        assertThat(valid("Bearer " + good)).isTrue();
        assertThat(valid("Bearer " + token("HS512", NOW.plusSeconds(86400), "not-ours"))).isFalse();
        assertThat(BbbReportSignature.isValid("Bearer " + good, List.of(), NOW)).isFalse();
    }

    @Test
    void refusesAnExpiredUnsignedOrAlteredToken() {
        String good = token("HS512", NOW.plusSeconds(60), SECRET);
        assertThat(valid("Bearer " + token("HS512", NOW.minusSeconds(1), SECRET))).isFalse();
        assertThat(valid("Bearer " + token("none", NOW.plusSeconds(60), SECRET))).isFalse();
        assertThat(valid("Bearer " + good.substring(0, good.lastIndexOf('.') + 1))).isFalse();
        String later = encode("{\"exp\":" + NOW.plusSeconds(999999).getEpochSecond() + "}");
        assertThat(valid("Bearer " + good.split("\\.")[0] + "." + later + "." + good.split("\\.")[2])).isFalse();
    }

    @Test
    void refusesAnythingThatIsNotAToken() {
        for (String header : new String[] {null, "", "Bearer ", "Bearer x", "Bearer a.b.c", "Basic abc", "Bearer ..", "Bearer %.%.%"}) {
            assertThat(valid(header)).as(String.valueOf(header)).isFalse();
        }
    }

    private static boolean valid(String header) {
        return BbbReportSignature.isValid(header, SECRETS, NOW);
    }

    private static String token(String alg, Instant exp, String secret) {
        try {
            String body = encode("{\"typ\":\"JWT\",\"alg\":\"" + alg + "\"}") + "." + encode("{\"exp\":" + exp.getEpochSecond() + "}");
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return body + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
