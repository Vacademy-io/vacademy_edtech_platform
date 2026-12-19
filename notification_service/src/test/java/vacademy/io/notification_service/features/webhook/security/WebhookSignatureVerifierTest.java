package vacademy.io.notification_service.features.webhook.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.webhook.security.WebhookSignatureVerifier.Result;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebhookSignatureVerifierTest {

    static final String SECRET = "test-app-secret";
    static final byte[] BODY = "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"changes\":[{\"value\":{\"metadata\":{\"phone_number_id\":\"PNID1\"}}}]}]}"
            .getBytes(StandardCharsets.UTF_8);

    static String sign(String secret, byte[] body) {
        return "sha256=" + HexFormat.of().formatHex(WebhookSignatureVerifier.hmacSha256(secret, body));
    }

    static String settings(String metaSecret, String watiToken, String combotToken) {
        return "{\"setting\":{\"WHATSAPP_SETTING\":{\"data\":{\"UTILITY_WHATSAPP\":{"
                + "\"meta\":{\"app_secret\":\"" + metaSecret + "\"},"
                + "\"wati\":{\"webhook_secret\":\"" + watiToken + "\"},"
                + "\"combot\":{\"webhookSecret\":\"" + combotToken + "\"}}}}}}";
    }

    static WebhookSignatureVerifier verifier(String mode, String platformSecret, String verifyToken,
                                             ChannelToInstituteMappingRepository repo, InstituteInternalService inst) {
        return new WebhookSignatureVerifier(repo, inst, new ObjectMapper(), mode, platformSecret, verifyToken);
    }

    static WebhookSignatureVerifier verifier(String mode) {
        ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
        when(repo.findById(anyString())).thenReturn(Optional.empty());
        return verifier(mode, "", "", repo, mock(InstituteInternalService.class));
    }

    // ---------------------------------------------------------------- Meta signature

    @Test
    void validSignatureIsOk() {
        assertThat(WebhookSignatureVerifier.metaResult(BODY, sign(SECRET, BODY), List.of(SECRET))).isEqualTo(Result.OK);
    }

    @Test
    void upperCaseHexIsAccepted() {
        String sig = "sha256=" + sign(SECRET, BODY).substring(7).toUpperCase();
        assertThat(WebhookSignatureVerifier.metaResult(BODY, sig, List.of(SECRET))).isEqualTo(Result.OK);
    }

    @Test
    void changedBodyIsBad() {
        String sig = sign(SECRET, BODY);
        byte[] changed = new String(BODY, StandardCharsets.UTF_8).replace("PNID1", "PNID2").getBytes(StandardCharsets.UTF_8);
        assertThat(WebhookSignatureVerifier.metaResult(changed, sig, List.of(SECRET))).isEqualTo(Result.BAD);
    }

    @Test
    void otherSecretIsBad() {
        assertThat(WebhookSignatureVerifier.metaResult(BODY, sign("other", BODY), List.of(SECRET))).isEqualTo(Result.BAD);
    }

    @Test
    void malformedHeaderIsBad() {
        assertThat(WebhookSignatureVerifier.metaResult(BODY, "sha256=zz", List.of(SECRET))).isEqualTo(Result.BAD);
        assertThat(WebhookSignatureVerifier.metaResult(BODY, "sha1=abcd", List.of(SECRET))).isEqualTo(Result.BAD);
    }

    @Test
    void missingHeaderIsMissing() {
        assertThat(WebhookSignatureVerifier.metaResult(BODY, null, List.of(SECRET))).isEqualTo(Result.MISSING);
        assertThat(WebhookSignatureVerifier.metaResult(BODY, " ", List.of(SECRET))).isEqualTo(Result.MISSING);
    }

    @Test
    void noSecretConfigured() {
        assertThat(WebhookSignatureVerifier.metaResult(BODY, sign(SECRET, BODY), List.of())).isEqualTo(Result.NO_SECRET);
        assertThat(verifier("log").checkMeta(BODY, null, "PNID1")).isEqualTo(Result.NO_SECRET);
    }

    @Test
    void channelSecretComesFromInstituteSettings() {
        ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
        InstituteInternalService inst = mock(InstituteInternalService.class);
        ChannelToInstituteMapping m = new ChannelToInstituteMapping();
        m.setChannelId("PNID1");
        m.setInstituteId("inst-1");
        m.setChannelType("WHATSAPP_META");
        when(repo.findById("PNID1")).thenReturn(Optional.of(m));
        InstituteInfoDTO dto = new InstituteInfoDTO();
        dto.setSetting(settings(SECRET, "wati-token", "combot-token"));
        when(inst.getInstituteByInstituteIdCached("inst-1")).thenReturn(dto);

        WebhookSignatureVerifier v = verifier("log", "", "", repo, inst);
        assertThat(v.checkMeta(BODY, sign(SECRET, BODY), "PNID1")).isEqualTo(Result.OK);
        assertThat(v.checkMeta(BODY, sign("other", BODY), "PNID1")).isEqualTo(Result.BAD);
        assertThat(v.checkMeta(BODY, null, "PNID1")).isEqualTo(Result.MISSING);
        assertThat(v.secretsFor("PNID1").isMeta()).isTrue();
        assertThat(v.checkWatiToken("wati-token", "PNID1")).isEqualTo(Result.OK);
        // Meta channels are not held to the Com.bot token
        assertThat(v.checkCombotToken(null, "PNID1")).isEqualTo(Result.NO_SECRET);
        // looked up once, then cached
        verify(inst, times(1)).getInstituteByInstituteIdCached("inst-1");
    }

    @Test
    void platformSecretIsUsedWhenChannelHasNone() {
        ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
        when(repo.findById(anyString())).thenReturn(Optional.empty());
        WebhookSignatureVerifier v = verifier("log", "platform-secret", "", repo, mock(InstituteInternalService.class));
        assertThat(v.checkMeta(BODY, sign("platform-secret", BODY), "PNID1")).isEqualTo(Result.OK);
        assertThat(v.checkMeta(BODY, sign(SECRET, BODY), "PNID1")).isEqualTo(Result.BAD);
    }

    @Test
    void severalPlatformSecretsAreAccepted() {
        ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
        when(repo.findById(anyString())).thenReturn(Optional.empty());
        WebhookSignatureVerifier v = verifier("log", " app-one , app-two,,app-one ", "", repo,
                mock(InstituteInternalService.class));
        assertThat(v.checkMeta(BODY, sign("app-one", BODY), "PNID1")).isEqualTo(Result.OK);
        assertThat(v.checkMeta(BODY, sign("app-two", BODY), null)).isEqualTo(Result.OK);
        assertThat(v.checkMeta(BODY, sign("app-three", BODY), "PNID1")).isEqualTo(Result.BAD);
        assertThat(WebhookSignatureVerifier.splitSecrets(" a ,b,,a")).containsExactly("a", "b");
        assertThat(WebhookSignatureVerifier.splitSecrets("  ")).isEmpty();
    }

    @Test
    void phoneNumberIdsAreReadFromPlainAndNestedValue() throws Exception {
        ObjectMapper om = new ObjectMapper();
        assertThat(WebhookSignatureVerifier.phoneNumberIds(om.readTree(BODY))).containsExactly("PNID1");
        String nested = "{\"entry\":[{\"changes\":[{\"value\":{\"value\":{\"metadata\":{\"phone_number_id\":\"N1\"}}}}]}]}";
        assertThat(WebhookSignatureVerifier.phoneNumberIds(om.readTree(nested))).containsExactly("N1");
        assertThat(WebhookSignatureVerifier.phoneNumberIds(om.readTree("{\"message\":{}}"))).containsExactly("-");
    }

    // ---------------------------------------------------------------- tokens

    @Test
    void sharedTokenResults() {
        assertThat(WebhookSignatureVerifier.tokenResult("abc", List.of("abc"))).isEqualTo(Result.OK);
        assertThat(WebhookSignatureVerifier.tokenResult("abd", List.of("abc"))).isEqualTo(Result.BAD);
        assertThat(WebhookSignatureVerifier.tokenResult(null, List.of("abc"))).isEqualTo(Result.MISSING);
        assertThat(WebhookSignatureVerifier.tokenResult("abc", List.of())).isEqualTo(Result.NO_SECRET);
        assertThat(WebhookSignatureVerifier.tokenResult(null, List.of())).isEqualTo(Result.NO_SECRET);
    }

    @Test
    void metaVerifyToken() {
        ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
        WebhookSignatureVerifier v = verifier("log", "", "verify-me", repo, mock(InstituteInternalService.class));
        assertThat(v.checkMetaVerifyToken("verify-me")).isEqualTo(Result.OK);
        assertThat(v.checkMetaVerifyToken("nope")).isEqualTo(Result.BAD);
        assertThat(v.checkMetaVerifyToken(null)).isEqualTo(Result.MISSING);
        assertThat(verifier("log").checkMetaVerifyToken("anything")).isEqualTo(Result.NO_SECRET);
        WebhookSignatureVerifier several = verifier("enforce", "", "one, two", repo, mock(InstituteInternalService.class));
        assertThat(several.admitHandshake("meta", "one")).isTrue();
        assertThat(several.admitHandshake("meta", "two")).isTrue();
        assertThat(several.admitHandshake("meta", "three")).isFalse();
        assertThat(several.admitHandshake("meta", null)).isFalse();
    }

    // ---------------------------------------------------------------- modes

    @Test
    void logModeAdmitsEverything() {
        WebhookSignatureVerifier v = verifier("log");
        for (Result r : Result.values()) {
            assertThat(v.admit("META", r, "PNID1")).isTrue();
        }
    }

    @Test
    void enforceModeRefusesEverythingWithoutAProof() {
        WebhookSignatureVerifier v = verifier("enforce");
        assertThat(v.admit("META", Result.OK, "PNID1")).isTrue();
        assertThat(v.admit("META", Result.NO_SECRET, "PNID1")).isFalse();
        assertThat(v.admit("META", Result.BAD, "PNID1")).isFalse();
        assertThat(v.admit("WATI", Result.MISSING, "ch")).isFalse();
    }

    @Test
    void noSecretCanBeRefusedInEnforceModeOnly() {
        ChannelToInstituteMappingRepository repo = mock(ChannelToInstituteMappingRepository.class);
        InstituteInternalService inst = mock(InstituteInternalService.class);
        WebhookSignatureVerifier enforce = new WebhookSignatureVerifier(repo, inst, new ObjectMapper(),
                "enforce", "", "", "refuse", "", "");
        assertThat(enforce.admit("META", Result.NO_SECRET, "X")).isFalse();
        assertThat(enforce.admit("META", Result.OK, "X")).isTrue();
        WebhookSignatureVerifier log = new WebhookSignatureVerifier(repo, inst, new ObjectMapper(),
                "log", "", "", "refuse", "", "");
        assertThat(log.admit("META", Result.NO_SECRET, "X")).isTrue();
        WebhookSignatureVerifier allow = new WebhookSignatureVerifier(repo, inst, new ObjectMapper(),
                "enforce", "", "", "allow", "", "");
        assertThat(allow.admit("META", Result.NO_SECRET, "X")).isTrue();
    }

    @Test
    void namedChannelsOfOddBodies() throws Exception {
        ObjectMapper om = new ObjectMapper();
        String outerAndInner = "{\"entry\":[{\"changes\":[{\"value\":{\"metadata\":{\"phone_number_id\":\"A\"},"
                + "\"value\":{\"metadata\":{\"phone_number_id\":\"B\"}}}}]}]}";
        assertThat(WebhookSignatureVerifier.phoneNumberIds(om.readTree(outerAndInner))).containsExactly("A", "B");
        String oneUnnamed = "{\"entry\":[{\"changes\":[{\"value\":{\"metadata\":{\"phone_number_id\":\"A\"}}},"
                + "{\"value\":{\"statuses\":[{}]}}]}]}";
        assertThat(WebhookSignatureVerifier.phoneNumberIds(om.readTree(oneUnnamed))).containsExactly("A", "-");
        StringBuilder many = new StringBuilder("{\"entry\":[{\"changes\":[");
        for (int i = 0; i < 40; i++) {
            many.append(i == 0 ? "" : ",").append("{\"value\":{\"metadata\":{\"phone_number_id\":\"C").append(i).append("\"}}}");
        }
        assertThat(WebhookSignatureVerifier.phoneNumberIds(om.readTree(many + "]}]}"))).contains("-").hasSize(22);
    }

    @Test
    void urlTokenListSkipsWhatDoesNotParse() {
        String sha = "a".repeat(64);
        assertThat(WebhookSignatureVerifier.parseUrlTokens("C1:" + sha + ", C1:" + "b".repeat(64) + ",C2:plain,:" + sha + ",-:" + sha))
                .containsOnlyKeys("C1").extractingByKey("C1").asList().hasSize(2);
        assertThat(WebhookSignatureVerifier.parseUrlTokens("")).isEmpty();
    }

    @Test
    void modeParsing() {
        assertThat(verifier("ENFORCE").mode()).isEqualTo(WebhookSignatureVerifier.Mode.ENFORCE);
        assertThat(verifier("off").isOff()).isTrue();
        assertThat(verifier("something").mode()).isEqualTo(WebhookSignatureVerifier.Mode.LOG);
        assertThat(verifier("off").admit("META", Result.BAD, null)).isTrue();
    }

    @Test
    void channelInLogIsSanitised() {
        assertThat(WebhookSignatureVerifier.safeChannel("123456789012345")).isEqualTo("123456789012345");
        assertThat(WebhookSignatureVerifier.safeChannel("a b\nc")).isEqualTo("invalid");
        assertThat(WebhookSignatureVerifier.safeChannel(null)).isEqualTo("-");
    }
}
