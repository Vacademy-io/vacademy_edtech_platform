package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import com.fasterxml.jackson.databind.ObjectMapper;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.audience.entity.OAuthConnectState;
import vacademy.io.admin_core_service.features.audience.repository.OAuthConnectStateRepository;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;
import vacademy.io.admin_core_service.features.institute.service.setting.ConnectedWhatsAppNumber;
import vacademy.io.admin_core_service.features.institute.service.setting.WhatsAppSettingService;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppChannelClient.Claim;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.CompleteRequest;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.PinRequest;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Result;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.Grant;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.MetaConnectException;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.PhoneNumber;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** An institute ends up fully connected or exactly as it was, and nobody else's number is touched. */
class WhatsAppConnectServiceTest {

    private static final String INSTITUTE = "inst-1";
    private static final String ACCOUNT = "11111111";
    private static final String NUMBER = "22222222";
    private static final String OTHER_NUMBER = "33333333";
    private static final CompleteRequest REQUEST = new CompleteRequest("code-1", ACCOUNT, NUMBER, false, false);

    private final WhatsAppConnectMetaClient meta = mock(WhatsAppConnectMetaClient.class);
    private final WhatsAppChannelClient channels = mock(WhatsAppChannelClient.class);
    private final WhatsAppSettingService settings = mock(WhatsAppSettingService.class);
    private final OAuthConnectStateRepository sessions = mock(OAuthConnectStateRepository.class);
    private final TokenEncryptionService encryption = mock(TokenEncryptionService.class);
    private final LockProvider locks = mock(LockProvider.class);
    private final SimpleLock lock = mock(SimpleLock.class);
    private final WhatsAppConnectService service = serviceFor(INSTITUTE);

    private WhatsAppConnectService serviceFor(String institutes) {
        return new WhatsAppConnectService(new WhatsAppConnectProperties("app-1", "secret-1", "config-1",
                "https://hook.example.com/x", institutes, "https://dash.example.com"), meta, channels, settings, sessions,
                encryption, mock(PlatformTransactionManager.class), locks, new ObjectMapper());
    }

    @BeforeEach
    void aGrantedFreeNumber() {
        when(locks.lock(any())).thenReturn(Optional.of(lock));
        when(meta.isSubscribed("token-1", ACCOUNT, "app-1")).thenReturn(true);
        when(meta.exchangeCode("app-1", "secret-1", "code-1")).thenReturn("token-1");
        when(meta.grant("app-1", "secret-1", "token-1")).thenReturn(new Grant(true, "app-1", List.of(ACCOUNT)));
        when(meta.phoneNumberIds("token-1", ACCOUNT)).thenReturn(List.of(NUMBER));
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(false));
        when(channels.claim(NUMBER, INSTITUTE, "+91 90000 00001")).thenReturn(Claim.NEW);
        when(encryption.encrypt(anyString())).thenAnswer(i -> "enc:" + i.getArgument(0));
        when(encryption.decrypt(anyString())).thenAnswer(i -> i.<String>getArgument(0).substring(4));
        when(sessions.save(any())).thenAnswer(i -> {
            OAuthConnectState s = i.getArgument(0);
            s.setId("session-1");
            return s;
        });
    }

    private static PhoneNumber number(boolean onBusinessApp) {
        return new PhoneNumber(NUMBER, "+91 90000 00001", "Demo School", "GREEN", "CONNECTED", onBusinessApp);
    }

    private void refused(HttpStatus status, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(VacademyException.class,
                e -> assertThat(e.getStatus()).isEqualTo(status));
    }

    private void nothingChangedAtMeta() {
        verify(meta, never()).subscribe(any(), any(), any(), any());
        verify(meta, never()).unsubscribe(any(), any());
        verify(meta, never()).register(any(), any(), any());
        verify(settings, never()).saveConnectedNumber(any(), any());
    }

    @Test
    void connectsAndSavesTheSettingsLast() {
        Result result = service.complete(INSTITUTE, "u-1", REQUEST);

        assertThat(result.state()).isEqualTo("CONNECTED");
        assertThat(result.connection().verifiedName()).isEqualTo("Demo School");
        InOrder order = inOrder(channels, meta, settings);
        order.verify(channels).claim(NUMBER, INSTITUTE, "+91 90000 00001");
        order.verify(meta).subscribe(eq("token-1"), eq(ACCOUNT), eq("https://hook.example.com/x"), anyString());
        ArgumentCaptor<String> pin = ArgumentCaptor.forClass(String.class);
        order.verify(meta).register(eq("token-1"), eq(NUMBER), pin.capture());
        ArgumentCaptor<ConnectedWhatsAppNumber> saved = ArgumentCaptor.forClass(ConnectedWhatsAppNumber.class);
        order.verify(settings).saveConnectedNumber(eq(INSTITUTE), saved.capture());
        order.verify(channels).refresh(NUMBER, INSTITUTE);
        assertThat(pin.getValue()).matches("\\d{6}").isEqualTo(saved.getValue().pin());
        assertThat(saved.getValue().accountId()).isEqualTo(ACCOUNT);
        assertThat(saved.getValue().toString()).doesNotContain("token-1").doesNotContain(pin.getValue());
        verify(channels, never()).release(any(), any());
    }

    @Test
    void anInstituteWithWhatsAppSetUpIsNeverTouched() {
        when(settings.hasAnyProvider(INSTITUTE)).thenReturn(true);
        refused(HttpStatus.CONFLICT, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        refused(HttpStatus.CONFLICT, () -> service.completeWithPin(INSTITUTE, "u-1", new PinRequest("s", "123456")));
        assertThat(service.status(INSTITUTE).available()).isFalse();
        verifyNoInteractions(meta, channels);
    }

    @Test
    void offForInstitutesThatAreNotNamed() {
        for (String on : new String[]{"", "inst-2"}) {
            WhatsAppConnectService off = serviceFor(on);
            assertThat(off.status(INSTITUTE).available()).isFalse();
            refused(HttpStatus.FORBIDDEN, () -> off.complete(INSTITUTE, "u-1", REQUEST));
        }
        assertThat(serviceFor("*").status(INSTITUTE).available()).isTrue();
        verifyNoInteractions(meta, channels);
    }

    @Test
    void idsThatWereNotGrantedAreRefused() {
        refused(HttpStatus.BAD_REQUEST,
                () -> service.complete(INSTITUTE, "u-1", new CompleteRequest("code-1", "99999999", NUMBER, false, false)));
        refused(HttpStatus.BAD_REQUEST,
                () -> service.complete(INSTITUTE, "u-1", new CompleteRequest("code-1", ACCOUNT, "99999999", false, false)));
        refused(HttpStatus.BAD_REQUEST, () -> service.complete(INSTITUTE, "u-1", new CompleteRequest(" ", null, null, false, false)));
        when(meta.grant(any(), any(), any())).thenReturn(new Grant(true, "another-app", List.of(ACCOUNT)));
        refused(HttpStatus.BAD_REQUEST, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        verifyNoInteractions(channels);
        nothingChangedAtMeta();
    }

    @Test
    void withoutIdsTheOnlyGrantedOnesAreUsed() {
        assertThat(service.complete(INSTITUTE, "u-1", new CompleteRequest("code-1", null, null, false, false)).state())
                .isEqualTo("CONNECTED");
        when(meta.phoneNumberIds("token-1", ACCOUNT)).thenReturn(List.of(NUMBER, OTHER_NUMBER));
        refused(HttpStatus.BAD_REQUEST,
                () -> service.complete(INSTITUTE, "u-1", new CompleteRequest("code-1", null, null, false, false)));
    }

    private ConnectedWhatsAppNumber savedNumber() {
        ArgumentCaptor<ConnectedWhatsAppNumber> saved = ArgumentCaptor.forClass(ConnectedWhatsAppNumber.class);
        verify(settings).saveConnectedNumber(eq(INSTITUTE), saved.capture());
        return saved.getValue();
    }

    @Test
    void aNumberOnThePhoneAppIsNeverRegisteredWhoeverSaysSo() {
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(true));
        assertThat(service.complete(INSTITUTE, "u-1", REQUEST).connection().onPhoneApp()).isTrue();
        assertThat(savedNumber().pin()).isEmpty();

        reset(settings);
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(false));
        service.complete(INSTITUTE, "u-1", new CompleteRequest("code-1", ACCOUNT, NUMBER, true, true));
        assertThat(savedNumber().onPhoneApp()).isTrue();
        verify(meta, never()).register(any(), any(), any());
    }

    @Test
    void thePhonesDataIsAskedForOnceTheNumberIsSaved() {
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(true));
        service.complete(INSTITUTE, "u-1", REQUEST);
        InOrder order = inOrder(settings, channels, meta);
        order.verify(settings).saveConnectedNumber(eq(INSTITUTE), any());
        order.verify(channels).refresh(NUMBER, INSTITUTE);
        order.verify(meta).requestPhoneAppData("token-1", NUMBER, "smb_app_state_sync");
        order.verify(meta).requestPhoneAppData("token-1", NUMBER, "history");
        order.verify(settings).savePhoneSync(INSTITUTE, "DONE");
    }

    @Test
    void oldChatsAreAskedForWithoutTheContactsAndTriedAgainLater() {
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(true));
        doThrow(new MetaConnectException("busy", 2)).when(meta).requestPhoneAppData("token-1", NUMBER, "history");
        service.complete(INSTITUTE, "u-1", REQUEST);
        verify(settings).savePhoneSync(INSTITUTE, "CONTACTS");
        doNothing().when(meta).requestPhoneAppData("token-1", NUMBER, "history");
        doThrow(new MetaConnectException("no", 100)).when(meta).requestPhoneAppData("token-1", NUMBER, "smb_app_state_sync");
        connectedOnPhone(Instant.now(), "");
        service.health(INSTITUTE);
        verify(settings).savePhoneSync(INSTITUTE, "DONE");
    }

    @Test
    void aClickOnThePhoneAppThatMetaDoesNotConfirmRegistersNothing() {
        refused(HttpStatus.CONFLICT, () -> service.complete(INSTITUTE, "u-1",
                new CompleteRequest("code-1", ACCOUNT, NUMBER, false, true)));
        nothingChangedAtMeta();
        verifyNoInteractions(channels);
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(true));
        assertThat(service.complete(INSTITUTE, "u-1", new CompleteRequest("code-1", ACCOUNT, NUMBER, false, true))
                .connection().onPhoneApp()).isTrue();
        verify(meta, never()).register(any(), any(), any());
    }

    @Test
    void aNewNumberIsNotAskedForPhoneData() {
        service.complete(INSTITUTE, "u-1", REQUEST);
        verify(meta, never()).requestPhoneAppData(any(), any(), any());
    }

    @Test
    void refusedPhoneDataNeverUndoesTheConnection() {
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(true));
        doThrow(new MetaConnectException("no", 100)).when(meta).requestPhoneAppData(any(), any(), any());
        assertThat(service.complete(INSTITUTE, "u-1", REQUEST).state()).isEqualTo("CONNECTED");
        verify(meta).requestPhoneAppData("token-1", NUMBER, "history");
        verify(settings, never()).savePhoneSync(any(), any());
        verify(meta, never()).unsubscribe(any(), any());
        verify(channels, never()).release(any(), any());
    }

    private void connectedOnPhone(Instant since, String phoneSync) {
        when(settings.connectedNumber(INSTITUTE)).thenReturn(Optional.of(new ConnectedWhatsAppNumber("token-1", "app-1",
                ACCOUNT, NUMBER, "+91 90000 00001", "Demo School", "", since.toString(), true, phoneSync)));
    }

    @Test
    void openingTheSettingsMakesUpForPhoneDataNotAskedFor() {
        when(meta.phoneNumber("token-1", NUMBER)).thenReturn(number(true));
        connectedOnPhone(Instant.now().minusSeconds(3600), "CONTACTS");
        assertThat(service.health(INSTITUTE).working()).isTrue();
        verify(meta, never()).requestPhoneAppData("token-1", NUMBER, "smb_app_state_sync");
        verify(meta).requestPhoneAppData("token-1", NUMBER, "history");

        connectedOnPhone(Instant.now().minusSeconds(3600), "DONE");
        service.health(INSTITUTE);
        connectedOnPhone(Instant.now().minusSeconds(25 * 3600), "");
        service.health(INSTITUTE);
        verify(meta, times(1)).requestPhoneAppData(any(), any(), any());
    }

    @Test
    void aNumberUnlinkedOnThePhoneIsReported() {
        connectedOnPhone(Instant.now(), "DONE");
        assertThat(service.health(INSTITUTE).working()).isFalse();
        assertThat(service.health(INSTITUTE).problem()).contains("no longer linked");
    }

    @Test
    void anotherInstitutesNumberIsRefusedBeforeAnyChange() {
        when(channels.claim(any(), any(), any())).thenReturn(Claim.IN_USE_ELSEWHERE);
        refused(HttpStatus.CONFLICT, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        nothingChangedAtMeta();
        verify(channels, never()).release(any(), any());
    }

    @Test
    void anAccountWithANumberAlreadyInVacademyIsRefusedBeforeAnyChange() {
        when(meta.phoneNumberIds("token-1", ACCOUNT)).thenReturn(List.of(NUMBER, OTHER_NUMBER));
        when(channels.anyInUse(List.of(OTHER_NUMBER))).thenReturn(true);
        refused(HttpStatus.CONFLICT, () -> service.complete(INSTITUTE, "u-1", REQUEST));

        when(channels.anyInUse(any())).thenThrow(new IllegalStateException("unknown"));
        refused(HttpStatus.BAD_GATEWAY, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        verify(channels, never()).claim(any(), any(), any());
        nothingChangedAtMeta();
    }

    @Test
    void anUnknownOwnerIsNotGuessed() {
        when(channels.claim(any(), any(), any())).thenThrow(new IllegalStateException("down"));
        refused(HttpStatus.BAD_GATEWAY, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        nothingChangedAtMeta();
    }

    @Test
    void aRefusedRegistrationTakesEverythingBack() {
        doThrow(new MetaConnectException("Not allowed (100)", 100)).when(meta).register(any(), any(), any());
        assertThatThrownBy(() -> service.complete(INSTITUTE, "u-1", REQUEST)).hasMessageContaining("Not allowed");
        verify(channels).release(NUMBER, INSTITUTE);
        verify(meta).unsubscribe("token-1", ACCOUNT);
        verify(settings, never()).saveConnectedNumber(any(), any());
    }

    @Test
    void settingsThatCannotBeSavedTakeEverythingBack() {
        doThrow(new VacademyException(HttpStatus.CONFLICT, "already set up")).when(settings)
                .saveConnectedNumber(any(), any());
        refused(HttpStatus.CONFLICT, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        verify(channels).release(NUMBER, INSTITUTE);
        verify(meta).unsubscribe("token-1", ACCOUNT);
    }

    @Test
    void aSecondAttemptBesideTheFirstIsRefused() {
        when(locks.lock(any())).thenReturn(Optional.empty());
        refused(HttpStatus.CONFLICT, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        refused(HttpStatus.CONFLICT, () -> service.completeWithPin(INSTITUTE, "u-1", new PinRequest("s", "123456")));
        refused(HttpStatus.CONFLICT, () -> service.disconnect(INSTITUTE));
        verifyNoInteractions(meta, channels, settings);
    }

    @Test
    void theLockIsFreedWhenAnAttemptFails() {
        when(meta.exchangeCode(any(), any(), any())).thenThrow(new MetaConnectException("expired", 100));
        refused(HttpStatus.BAD_GATEWAY, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        verify(lock).unlock();
    }

    @Test
    void aNumberThatEndedUpConnectedIsNotTakenBack() {
        connected();
        doThrow(new IllegalStateException("answer lost")).when(settings).saveConnectedNumber(any(), any());
        assertThatThrownBy(() -> service.complete(INSTITUTE, "u-1", REQUEST)).isInstanceOf(IllegalStateException.class);
        verify(channels, never()).release(any(), any());
        verify(meta, never()).unsubscribe(any(), any());
    }

    @Test
    void aNumberTypedInByHandElsewhereIsRefusedBeforeAnyChange() {
        when(settings.isNumberInAnotherInstitute(INSTITUTE, NUMBER)).thenReturn(true);
        refused(HttpStatus.CONFLICT, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        verify(channels, never()).claim(any(), any(), any());
        nothingChangedAtMeta();
    }

    @Test
    void anEarlierNumberOnRecordIsRefusedBeforeAnyChange() {
        when(channels.claim(any(), any(), any())).thenReturn(Claim.OLD_NUMBER_ON_RECORD);
        assertThatThrownBy(() -> service.complete(INSTITUTE, "u-1", REQUEST)).hasMessageContaining("earlier WhatsApp number");
        nothingChangedAtMeta();
    }

    @Test
    void theSameNumberGetsTheSamePinEveryTime() {
        service.complete(INSTITUTE, "u-1", REQUEST);
        service.complete(INSTITUTE, "u-1", REQUEST);
        ArgumentCaptor<String> pin = ArgumentCaptor.forClass(String.class);
        verify(meta, org.mockito.Mockito.times(2)).register(eq("token-1"), eq(NUMBER), pin.capture());
        assertThat(pin.getAllValues()).allMatch(p -> p.equals(pin.getAllValues().get(0)));
    }

    @Test
    void aNumberTheInstituteAlreadyHadIsNotReleased() {
        when(channels.claim(any(), any(), any())).thenReturn(Claim.ALREADY_OURS);
        doThrow(new MetaConnectException("no", 1)).when(meta).subscribe(any(), any(), any(), any());
        refused(HttpStatus.BAD_GATEWAY, () -> service.complete(INSTITUTE, "u-1", REQUEST));
        verify(channels, never()).release(any(), any());
        verify(meta, never()).unsubscribe(any(), any());
    }

    @Test
    void aNumberWithAPinAsksForItAndThenConnects() {
        doThrow(new MetaConnectException("PIN mismatch", 133005)).when(meta).register(any(), any(), any());
        Result asked = service.complete(INSTITUTE, "u-1", REQUEST);
        assertThat(asked.state()).isEqualTo("PIN_NEEDED");
        ArgumentCaptor<OAuthConnectState> session = ArgumentCaptor.forClass(OAuthConnectState.class);
        verify(sessions).save(session.capture());
        assertThat(session.getValue().getUserTokenEnc()).isEqualTo("enc:token-1");

        when(sessions.findValidById(eq("session-1"), any())).thenReturn(Optional.of(session.getValue()));
        assertThat(service.completeWithPin(INSTITUTE, "u-1", new PinRequest("session-1", "111111")).sessionId())
                .as("a wrong PIN keeps the session").isEqualTo("session-1");

        org.mockito.Mockito.doNothing().when(meta).register("token-1", NUMBER, "654321");
        Result done = service.completeWithPin(INSTITUTE, "u-1", new PinRequest("session-1", "654321"));
        assertThat(done.state()).isEqualTo("CONNECTED");
        verify(sessions).deleteById("session-1");
    }

    @Test
    void aPinSessionBelongsToItsInstitute() {
        OAuthConnectState session = OAuthConnectState.builder().id("session-1").instituteId("inst-2")
                .vendor(WhatsAppConnectService.SESSION_VENDOR).build();
        when(sessions.findValidById(eq("session-1"), any())).thenReturn(Optional.of(session));
        refused(HttpStatus.CONFLICT,
                () -> service.completeWithPin(INSTITUTE, "u-1", new PinRequest("session-1", "123456")));
        session.setInstituteId(INSTITUTE);
        session.setVendor("META_LEAD_ADS");
        refused(HttpStatus.CONFLICT,
                () -> service.completeWithPin(INSTITUTE, "u-1", new PinRequest("session-1", "123456")));
        refused(HttpStatus.BAD_REQUEST,
                () -> service.completeWithPin(INSTITUTE, "u-1", new PinRequest("session-1", "12345")));
        verifyNoInteractions(meta, channels);
    }

    private void connected() {
        when(settings.connectedNumber(INSTITUTE)).thenReturn(Optional.of(new ConnectedWhatsAppNumber("token-1", "app-1",
                ACCOUNT, NUMBER, "+91 90000 00001", "Demo School", "123456", "2026-12-28T00:00:00Z",
            false, "")));
    }

    @Test
    void disconnectingFreesTheNumberEvenWhenMetaRefuses() {
        connected();
        doThrow(new MetaConnectException("gone", 190)).when(meta).unsubscribe(any(), any());
        service.disconnect(INSTITUTE);
        verify(settings).removeConnectedNumber(INSTITUTE);
        verify(channels).release(NUMBER, INSTITUTE);
    }

    @Test
    void disconnectingLeavesAnAccountAnotherNumberUses() {
        connected();
        when(meta.phoneNumberIds("token-1", ACCOUNT)).thenReturn(List.of(NUMBER, OTHER_NUMBER));
        when(channels.anyInUse(List.of(OTHER_NUMBER))).thenReturn(true);
        service.disconnect(INSTITUTE);
        when(channels.anyInUse(any())).thenThrow(new IllegalStateException("unknown"));
        service.disconnect(INSTITUTE);
        verify(meta, never()).unsubscribe(any(), any());
    }

    @Test
    void aConnectedInstituteSeesItsNumberAndNoKeys() throws Exception {
        connected();
        String json = new ObjectMapper().writeValueAsString(service.status(INSTITUTE));
        assertThat(json).contains("+91 90000 00001").doesNotContain("token-1").doesNotContain("123456");
    }

    @Test
    void healthTellsMetasReason() {
        connected();
        assertThat(service.health(INSTITUTE).working()).isTrue();
        when(meta.isSubscribed("token-1", ACCOUNT, "app-1")).thenReturn(false);
        assertThat(service.health(INSTITUTE).problem()).contains("Incoming messages");
        when(meta.phoneNumber("token-1", NUMBER)).thenThrow(new MetaConnectException("Token expired (190)", 190));
        assertThat(service.health(INSTITUTE).working()).isFalse();
        assertThat(service.health(INSTITUTE).problem()).contains("Token expired");
    }
}
