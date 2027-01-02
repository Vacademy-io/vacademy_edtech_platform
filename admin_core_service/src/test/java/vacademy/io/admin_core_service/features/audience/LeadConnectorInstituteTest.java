package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.audience.controller.MetaOAuthController;
import vacademy.io.admin_core_service.features.audience.dto.WebhookSubscriptionResult;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.FormWebhookConnector;
import vacademy.io.admin_core_service.features.audience.entity.OAuthConnectState;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.FormWebhookConnectorRepository;
import vacademy.io.admin_core_service.features.audience.repository.OAuthConnectStateRepository;
import vacademy.io.admin_core_service.features.audience.service.AdPlatformWebhookService;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;
import vacademy.io.admin_core_service.features.audience.strategy.MetaLeadAdsStrategy;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The connectors of Meta lead forms for each value of security.lead-record.mode: whether a form
 * that an institute has a connector for can be connected by another one, and whose connectors
 * get the missing names of their forms.
 */
class LeadConnectorInstituteTest extends LeadRecordRule {

    private static final String META = "/admin-core-service/v1/oauth/meta";
    private static final String TAKEN = "This form has a connector in another institute. Someone who works in both "
            + "institutes can connect it here once it is disconnected there.";

    /** Connects forms for ELSEWHERE; the connector there is belongs to HERE. */
    private static final SignedInCaller CONNECTING = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);

    private final Collaborators collaborators = mocksFor(MetaOAuthController.class).with(ObjectMapper.class, JSON);
    private final FormWebhookConnectorRepository connectors = collaborators.get(FormWebhookConnectorRepository.class);
    private final AdPlatformWebhookService webhooks = collaborators.get(AdPlatformWebhookService.class);
    private final MetaLeadAdsStrategy meta = collaborators.get(MetaLeadAdsStrategy.class);

    @BeforeEach
    void setUp() {
        TokenEncryptionService tokens = collaborators.get(TokenEncryptionService.class);
        when(tokens.decrypt("pages")).thenReturn("[{\"id\":\"page-1\",\"name\":\"Page\",\"token_enc\":\"page-token\"}]");
        when(tokens.decrypt("page-token")).thenReturn("token-1");
        when(collaborators.get(OAuthConnectStateRepository.class).findValidById(eq("session-1"), any())).thenReturn(
                Optional.of(OAuthConnectState.builder().id("session-1").instituteId(ELSEWHERE).vendor("META_LEAD_ADS")
                        .sessionStatus("AUTHORIZED").pagesJsonEnc("pages").build()));
        Audience list = new Audience();
        list.setId("list-1");
        list.setInstituteId(ELSEWHERE);
        when(collaborators.get(AudienceRepository.class).findById("list-1")).thenReturn(Optional.of(list));
        when(webhooks.saveConnector(any(), any())).thenAnswer(call -> {
            FormWebhookConnector connector = call.getArgument(0);
            connector.setId("connector-1");
            return connector;
        });
        when(meta.subscribePageToWebhooks(any(), anyString())).thenReturn(WebhookSubscriptionResult.ok());
        when(meta.fetchFormName(anyString(), any())).thenAnswer(call -> "Name of " + call.getArgument(0));
    }

    @Override
    Collaborators collaborators() {
        return collaborators;
    }

    @Override
    Class<?>[] started() {
        return new Class<?>[]{MetaOAuthController.class};
    }

    private static FormWebhookConnector connector(String institute, boolean active, String formId) {
        return FormWebhookConnector.builder().id("connector-of-" + institute).vendor("META_LEAD_ADS").vendorId(formId)
                .platformFormId(formId).oauthAccessTokenEnc("page-token").instituteId(institute).audienceId("their-list")
                .isActive(active).build();
    }

    // ── connecting a form ──────────────────────────────────────────────────────────────────

    /** {@code caller} connects form-1 for ELSEWHERE, with {@code stored} as the connector there is; null for none. */
    private Answer connect(String mode, SignedInCaller caller, FormWebhookConnector stored) throws Exception {
        when(connectors.findByVendorAndVendorId("META_LEAD_ADS", "form-1")).thenReturn(Optional.ofNullable(stored));
        return send(mode, caller, MetaOAuthController.class, body(post(META + "/connector"), Map.of(
                "sessionKey", "session-1", "selectedPageId", "page-1", "platformFormId", "form-1",
                "instituteId", ELSEWHERE, "audienceId", "list-1")));
    }

    private void connects(String mode, SignedInCaller caller, FormWebhookConnector stored, String... lines) throws Exception {
        String what = mode + " " + caller;
        assertEquals(200, connect(mode, caller, stored).status(), what);
        verify(webhooks).saveConnector(any(), any());
        verify(meta).subscribePageToWebhooks(any(), eq("token-1"));
        if (stored != null) {
            assertEquals(List.of(ELSEWHERE, "list-1", true),
                    List.of(stored.getInstituteId(), stored.getAudienceId(), stored.getIsActive()), what);
        }
        assertLines(what, lines);
    }

    private void isTaken(String mode, SignedInCaller caller, FormWebhookConnector stored, String... lines) throws Exception {
        String what = mode + " " + caller;
        boolean active = stored.getIsActive();
        Answer answer = connect(mode, caller, stored);
        assertEquals(409, answer.status(), what);
        JsonNode body = JSON.readTree(answer.body());
        assertEquals(TAKEN, body.get("error").asText());
        assertEquals(TAKEN, body.get("message").asText());
        verify(webhooks, never()).saveConnector(any(), any());
        verifyNoInteractions(meta);
        assertEquals(List.of(HERE, "their-list", active),
                List.of(stored.getInstituteId(), stored.getAudienceId(), stored.getIsActive()), what);
        assertLines(what, lines);
    }

    @Test
    @DisplayName("a form without a connector and a form of the same institute connect in every mode")
    void aFreeForm() throws Exception {
        for (String mode : MODES) {
            connects(mode, CONNECTING, null);
            connects(mode, CONNECTING, connector(ELSEWHERE, true, "form-1"));
            connects(mode, CONNECTING, connector(ELSEWHERE, false, "form-1"));
        }
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("a form another institute has connected is outside the rule: a line in log mode, 409 in enforce mode")
    void aFormInUse() throws Exception {
        for (SignedInCaller caller : List.of(CONNECTING, CONNECTING.with(HERE, "STUDENT"), CONNECTING.with(HERE, "ADMIN"))) {
            String line = line("connector", caller, HERE, "other_institute");
            connects("off", caller, connector(HERE, true, "form-1"));
            connects("log", caller, connector(HERE, true, "form-1"), line + "log");
            isTaken("enforce", caller, connector(HERE, true, "form-1"), line + "enforce");
        }
    }

    @Test
    @DisplayName("a form that is disconnected there is inside the rule for someone who works in both institutes, and outside it for others")
    void aDisconnectedForm() throws Exception {
        for (String mode : MODES) {
            connects(mode, CONNECTING.with(HERE, "COUNSELLOR"), connector(HERE, false, "form-1"));
        }
        for (SignedInCaller caller : List.of(CONNECTING, CONNECTING.with(HERE, "STUDENT"))) {
            String line = line("connector", caller, HERE, "other_institute");
            connects("off", caller, connector(HERE, false, "form-1"));
            connects("log", caller, connector(HERE, false, "form-1"), line + "log");
            isTaken("enforce", caller, connector(HERE, false, "form-1"), line + "enforce");
        }
    }

    @Test
    @DisplayName("a platform super admin moves a form in every mode; the same account off the list does not")
    void aFormMovedByAPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            for (String mode : MODES) {
                connects(mode, platform, connector(HERE, true, "form-1"));
            }
        }
        isTaken("enforce", platform, connector(HERE, true, "form-1"),
                line("connector", platform, HERE, "other_institute") + "enforce");
    }

    // ── the missing names of forms ─────────────────────────────────────────────────────────

    private final FormWebhookConnector ofHere = connector(HERE, true, "form-1");
    private final FormWebhookConnector ofElsewhere = connector(ELSEWHERE, true, "form-2");

    /** The names of both forms after {@code caller} asked for the missing ones, and how many the answer counts. */
    private void names(String mode, SignedInCaller caller, String here, String elsewhere, String... lines) throws Exception {
        String what = mode + " " + caller;
        ofHere.setPlatformFormName(null);
        ofElsewhere.setPlatformFormName(null);
        when(connectors.findMissingPlatformFormName("META_LEAD_ADS")).thenReturn(List.of(ofHere, ofElsewhere));
        Answer answer = send(mode, caller, MetaOAuthController.class, post(META + "/connectors/backfill-form-names"));
        assertEquals(200, answer.status(), what);
        assertEquals(here, ofHere.getPlatformFormName(), what);
        assertEquals(elsewhere, ofElsewhere.getPlatformFormName(), what);
        int named = (here == null ? 0 : 1) + (elsewhere == null ? 0 : 1);
        JsonNode counts = JSON.readTree(answer.body());
        assertEquals(List.of(named, named), List.of(counts.get("scanned").asInt(), counts.get("updated").asInt()), what);
        verify(connectors, times(named)).save(any());
        verify(meta, times(named)).fetchFormName(any(), any());
        assertLines(what, lines);
    }

    @Test
    @DisplayName("missing names: enforce mode leaves out the connectors of institutes the caller does not work in")
    void missingNames() throws Exception {
        String here = "Name of form-1";
        String elsewhere = "Name of form-2";
        for (SignedInCaller staff : STAFF_HERE) {
            boolean both = staff.roles().containsKey(ELSEWHERE);
            String line = line("backfill_form_names", staff, ELSEWHERE, "not_staff");
            names("off", staff, here, elsewhere);
            names("log", staff, here, elsewhere, both ? new String[0] : new String[]{line + "log outside=1 of=2"});
            names("enforce", staff, here, both ? elsewhere : null, both ? new String[0] : new String[]{line + "enforce outside=1 of=2"});
        }
        SignedInCaller learner = SignedInCaller.of("other-3").with(HERE, "STUDENT").selecting(HERE);
        names("log", learner, here, elsewhere, line("backfill_form_names", learner, HERE, "not_staff") + "log outside=2 of=2");
        names("enforce", learner, null, null, line("backfill_form_names", learner, HERE, "not_staff") + "enforce outside=2 of=2");
        verifyNoInteractions(records);
    }

    @Test
    @DisplayName("a platform super admin fills all missing names in every mode")
    void missingNamesForAPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
            for (String mode : MODES) {
                names(mode, platform, "Name of form-1", "Name of form-2");
            }
        }
        names("enforce", platform, null, "Name of form-2",
                line("backfill_form_names", platform, HERE, "not_staff") + "enforce outside=1 of=2");
        assertNull(ofHere.getPlatformFormName());
    }
}
