package vacademy.io.admin_core_service.features.counselor_pool.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vacademy.io.admin_core_service.features.audience.service.LeadAssignmentNotifier;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.counselor_pool.dto.PoolNotificationSettingsDTO;
import vacademy.io.admin_core_service.features.counselor_pool.entity.CounselorPool;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.notification.dto.WhatsappRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CounsellorAssignmentMessengerTest {

    private final CounselorPoolRepository pools = mock(CounselorPoolRepository.class);
    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final NotificationService sender = mock(NotificationService.class);
    private final LeadAssignmentNotifier bell = mock(LeadAssignmentNotifier.class);
    private final AuthService auth = mock(AuthService.class);
    private final CounsellorAssignmentMessenger messenger =
            new CounsellorAssignmentMessenger(pools, institutes, sender, bell, auth, Runnable::run);

    private final CounselorPool pool = new CounselorPool();

    @BeforeEach
    void setUp() {
        pool.setInstituteId("inst");
        pool.setName("Sales");
        settings(true, true);
        when(pools.findById("pool")).thenReturn(Optional.of(pool));
        when(institutes.findById("inst")).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void settings(boolean email, boolean whatsapp) {
        PoolNotificationSettings.apply(pool, PoolNotificationSettingsDTO.builder().email(email).whatsapp(whatsapp)
                .whatsappTemplateName("lead_alert").whatsappTemplateLanguage("en")
                .whatsappTemplateVariables(Map.of("1", "lead_name", "2", "lead_phone", "3", "campaign_name"))
                .build());
    }

    private static CounsellorAssignmentMessenger.Change change(String lead, String from, String to) {
        return new CounsellorAssignmentMessenger.Change("inst", lead, from, to, "Asha", from != null,
                to == null ? Map.of() : Map.of("poolId", "pool", "leadName", "Lead <" + lead + ">",
                        "leadMobile", "919800000000", "campaignName", "Web",
                        "counselorEmail", to + "@x.com", "counselorMobile", "919811111111"));
    }

    private void commit() {
        List<TransactionSynchronization> all = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        all.forEach(TransactionSynchronization::afterCommit);
    }

    private void verifyEmails(int count) {
        verify(sender, times(count)).sendHtmlEmailViaUnified(any(), any(), any(), any(), any(), any(), any(), any());
    }

    private Map<String, String> whatsappValues() {
        ArgumentCaptor<WhatsappRequest> sent = ArgumentCaptor.forClass(WhatsappRequest.class);
        verify(sender).sendWhatsappViaUnified(sent.capture(), eq("inst"));
        assertThat(sent.getValue().getTemplateName()).isEqualTo("lead_alert");
        return sent.getValue().getUserDetails().get(0).values().iterator().next();
    }

    @Test
    void sendsNothingUntilTheChangeIsCommitted() {
        TransactionSynchronizationManager.initSynchronization();
        messenger.changed(change("l1", null, "c1"));
        verifyNoInteractions(sender);
        commit();
        verify(sender).sendHtmlEmailViaUnified(eq("c1@x.com"), contains("Lead <l1>"), contains("Lead &lt;l1&gt;"),
                eq("inst"), isNull(), isNull(), eq("UTILITY_EMAIL"), anyString());
        assertThat(whatsappValues()).containsEntry("1", "Lead <l1>").containsEntry("2", "919800000000")
                .containsEntry("3", "Web");
    }

    @Test
    void aRolledBackChangeSendsNothing() {
        TransactionSynchronizationManager.initSynchronization();
        messenger.changed(change("l1", null, "c1"));
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verifyNoInteractions(sender, bell);
    }

    @Test
    void changesOfOneTransactionAreOneMessagePerCounsellor() {
        TransactionSynchronizationManager.initSynchronization();
        messenger.changed(change("l1", null, "c1"));
        messenger.changed(change("l2", null, "c1"));
        commit();
        verifyEmails(1);
        assertThat(whatsappValues()).containsEntry("1", "2 leads").containsEntry("2", "see the CRM")
                .containsEntry("3", "Web");
    }

    @Test
    void aBatchGroupsSeparateTransactionsAndSendsAtTheEnd() {
        CounsellorAssignmentMessenger.Batch batch = messenger.openBatch();
        for (String lead : List.of("l1", "l2", "l3")) {
            messenger.within(batch, () -> {
                TransactionSynchronizationManager.initSynchronization();
                messenger.changed(change(lead, null, "c1"));
                commit();
                return null;
            });
        }
        verifyNoInteractions(sender);
        messenger.send(batch);
        verifyEmails(1);
        messenger.send(batch);
        verifyEmails(1);
    }

    @Test
    void theSameCounsellorAgainIsNotAChange() {
        messenger.changed(change("l1", "c1", "c1"));
        messenger.changed(change("l1", null, null));
        verifyNoInteractions(sender, bell);
    }

    @Test
    void bothChannelsOffSendsNeither() {
        settings(false, false);
        messenger.changed(change("l1", null, "c1"));
        verifyNoInteractions(sender);
    }

    @Test
    void anotherInstitutesPoolIsIgnored() {
        pool.setInstituteId("other");
        messenger.changed(change("l1", null, "c1"));
        verifyNoInteractions(sender);
    }

    @Test
    void aFailingEmailDoesNotStopTheWhatsapp() {
        doThrow(new RuntimeException("down")).when(sender)
                .sendHtmlEmailViaUnified(any(), any(), any(), any(), any(), any(), any(), any());
        messenger.changed(change("l1", null, "c1"));
        verify(sender).sendWhatsappViaUnified(any(WhatsappRequest.class), eq("inst"));
    }

    @Test
    void thePreviousCounsellorIsToldAfterTheirOldAlertIsCleared() {
        messenger.changed(change("l1", "c0", "c1"));
        InOrder order = inOrder(sender, bell);
        order.verify(sender).deactivateSystemAlertsForEntity("inst", LeadAssignmentNotifier.LEAD_ENTITY, "l1");
        order.verify(bell).notifyMovedAway("inst", "c0", 1, "Lead <l1>", "Asha", false);
    }

    @Test
    void anAutomaticMoveClearsTheOldAlertBeforeTheCallerRingsTheNewOne() {
        TransactionSynchronizationManager.initSynchronization();
        messenger.changed(new CounsellorAssignmentMessenger.Change("inst", "l1", "c0", "c1", "Asha", false, Map.of()));
        verify(sender).deactivateSystemAlertsForEntity("inst", LeadAssignmentNotifier.LEAD_ENTITY, "l1");
        commit();
        verify(sender, times(1)).deactivateSystemAlertsForEntity(any(), any(), any());
        verify(bell).notifyMovedAway(eq("inst"), eq("c0"), eq(1), any(), eq("Asha"), eq(false));
    }

    @Test
    void severalAdminChangesInOneTransactionClearEachOldAlertOnce() {
        TransactionSynchronizationManager.initSynchronization();
        messenger.changed(change("l1", "c0", "c1"));
        messenger.changed(change("l2", "c0", "c1"));
        commit();
        verify(sender).deactivateSystemAlertsForEntity("inst", LeadAssignmentNotifier.LEAD_ENTITY, "l1");
        verify(sender).deactivateSystemAlertsForEntity("inst", LeadAssignmentNotifier.LEAD_ENTITY, "l2");
        verify(bell).notifyMovedAway("inst", "c0", 2, null, "Asha", false);
    }

    @Test
    void unassigningTellsThePreviousCounsellorOnly() {
        messenger.changed(change("l1", "c0", null));
        verify(bell).notifyMovedAway(eq("inst"), eq("c0"), eq(1), isNull(), any(), eq(true));
        verifyEmails(0);
    }

    @Test
    void aFirstAssignmentHasNobodyToTell() {
        messenger.changed(change("l1", null, "c1"));
        verify(bell, never()).notifyMovedAway(any(), any(), anyInt(), any(), any(), eq(false));
    }

    @Test
    void whatsappNeedsATemplateAndKnownFields() {
        assertThatThrownBy(() -> PoolNotificationSettings.apply(pool,
                PoolNotificationSettingsDTO.builder().whatsapp(true).build())).isInstanceOf(VacademyException.class);
        assertThatThrownBy(() -> PoolNotificationSettings.apply(pool,
                PoolNotificationSettingsDTO.builder().whatsapp(true).whatsappTemplateName("t")
                        .whatsappTemplateVariables(Map.of("1", "salary")).build()))
                .isInstanceOf(VacademyException.class);
    }
}
