package vacademy.io.admin_core_service.features.whatsapp_account_alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.whatsapp_account_alert.dto.WhatsAppAccountAlertRequest;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WhatsAppAccountAlertServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private WhatsAppAccountAlertService service;
    private AuthService authService;
    private TemplateRepository templateRepository;

    @BeforeEach
    void setUp() {
        service = new WhatsAppAccountAlertService();
        authService = mock(AuthService.class);
        templateRepository = mock(TemplateRepository.class);
        ReflectionTestUtils.setField(service, "authService", authService);
        ReflectionTestUtils.setField(service, "templateRepository", templateRepository);
        when(templateRepository.findByInstituteIdAndNameAndType(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
    }

    /* ── setting ─────────────────────────────────────────────────────── */

    @Test
    void neverSavedMeansOnForEveryAdmin() {
        WhatsAppAccountAlertSetting s = service.setting(institute("{\"setting\":{}}"));
        assertThat(s.enabled()).isTrue();
        assertThat(s.recipientRoles()).containsExactly("ADMIN");
        assertThat(service.setting(null)).isEqualTo(WhatsAppAccountAlertSetting.defaults());
    }

    @Test
    void savedSettingIsTakenAsIs() throws Exception {
        WhatsAppAccountAlertSetting s = WhatsAppAccountAlertSetting.from(mapper.readTree("""
                {"enabled": false, "recipient_roles": [], "recipient_user_ids": ["u1", "u1", " "],
                 "recipient_emails": ["Accounts@Example.com", "accounts@example.com", "not-an-email", 7]}
                """));
        assertThat(s.enabled()).isFalse();
        assertThat(s.recipientRoles()).isEmpty();
        assertThat(s.recipientUserIds()).containsExactly("u1");
        assertThat(s.recipientEmails()).containsExactly("accounts@example.com");
    }

    @Test
    void extraEmailsAreCapped() throws Exception {
        StringBuilder emails = new StringBuilder("[");
        for (int i = 0; i < 30; i++) emails.append(i == 0 ? "" : ",").append("\"a").append(i).append("@x.io\"");
        WhatsAppAccountAlertSetting s = WhatsAppAccountAlertSetting.from(
                mapper.readTree("{\"recipient_emails\":" + emails + "]}"));
        assertThat(s.recipientEmails()).hasSize(WhatsAppAccountAlertSetting.MAX_EXTRA_EMAILS);
    }

    /* ── recipients ──────────────────────────────────────────────────── */

    @Test
    void membersMustBeStaffOfThisInstitute() {
        WhatsAppAccountAlertSetting s = new WhatsAppAccountAlertSetting(true, List.of("ADMIN"),
                List.of("admin-1", "teacher-1", "learner-1", "foreign-1"), List.of());
        when(authService.requireUsersByInstituteAndRoles("inst-1", List.of("ADMIN")))
                .thenReturn(List.of(user("admin-1")));
        when(authService.getActiveInstituteRolesOrNull("inst-1", List.of("teacher-1", "learner-1", "foreign-1")))
                .thenReturn(Map.of("teacher-1", List.of("TEACHER"), "learner-1", List.of("STUDENT")));
        when(authService.getUsersFromAuthServiceByUserIds(List.of("teacher-1"))).thenReturn(List.of(user("teacher-1")));

        assertThat(service.recipients("inst-1", s)).extracting(UserDTO::getId).containsExactly("admin-1", "teacher-1");
    }

    @Test
    void noRolesSkipsTheRoleLookup() {
        WhatsAppAccountAlertSetting s = new WhatsAppAccountAlertSetting(true, List.of(), List.of(), List.of("a@x.io"));
        assertThat(service.recipients("inst-1", s)).isEmpty();
        verify(authService, never()).requireUsersByInstituteAndRoles(anyString(), org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void unknownMembershipThrowsSoTheCallerRetries() {
        WhatsAppAccountAlertSetting s = new WhatsAppAccountAlertSetting(true, List.of(), List.of("m1"), List.of());
        when(authService.getActiveInstituteRolesOrNull("inst-1", List.of("m1"))).thenReturn(null);
        assertThatThrownBy(() -> service.recipients("inst-1", s)).isInstanceOf(IllegalStateException.class);
    }

    /* ── template ────────────────────────────────────────────────────── */

    @Test
    void codedTemplateThenInstituteOverrideThenGeneral() {
        Template paymentDefault = template("default payment");
        Template ownGeneral = template("own general");
        String payment = WhatsAppAccountAlertService.TEMPLATE_BY_CODE.get("131042");
        when(templateRepository.findByInstituteIdAndNameAndType("DEFAULT", payment, "EMAIL"))
                .thenReturn(Optional.of(paymentDefault));
        when(templateRepository.findByInstituteIdAndNameAndType(eq("inst-1"),
                eq(WhatsAppAccountAlertService.GENERAL_TEMPLATE), eq("EMAIL"))).thenReturn(Optional.of(ownGeneral));

        assertThat(service.template("inst-1", " 131042 ")).contains(paymentDefault);
        assertThat(service.template("inst-1", "999999")).contains(ownGeneral);
        assertThat(service.template("inst-1", null)).contains(ownGeneral);
    }

    /* ── rendering ───────────────────────────────────────────────────── */

    @Test
    void bellTextComesFromTheSummaryElement() {
        assertThat(WhatsAppAccountAlertService.bellText(
                "<div><p id=\"summary\">Meta is rejecting <b>every</b> message.</p></div>", "title"))
                .isEqualTo("Meta is rejecting every message.");
        assertThat(WhatsAppAccountAlertService.bellText("<p>no summary here</p>", "title")).isEqualTo("title");
    }

    @Test
    void placeholdersAreEscapedAndUseTheInstituteZone() {
        WhatsAppAccountAlertRequest r = WhatsAppAccountAlertRequest.builder()
                .instituteId("inst-1").errorCode(" 131042 ").errorMessage("<b>bad</b>")
                .businessPhoneNumber("919000000000").failedAt("2026-01-05T05:00:00Z").build();
        Map<String, String> v = WhatsAppAccountAlertService.placeholders(r, "A & B Academy", "#123456",
                ZoneId.of("Asia/Dubai"));

        assertThat(v.get("institute_name")).isEqualTo("A &amp; B Academy");
        assertThat(v.get("error_message")).isEqualTo("&lt;b&gt;bad&lt;/b&gt;");
        assertThat(v.get("error_code")).isEqualTo("131042");
        assertThat(v.get("whatsapp_number")).isEqualTo("+919000000000");
        assertThat(v.get("failed_at")).startsWith("5 Jan 2026, 9:00 AM");
        assertThat(WhatsAppAccountAlertService.formatNumber(null)).isEmpty();
    }

    @Test
    void applyReplacesEveryPlaceholder() {
        assertThat(WhatsAppAccountAlertService.apply("Hi {{a}}, {{a}} {{b}}", Map.of("a", "x", "b", "y")))
                .isEqualTo("Hi x, x y");
    }

    private static Institute institute(String settingJson) {
        Institute i = new Institute();
        i.setSetting(settingJson);
        return i;
    }

    private static UserDTO user(String id) {
        UserDTO u = new UserDTO();
        u.setId(id);
        return u;
    }

    private static Template template(String subject) {
        Template t = new Template();
        t.setSubject(subject);
        return t;
    }
}
