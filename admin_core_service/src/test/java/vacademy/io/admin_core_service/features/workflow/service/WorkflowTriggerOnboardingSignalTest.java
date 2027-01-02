package vacademy.io.admin_core_service.features.workflow.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.onboarding.autostart.OnboardingStartSignal;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowNodeMappingRepository;
import vacademy.io.admin_core_service.features.workflow.repository.WorkflowTriggerRepository;
import vacademy.io.admin_core_service.features.workflow.service.idempotency.IdempotencyStrategyFactory;
import vacademy.io.admin_core_service.features.workflow.util.WorkflowSubjectResolver;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A flow is chosen from what the caller saved, so the signal must not overtake the caller's transaction. */
class WorkflowTriggerOnboardingSignalTest {

    private static final List<String> LOG = new ArrayList<>();

    private AnnotationConfigApplicationContext context;
    private WorkflowTriggerService service;
    private TransactionTemplate caller;

    @BeforeEach
    void start() {
        LOG.clear();
        context = new AnnotationConfigApplicationContext(Config.class);
        service = context.getBean(WorkflowTriggerService.class);
        caller = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
    }

    @AfterEach
    void stop() {
        context.close();
    }

    @Test
    void waitsForTheCallersCommitWhileWorkflowsRunInTheirOwnTransaction() {
        caller.executeWithoutResult(s -> newLead());
        assertEquals(List.of("begin 1", "begin 2", "workflows", "commit 2", "commit 1", "signal"), LOG);
    }

    @Test
    void isDroppedWhenTheCallerRollsBack() {
        caller.executeWithoutResult(s -> {
            newLead();
            s.setRollbackOnly();
        });
        assertEquals(List.of("begin 1", "begin 2", "workflows", "commit 2", "rollback 1"), LOG);
    }

    @Test
    void goesOutAtOnceWithoutATransaction() {
        newLead();
        assertEquals(List.of("signal", "begin 1", "workflows", "commit 1"), LOG);
    }

    private void newLead() {
        service.handleTriggerEvents("AUDIENCE_LEAD_SUBMISSION", "list", "inst",
                Map.of("userId", "u1", "responseId", "lead1"));
    }

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean
        WorkflowTriggerService service() {
            return new WorkflowTriggerService();
        }

        @Bean
        WorkflowTriggerRepository triggers() {
            WorkflowTriggerRepository triggers = mock(WorkflowTriggerRepository.class);
            when(triggers.findSpecificTriggers(any(), any(), any(), any())).thenAnswer(i -> {
                LOG.add("workflows");
                return List.of();
            });
            return triggers;
        }

        @Bean
        WorkflowEngineService engine() {
            return mock(WorkflowEngineService.class);
        }

        @Bean
        IdempotencyService idempotency() {
            return mock(IdempotencyService.class);
        }

        @Bean
        WorkflowNodeMappingRepository nodes() {
            return mock(WorkflowNodeMappingRepository.class);
        }

        @Bean
        IdempotencyStrategyFactory strategies() {
            return mock(IdempotencyStrategyFactory.class);
        }

        @Bean
        WorkflowSubjectResolver subjects() {
            return mock(WorkflowSubjectResolver.class);
        }

        @Bean
        Listener listener() {
            return new Listener();
        }

        @Bean
        PlatformTransactionManager transactions() {
            return new LoggingTransactions();
        }
    }

    static class Listener {
        @EventListener
        public void on(OnboardingStartSignal signal) {
            LOG.add("signal");
        }
    }

    /** Numbers each transaction and writes down when it begins and ends. */
    static class LoggingTransactions extends AbstractPlatformTransactionManager {
        private final Deque<Integer> open = new ArrayDeque<>();
        private int count;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return !open.isEmpty();
        }

        @Override
        protected Object doSuspend(Object transaction) {
            return transaction;
        }

        @Override
        protected void doResume(Object transaction, Object suspended) {
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            open.push(++count);
            LOG.add("begin " + count);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            LOG.add("commit " + open.pop());
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            LOG.add("rollback " + open.pop());
        }
    }
}
