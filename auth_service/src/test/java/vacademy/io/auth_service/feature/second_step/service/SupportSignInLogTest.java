package vacademy.io.auth_service.feature.second_step.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.second_step.dto.SignInStepRequests;
import vacademy.io.common.health.service.SlowQueryRegistry;
import vacademy.io.common.tracing.SlowQueryLogger;
import vacademy.io.common.tracing.TracingProperties;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Both services behind the real call logger, with every call counted as slow, as they run in the
 * application: no line holds an address, a code, a challenge, a pass or a reason. The proxies also
 * show that nothing reads a field of the other service.
 */
@ExtendWith(OutputCaptureExtension.class)
class SupportSignInLogTest extends SupportSignInTestBase {

    private static <T> T proxied(T target) {
        TracingProperties props = new TracingProperties();
        props.setSlowQueryThresholdMs(0);
        props.setCriticalQueryThresholdMs(Long.MAX_VALUE);
        SlowQueryLogger aspect = new SlowQueryLogger();
        ReflectionTestUtils.setField(aspect, "tracingProperties", props);
        ReflectionTestUtils.setField(aspect, "slowQueryRegistry", new SlowQueryRegistry());
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAspect(aspect);
        return factory.getProxy();
    }

    private SupportSignInService target;

    private void wrap(String emails) {
        SupportSignInSettings settings = new SupportSignInSettings(emails, "5", "5");
        target = new SupportSignInService(challenges, store, settings, proxied(steps), gate, mailer);
        target.superAdminIds = () -> "platform-1";
        target.clock = steps.clock;
        support = proxied(target);
    }

    @Test
    void noPathPrintsAnythingThatOpensSomething(CapturedOutput output) {
        wrap(DEV);
        String first = ask("staff-1");
        refused("SUPPORT_DETAILS", HttpStatus.BAD_REQUEST, () -> send(first, "not-an-address"));
        send(first, DEV);
        String code = lastCode();
        refused("TOO_MANY_SENDS", HttpStatus.TOO_MANY_REQUESTS, () -> send(first, DEV));
        refused("WRONG_CODE", HttpStatus.UNAUTHORIZED, () -> verifyCode(first, wrong(code)));
        refused("SUPPORT_DETAILS", HttpStatus.BAD_REQUEST,
                () -> support.verify(new SignInStepRequests.SupportVerify(first, code, "abc"), FROM));
        String pass = verifyCode(first, code).getSupportPass().value();
        for (int i = 2; i <= 5; i++) {
            assertEquals("access", continueWith(ask("staff-" + i), pass).getAccessToken());
        }
        String full = ask("staff-6");
        refused("SUPPORT_PASS_FULL", HttpStatus.CONFLICT, () -> continueWith(full, pass));
        refused("SUPPORT_PASS_ENDED", HttpStatus.UNAUTHORIZED, () -> continueWith(full, "not-a-pass-value"));
        String listed = ask(staff("dev-1", DEV), SignInRoute.ADMIN_PASSWORD);
        refused("SUPPORT_REFUSED", HttpStatus.FORBIDDEN, () -> continueWith(listed, pass));
        refused("INVALID_CHALLENGE", HttpStatus.UNAUTHORIZED, () -> send("not-a-challenge-value", DEV));

        when(authManager.finishPasswordLogin(any(), any(), anyString())).thenThrow(new IllegalStateException("db"));
        String failing = ask("staff-1");
        Supplier<Object> call = () -> continueWith(failing, pass);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, call::get);
        wrap("");
        refused("METHOD_UNAVAILABLE", HttpStatus.BAD_REQUEST, () -> send(ask("staff-7"), DEV));

        String log = output.getAll();
        assertThat(log).contains("SERVICE [SupportSignInService.verify]").contains("[SignInStepService.liveChallenge]")
                .contains("[SignInStepService.resume]").contains("SERVICE [SupportSignInService.continueWithPass] FAILED");
        for (String secret : new String[] { DEV, "not-an-address", code, wrong(code), first, full, listed, failing,
                pass, "not-a-pass-value", "not-a-challenge-value", REASON, "Fee report", "192.0.2.7",
                first.substring(0, 12), pass.substring(0, 12) }) {
            assertThat(log).doesNotContain(secret);
        }
    }

    @Test
    void theRequestsPrintNothing() {
        assertEquals("SupportSend()", new SignInStepRequests.SupportSend("c", DEV).toString());
        assertEquals("SupportVerify()", new SignInStepRequests.SupportVerify("c", "1", REASON).toString());
        assertEquals("SupportContinue()", new SignInStepRequests.SupportContinue("c", "p", REASON).toString());
        assertEquals("EndPass(endLogins=true)", new SignInStepRequests.EndPass(REASON, true).toString());
    }
}
