package vacademy.io.admin_core_service.features.telephony.core;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.hibernate.annotations.DynamicUpdate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.live_activity.core.LiveActivityCallRecorder;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Two messages about one call, e.g. the provider's recording callback and the AI bot's
 * report, arrive within milliseconds. applyEvent must decide on the row as it is in the
 * database, not on the copy its request read earlier: that copy put a wiped duration,
 * a wiped billed stamp and a COMPLETED over a NO_ANSWER back into the row.
 */
@ExtendWith(MockitoExtension.class)
class CallLogServiceLatestRowTest {

    private static final String ID = "2f0c8a4e-5b1d-4c7e-9f3a-6d8e1b2c4a5f";

    @Mock private TelephonyCallLogRepository repo;
    @Mock private CallBillingService billingService;
    @Mock private LiveActivityCallRecorder liveActivityCallRecorder;
    @Mock private CallTimelineWriter callTimelineWriter;
    @Mock private EntityManager entityManager;
    @InjectMocks private CallLogService service;

    @BeforeEach
    void setUp() {
        lenient().when(repo.save(any(TelephonyCallLog.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(billingService.isVoiceBillableProvider(anyString())).thenReturn(true);
    }

    /** The copy the recording-callback request read before the report committed. */
    private static TelephonyCallLog staleCopy() {
        TelephonyCallLog row = new TelephonyCallLog();
        row.setId(ID);
        row.setInstituteId("inst-1");
        row.setProviderType(ProviderType.PLIVO);
        row.setDirection("INBOUND");
        row.setStatus(CallStatus.INITIATED.name());
        return row;
    }

    /** What the bot's report had committed in the meantime. */
    private static void reportCommitted(TelephonyCallLog row) {
        row.setStatus(CallStatus.NO_ANSWER.name());
        row.setDurationSeconds(45);
        row.setCreditsBilledAt(Instant.parse("2026-12-24T11:00:00Z"));
    }

    private static NormalizedCallEvent recordingCallback() {
        return NormalizedCallEvent.builder()
                .correlationId(ID)
                .status(CallStatus.COMPLETED)
                .recordingUrl("https://example.test/rec.mp3")
                .terminationReason("in-progress")
                .build();
    }

    @Test
    void aManagedRowIsRefreshedUnderALockBeforeTheEventIsApplied() {
        TelephonyCallLog row = staleCopy();
        when(entityManager.contains(row)).thenReturn(true);
        doAnswer(inv -> { reportCommitted(inv.getArgument(0)); return null; })
                .when(entityManager).refresh(row, LockModeType.PESSIMISTIC_WRITE);

        TelephonyCallLog saved = service.applyEvent(row, recordingCallback());

        // The first terminal (the report's NO_ANSWER) stays; its duration and stamp survive.
        assertThat(saved.getStatus()).isEqualTo(CallStatus.NO_ANSWER.name());
        assertThat(saved.getDurationSeconds()).isEqualTo(45);
        assertThat(saved.getCreditsBilledAt()).isNotNull();
        assertThat(saved.getRecordingUrl()).isEqualTo("https://example.test/rec.mp3");

        InOrder order = inOrder(entityManager, repo);
        order.verify(entityManager).flush();
        order.verify(entityManager).refresh(row, LockModeType.PESSIMISTIC_WRITE);
        order.verify(repo).save(row);
        // Already stamped: no second charge attempt, and no timeline event for a non-transition.
        verify(billingService, never()).billVoiceLeg(anyString(), anyString(), anyString(), anyString(), anyInt());
        verifyNoInteractions(callTimelineWriter);
    }

    /**
     * A copy from another persistence context: the event lands on this context's instance,
     * and that instance is refreshed under the lock too. It can be a cached instance as old
     * as the copy, which find() alone would hand back unrefreshed.
     */
    @Test
    void aCopyFromOutsideThePersistenceContextIsSwappedForTheRefreshedManagedRow() {
        TelephonyCallLog stale = staleCopy();
        TelephonyCallLog cachedInContext = staleCopy();
        when(entityManager.contains(stale)).thenReturn(false);
        when(entityManager.find(TelephonyCallLog.class, ID)).thenReturn(cachedInContext);
        doAnswer(inv -> { reportCommitted(inv.getArgument(0)); return null; })
                .when(entityManager).refresh(cachedInContext, LockModeType.PESSIMISTIC_WRITE);

        TelephonyCallLog saved = service.applyEvent(stale, recordingCallback());

        assertThat(saved).isSameAs(cachedInContext);
        assertThat(saved.getStatus()).isEqualTo(CallStatus.NO_ANSWER.name());
        assertThat(saved.getDurationSeconds()).isEqualTo(45);
        assertThat(saved.getCreditsBilledAt()).isNotNull();
        InOrder order = inOrder(entityManager, repo);
        order.verify(entityManager).flush();
        order.verify(entityManager).refresh(cachedInContext, LockModeType.PESSIMISTIC_WRITE);
        order.verify(repo).save(cachedInContext);
        verify(repo, never()).save(stale);
    }

    /** Not in the database at all: applied to the copy as before, nothing to lock. */
    @Test
    void aCopyWithNoRowInTheDatabaseIsAppliedAsBefore() {
        TelephonyCallLog stale = staleCopy();
        when(entityManager.contains(stale)).thenReturn(false);
        when(entityManager.find(TelephonyCallLog.class, ID)).thenReturn(null);

        TelephonyCallLog saved = service.applyEvent(stale, NormalizedCallEvent.builder()
                .correlationId(ID).status(CallStatus.COUNSELLOR_RINGING).build());

        assertThat(saved).isSameAs(stale);
        assertThat(saved.getStatus()).isEqualTo(CallStatus.COUNSELLOR_RINGING.name());
        verify(entityManager, never()).refresh(any(), any(LockModeType.class));
        verify(repo).save(stale);
    }

    /** Nothing else committed in between: the event applies exactly as before. */
    @Test
    void withNoConcurrentWriterTheEventAppliesAsBefore() {
        TelephonyCallLog row = staleCopy();
        when(entityManager.contains(row)).thenReturn(true);

        TelephonyCallLog saved = service.applyEvent(row, NormalizedCallEvent.builder()
                .correlationId(ID).status(CallStatus.COMPLETED).durationSeconds(30).build());

        assertThat(saved.getStatus()).isEqualTo(CallStatus.COMPLETED.name());
        assertThat(saved.getDurationSeconds()).isEqualTo(30);
        verify(billingService).billVoiceLeg(eq(ID), eq("inst-1"), eq(ProviderType.PLIVO), eq("INBOUND"), eq(30));
        verify(callTimelineWriter).write(row);
    }

    /** A row created in this transaction and not yet written has nothing to reload. */
    @Test
    void aNewRowIsNotReloaded() {
        TelephonyCallLog row = staleCopy();
        row.markNew();

        service.applyEvent(row, NormalizedCallEvent.builder()
                .correlationId(ID).status(CallStatus.QUEUED).build());

        verifyNoInteractions(entityManager);
        verify(repo).save(row);
    }

    /** Writers other than applyEvent (recording copy, dispositions) rely on this. */
    @Test
    void updatesWriteOnlyTheChangedColumns() {
        assertThat(TelephonyCallLog.class.isAnnotationPresent(DynamicUpdate.class)).isTrue();
    }
}
