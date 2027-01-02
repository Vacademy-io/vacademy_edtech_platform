package vacademy.io.admin_core_service.features.telephony.core;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.live_session.provider.entity.AppConfig;
import vacademy.io.admin_core_service.features.live_session.provider.repository.AppConfigRepository;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Kashi, 2026-12-21: the Plivo balance ran out mid-evening and nobody was told. */
class TelephonyBalanceAlertServiceTest {

    private final Map<String, AppConfig> store = new HashMap<>();
    private NotificationService mail;
    private TelephonyBalanceAlertService alert;

    @BeforeEach
    void setUp() {
        AppConfigRepository repo = mock(AppConfigRepository.class);
        when(repo.findByConfigKey(anyString())).thenAnswer(i -> Optional.ofNullable(store.get((String) i.getArgument(0))));
        when(repo.getIntConfig(anyString(), anyInt())).thenAnswer(i -> Optional.ofNullable(store.get((String) i.getArgument(0)))
                .map(c -> c.getIntValue(i.getArgument(1))).orElse(i.getArgument(1)));
        when(repo.save(any())).thenAnswer(i -> { AppConfig c = i.getArgument(0); store.put(c.getConfigKey(), c); return c; });
        mail = mock(NotificationService.class);
        alert = new TelephonyBalanceAlertService();
        ReflectionTestUtils.setField(alert, "config", repo);
        ReflectionTestUtils.setField(alert, "notifications", mail);
        store.put(TelephonyBalanceAlertService.KEY_EMAILS,
                AppConfig.builder().configKey(TelephonyBalanceAlertService.KEY_EMAILS).configValue("a@x.io, b@x.io").build());
        store.put(TelephonyBalanceAlertService.KEY_INSTITUTE,
                AppConfig.builder().configKey(TelephonyBalanceAlertService.KEY_INSTITUTE).configValue("inst-vac").build());
    }

    @Test
    void theMailIsSentFromTheConfiguredInstitute() {
        alert.checkRows(List.of(plivo(1)));
        verify(mail, times(2)).sendUnified(argThat(r -> "inst-vac".equals(r.getInstituteId())));
    }

    @Test
    void noSendingInstituteMeansNoMail() {
        store.remove(TelephonyBalanceAlertService.KEY_INSTITUTE);
        alert.checkRows(List.of(plivo(1)));
        verify(mail, never()).sendUnified(any());
    }

    private static Map<String, Object> plivo(double balance) {
        Map<String, Object> r = new HashMap<>();
        r.put("vendor", "Plivo"); r.put("account", "Vacademy master account"); r.put("status", "ok");
        r.put("balance", balance); r.put("currency", "USD");
        return r;
    }

    @Test
    void aLowBalanceMailsEveryRecipientOnce() {
        alert.checkRows(List.of(plivo(42.5)));
        alert.checkRows(List.of(plivo(41.0)));
        verify(mail, times(2)).sendUnified(any(UnifiedSendRequest.class));
    }

    @Test
    void aHealthyBalanceIsQuiet() {
        alert.checkRows(List.of(plivo(500)));
        verify(mail, never()).sendUnified(any());
    }

    @Test
    void theThresholdComesFromAppConfig() {
        store.put(TelephonyBalanceAlertService.KEY_USD,
                AppConfig.builder().configKey(TelephonyBalanceAlertService.KEY_USD).configValue("600").build());
        alert.checkRows(List.of(plivo(500)));
        verify(mail, times(2)).sendUnified(any());
    }

    @Test
    void anUnreadableRowNeverAlerts() {
        Map<String, Object> r = plivo(0); r.put("status", "error"); r.put("balance", null);
        alert.checkRows(List.of(r));
        verify(mail, never()).sendUnified(any());
    }

    @Test
    void refusalsMailOncePerHalfHour() {
        alert.providerRefusedForBalance("inst-1", "402 Payment Required");
        alert.providerRefusedForBalance("inst-1", "402 Payment Required");
        verify(mail, times(2)).sendUnified(any());
    }

    @Test
    void noRecipientsMeansNoMailAndNoError() {
        store.remove(TelephonyBalanceAlertService.KEY_EMAILS);
        alert.checkRows(List.of(plivo(1)));
        alert.providerRefusedForBalance("inst-1", "x");
        verify(mail, never()).sendUnified(any());
    }
}
