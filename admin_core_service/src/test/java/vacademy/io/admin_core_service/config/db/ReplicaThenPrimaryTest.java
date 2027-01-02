package vacademy.io.admin_core_service.config.db;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Which transactions a lookup runs in: read-only (the replica) first, then one that is not. */
class ReplicaThenPrimaryTest {

    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final ReplicaThenPrimary lookup = new ReplicaThenPrimary(transactionManager);
    private final AtomicInteger reads = new AtomicInteger();

    private List<TransactionDefinition> transactions() {
        ArgumentCaptor<TransactionDefinition> defs = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, atLeastOnce()).getTransaction(defs.capture());
        return defs.getAllValues();
    }

    private List<Boolean> readOnlyFlags() {
        return transactions().stream().map(TransactionDefinition::isReadOnly).toList();
    }

    @Test
    void theReplicaAnswersWhenItHasTheRow() {
        Optional<String> found = lookup.find(() -> {
            reads.incrementAndGet();
            return Optional.of("row");
        });
        assertEquals(Optional.of("row"), found);
        assertEquals(1, reads.get());
        assertEquals(List.of(true), readOnlyFlags());
    }

    @Test
    void aMissOnTheReplicaIsReadOnceFromThePrimary() {
        Optional<String> found = lookup.find(() ->
                reads.incrementAndGet() == 1 ? Optional.empty() : Optional.of("row"));
        assertEquals(Optional.of("row"), found);
        assertEquals(2, reads.get());
        // first the replica (read-only), then the primary
        assertEquals(List.of(true, false), readOnlyFlags());
    }

    @Test
    void eachReadHasATransactionOfItsOwn() {
        lookup.find(() -> Optional.empty());
        // REQUIRES_NEW: the second read must not join the first one's connection
        assertTrue(transactions().stream().allMatch(d ->
                d.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
    }

    @Test
    void aRowThatIsNowhereIsStillNotFound() {
        Optional<String> found = lookup.find(() -> {
            reads.incrementAndGet();
            return Optional.empty();
        });
        assertTrue(found.isEmpty());
        assertEquals(2, reads.get());
        assertEquals(List.of(true, false), readOnlyFlags());
    }

    @Test
    void aReadThatAnswersNullIsAMissAndNotAnError() {
        assertTrue(lookup.find(() -> null).isEmpty());
    }

    @Test
    void insideACallersTransactionItReadsOnceInThatTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            Optional<String> found = lookup.find(() -> {
                reads.incrementAndGet();
                return Optional.empty();
            });
            assertTrue(found.isEmpty());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertEquals(1, reads.get());
        verifyNoInteractions(transactionManager);
    }
}
