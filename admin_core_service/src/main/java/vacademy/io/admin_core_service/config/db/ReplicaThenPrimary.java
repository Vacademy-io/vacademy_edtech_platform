package vacademy.io.admin_core_service.config.db;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Reads a row from the read replica and, when the replica does not have it, once from the primary.
 *
 * <p>A read-only transaction goes to the read replica ({@link ReplicationRoutingDataSource}),
 * which is a moment behind the primary: usually a few milliseconds, at times some hundreds. A
 * row written a moment ago can be missing there. Use this for a lookup that may follow the write
 * within a second and where "not found" has a cost.
 *
 * <p>It was written for the row of an incoming call. The row is saved when the call arrives and
 * the voice bot asks for it about a tenth of a second later. When the replica did not have the
 * row yet the bot was told "Unknown call" and hung up on the caller (December 2026).
 *
 * <p>Inside a caller's own transaction the read stays in that transaction, so it sees what the
 * caller wrote and goes where that transaction goes.
 *
 * <p>The second read reaches the primary because a connection is taken for each transaction
 * ({@code hibernate.connection.handling_mode=DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION}
 * in the live profile). With a connection held for the whole request it would ask the replica
 * again.
 */
@Component
public class ReplicaThenPrimary {

    private final PlatformTransactionManager transactionManager;

    public ReplicaThenPrimary(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    /** {@code read} runs once when the replica has the row, and a second time when it does not. */
    public <T> Optional<T> find(Supplier<Optional<T>> read) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return orEmpty(read.get());
        }
        Optional<T> found = inOwnTransaction(read, true);
        return found.isPresent() ? found : inOwnTransaction(read, false);
    }

    /** One short transaction of its own: read-only = the replica, otherwise the primary. */
    private <T> Optional<T> inOwnTransaction(Supplier<Optional<T>> read, boolean fromReplica) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(fromReplica);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return orEmpty(tx.execute(status -> read.get()));
    }

    private static <T> Optional<T> orEmpty(Optional<T> found) {
        return found == null ? Optional.empty() : found;
    }
}
