package vacademy.io.auth_service.feature.second_step.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.auth_service.core.config.ApplicationSecurityConfig;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.panel.service.PanelRateLimiter;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.auth_service.feature.second_step.dto.SupportPass;
import vacademy.io.auth_service.feature.second_step.service.SignInStepRefusedException;
import vacademy.io.auth_service.feature.second_step.service.SupportSignInAdminService;
import vacademy.io.auth_service.feature.second_step.service.SupportSignInService;
import vacademy.io.auth_service.feature.second_step.service.SupportSignInSettings;
import vacademy.io.auth_service.feature.second_step.store.SupportSignInStore;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Paths, field names and statuses of the support sign-in routes, and who reaches them. */
class SupportSignInRoutesTest {

    private static final String BASE = "/auth-service/v1/sign-in-step/support";
    private static final String ADMIN = "/auth-service/super-admin/v1";

    private final SupportSignInService support = mock(SupportSignInService.class);
    private final PanelRateLimiter clientAddress = mock(PanelRateLimiter.class);
    private final SupportSignInStore store = mock(SupportSignInStore.class);
    private final SupportSignInAdminService admin = new SupportSignInAdminService(store,
            new SupportSignInSettings("dev@example.com", "5", "5"), mock(LoginCutoffService.class));
    private final SupportSignInAdminController adminController = new SupportSignInAdminController(admin);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SupportSignInController(support, clientAddress),
            adminController).setControllerAdvice(new SignInStepExceptionAdvice()).build();
    private final CustomUserDetails caller = mock(CustomUserDetails.class);

    @BeforeEach
    void setUp() {
        when(clientAddress.clientIp(any())).thenReturn("192.0.2.7");
        when(caller.getUserId()).thenReturn("platform-1");
    }

    // ── Open routes ──

    @Test
    void sendTakesAnAddressAndAnswersTheSameThreeFields() throws Exception {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("resend_after", 30L);
        answer.put("expires_in", 540L);
        answer.put("code_length", 8);
        when(support.send(new SignInStepRequests.SupportSend("c-1", "dev@example.com"))).thenReturn(answer);
        mvc.perform(post(BASE + "/send").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challenge\":\"c-1\",\"email\":\"dev@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"resend_after\":30,\"expires_in\":540,\"code_length\":8}"));
    }

    @Test
    void verifyAndContinueAnswerTokensAndThePass() throws Exception {
        when(support.verify(eq(new SignInStepRequests.SupportVerify("c-1", "12345678", "Wrong fee total")), any()))
                .thenReturn(JwtResponseDto.builder().accessToken("a").refreshToken("r")
                        .supportPass(new SupportPass("p-1", 18000, 4, 5)).build());
        mvc.perform(post(BASE + "/verify").contentType(MediaType.APPLICATION_JSON)
                        .header("User-Agent", "TestBrowser/1.0")
                        .content("{\"challenge\":\"c-1\",\"code\":\"12345678\",\"reason\":\"Wrong fee total\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"accessToken\":\"a\",\"refreshToken\":\"r\","
                        + "\"session_limit_exceeded\":false,\"active_sessions\":null,"
                        + "\"support_pass\":{\"value\":\"p-1\",\"expires_in\":18000,\"accounts_left\":4,\"accounts\":5}}"));
        ArgumentCaptor<SupportSignInService.RequestInfo> from =
                ArgumentCaptor.forClass(SupportSignInService.RequestInfo.class);
        verify(support).verify(any(), from.capture());
        assertEquals("192.0.2.7", from.getValue().ip());
        assertEquals("TestBrowser/1.0", from.getValue().userAgent());

        when(support.continueWithPass(eq(new SignInStepRequests.SupportContinue("c-2", "p-1", "Wrong fee total")),
                any())).thenReturn(JwtResponseDto.builder().sessionLimitExceeded(true).activeSessions(List.of())
                .supportPass(new SupportPass(null, 17000, 4, 5)).build());
        mvc.perform(post(BASE + "/continue").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challenge\":\"c-2\",\"support_pass\":\"p-1\",\"reason\":\"Wrong fee total\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"accessToken\":null,\"refreshToken\":null,"
                        + "\"session_limit_exceeded\":true,\"active_sessions\":[],"
                        + "\"support_pass\":{\"expires_in\":17000,\"accounts_left\":4,\"accounts\":5}}"));
    }

    @Test
    void refusalsKeepTheirCodeAndMessage() throws Exception {
        when(support.continueWithPass(any(), any())).thenThrow(new SignInStepRefusedException(HttpStatus.CONFLICT,
                SignInStepRefusedException.SUPPORT_PASS_FULL, "All used."));
        mvc.perform(post(BASE + "/continue").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict())
                .andExpect(content().string("{\"code\":\"SIGN_IN_STEP_SUPPORT_PASS_FULL\",\"message\":\"All used.\"}"));
    }

    @Test
    void theThreeStepsNeedNoTokenAndTheAdminRoutesDo() {
        String[] open = (String[]) ReflectionTestUtils.getField(ApplicationSecurityConfig.class, "ALLOWED_PATHS");
        for (String path : List.of("/send", "/verify", "/continue")) {
            assertTrue(isOpen(open, BASE + path), path);
        }
        for (String path : List.of("/support-sign-ins", "/support-passes", "/support-passes/p/revoke")) {
            assertFalse(isOpen(open, ADMIN + path), path);
        }
        assertFalse(isOpen(open, BASE + "/other"));
    }

    private static boolean isOpen(String[] patterns, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        return Arrays.stream(patterns).anyMatch(p -> new AntPathRequestMatcher(p).matches(request));
    }

    // ── Super-admin routes ──

    @Test
    void everyoneElseIsRefused() {
        // SUPER_ADMIN_USER_IDS is not set in tests, so the guard refuses every caller.
        for (CustomUserDetails anyone : new CustomUserDetails[] { caller, null }) {
            for (org.junit.jupiter.api.function.Executable call : List.<org.junit.jupiter.api.function.Executable>of(
                    () -> adminController.uses(anyone, null, null, "bad tag", "bad time", null),
                    () -> adminController.passes(anyone),
                    () -> adminController.revoke(anyone, "p", new SignInStepRequests.EndPass("a reason here", true)))) {
                assertEquals(HttpStatus.FORBIDDEN, assertThrows(VacademyException.class, call).getStatus());
            }
        }
        verifyNoInteractions(store);
    }

    @Test
    void theAnswersOfTheSuperAdminRoutes() throws Exception {
        String key = SupportSignInSettings.key("dev@example.com");
        String tag = SupportSignInSettings.tag(key);
        Instant at = Instant.parse("2030-01-31T10:00:00Z");
        when(store.uses(new SupportSignInStore.UseFilter("inst-a", "staff-1", tag, at.plusSeconds(60), 1)))
                .thenReturn(List.of(new SupportSignInStore.UseRow("use-1", at, "dev@example.com", key, "staff-1",
                        "teacher", "Test Teacher", "inst-a", "ADMIN_PASSWORD", "ADMIN_PORTAL", "Wrong fee total",
                        "192.0.2.7", "TestBrowser/1.0", "SIGNED_IN", "pass-1")));
        when(store.livePasses(any())).thenReturn(List.of(new SupportSignInStore.PassRow("pass-1", "dev@example.com",
                key, at, at.plusSeconds(18000), 5, 2)));
        when(store.passExists("pass-1")).thenReturn(true);
        when(store.revokePass(eq("pass-1"), eq("platform-1"), eq("Laptop was lost"), any())).thenReturn(true);
        when(store.supportLogins("pass-1")).thenReturn(List.of(
                new SupportSignInStore.Login("rt-1", "staff-1", "s0123456789abcde")));

        try (MockedStatic<SuperAdminAuthUtil> guard = mockStatic(SuperAdminAuthUtil.class)) {
            mvc.perform(get(ADMIN + "/support-sign-ins").requestAttr("user", caller).param("institute_id", "inst-a")
                            .param("user_id", "staff-1").param("dev", tag).param("before", "2030-01-31T10:01:00Z")
                            .param("limit", "1"))
                    .andExpect(status().isOk())
                    .andExpect(content().string("{\"sign_ins\":[{\"id\":\"use-1\","
                            + "\"created_at\":\"2030-01-31T10:00:00Z\",\"dev_email\":\"dev@example.com\","
                            + "\"dev\":\"" + tag + "\",\"user_id\":\"staff-1\",\"username\":\"teacher\","
                            + "\"full_name\":\"Test Teacher\",\"institute_id\":\"inst-a\","
                            + "\"route\":\"ADMIN_PASSWORD\",\"client_name\":\"ADMIN_PORTAL\","
                            + "\"reason\":\"Wrong fee total\",\"ip\":\"192.0.2.7\","
                            + "\"user_agent\":\"TestBrowser/1.0\",\"outcome\":\"SIGNED_IN\",\"pass_id\":\"pass-1\"}],"
                            + "\"next_before\":\"2030-01-31T10:00:00Z\"}"));
            mvc.perform(get(ADMIN + "/support-passes").requestAttr("user", caller))
                    .andExpect(status().isOk())
                    .andExpect(content().string("{\"passes\":[{\"id\":\"pass-1\",\"dev_email\":\"dev@example.com\","
                            + "\"dev\":\"" + tag + "\",\"created_at\":\"2030-01-31T10:00:00Z\","
                            + "\"expires_at\":\"2030-01-31T15:00:00Z\",\"accounts\":5,\"accounts_used\":2,"
                            + "\"listed\":true}]}"));
            mvc.perform(post(ADMIN + "/support-passes/pass-1/revoke").requestAttr("user", caller)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"reason\":\"Laptop was lost\",\"end_logins\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(content().string("{\"pass_id\":\"pass-1\",\"revoked\":true,\"logins_ended\":1}"));
            guard.verify(() -> SuperAdminAuthUtil.requireSuperAdmin(caller), org.mockito.Mockito.times(3));
        }
        verify(store).closeSession("staff-1", "s0123456789abcde");
    }

    @Test
    void theListIsBoundedAndItsFiltersAreChecked() {
        when(store.uses(any())).thenReturn(List.of());
        assertNull(admin.uses(" ", "", null, null, 5000).get("next_before"));
        verify(store).uses(new SupportSignInStore.UseFilter(null, null, null, null, 100));
        admin.uses(null, null, null, null, null);
        verify(store).uses(new SupportSignInStore.UseFilter(null, null, null, null, 50));
        admin.uses(null, null, null, null, -3);
        verify(store).uses(new SupportSignInStore.UseFilter(null, null, null, null, 1));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> admin.uses(null, null, "dev@example.com", null, null)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                () -> admin.uses(null, null, null, "yesterday", null)).getStatus());
    }

    @Test
    void endingAPassNeedsAReasonAndAPass() {
        when(store.passExists("pass-1")).thenReturn(true);
        for (SignInStepRequests.EndPass bad : new SignInStepRequests.EndPass[] { null,
                new SignInStepRequests.EndPass(null, true), new SignInStepRequests.EndPass(" abc ", true),
                new SignInStepRequests.EndPass("x".repeat(501), true) }) {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class,
                    () -> admin.revoke("platform-1", "pass-1", bad)).getStatus());
        }
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class,
                () -> admin.revoke("platform-1", "unknown",
                        new SignInStepRequests.EndPass("Laptop was lost", null))).getStatus());
        verify(store, org.mockito.Mockito.never()).revokePass(any(), any(), any(), any());
    }
}
