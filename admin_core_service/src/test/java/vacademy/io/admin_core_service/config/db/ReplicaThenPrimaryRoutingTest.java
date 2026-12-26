package vacademy.io.admin_core_service.config.db;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.replicaprobe.ProbeCall;
import testsupport.replicaprobe.ProbeCallRepository;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lookup against two real databases behind the real routing: one stands for the primary, the
 * other for a read replica that has not received the newest row yet. A mock cannot show where a
 * read goes; this does. The lookups run twice: on their own, and the way a web request runs
 * them, with one entity manager held for the whole request (open-in-view).
 */
class ReplicaThenPrimaryRoutingTest {

    private static final String HANDLING_MODE = "hibernate.connection.handling_mode";
    private static final String PER_TRANSACTION = "DELAYED_ACQUISITION_AND_RELEASE_AFTER_TRANSACTION";

    /** In both databases, so the row's {@code source} says which one answered. */
    private static final String OLD_CALL = "old-call";
    /** Written a moment ago: the primary has it, the replica does not yet. */
    private static final String NEW_CALL = "new-call";

    /**
     * Not a {@code @Configuration}: the application scans {@code vacademy.io.*} for those, and a
     * test that starts the whole application must not pick this one up. The beans therefore
     * reach each other as method parameters.
     */
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = ProbeCallRepository.class)
    static class Wiring {

        private static DataSource database(String source, boolean withTheNewCall) {
            DriverManagerDataSource db = new DriverManagerDataSource(
                    "jdbc:h2:mem:" + source + "_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
            JdbcTemplate jdbc = new JdbcTemplate(db);
            jdbc.execute("CREATE TABLE probe_call (id VARCHAR(64) PRIMARY KEY, source VARCHAR(16))");
            jdbc.update("INSERT INTO probe_call (id, source) VALUES (?, ?)", OLD_CALL, source);
            if (withTheNewCall) {
                jdbc.update("INSERT INTO probe_call (id, source) VALUES (?, ?)", NEW_CALL, source);
            }
            return db;
        }

        @Bean
        DataSource primaryDb() {
            return database("primary", true);
        }

        @Bean
        DataSource replicaDb() {
            return database("replica", false);
        }

        /** The same two layers as DataSourceConfiguration: the routing, behind a lazy proxy. */
        @Bean
        @Primary
        DataSource dataSource(@Qualifier("primaryDb") DataSource primaryDb,
                              @Qualifier("replicaDb") DataSource replicaDb) {
            ReplicationRoutingDataSource routing = new ReplicationRoutingDataSource();
            routing.setTargetDataSources(Map.of(
                    DataSourceType.MASTER, primaryDb,
                    DataSourceType.SLAVE, replicaDb));
            routing.setDefaultTargetDataSource(primaryDb);
            routing.afterPropertiesSet();
            return new LazyConnectionDataSourceProxy(routing);
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(
                @Qualifier("dataSource") DataSource dataSource) {
            LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setPersistenceUnitName("replica-then-primary-probe");
            factory.setManagedTypes(PersistenceManagedTypes.of(ProbeCall.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of(
                    "hibernate.dialect", "org.hibernate.dialect.H2Dialect",
                    "hibernate.hbm2ddl.auto", "none",
                    // what the live profile sets (see theLiveProfileTakesAConnectionForEachTransaction)
                    HANDLING_MODE, PER_TRANSACTION));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
            return new JpaTransactionManager(entityManagerFactory);
        }

        @Bean
        ReplicaThenPrimary replicaThenPrimary(PlatformTransactionManager transactionManager) {
            return new ReplicaThenPrimary(transactionManager);
        }
    }

    private static AnnotationConfigApplicationContext context;
    private static ProbeCallRepository calls;
    private static ReplicaThenPrimary lookup;

    @BeforeAll
    static void start() {
        context = new AnnotationConfigApplicationContext(Wiring.class);
        calls = context.getBean(ProbeCallRepository.class);
        lookup = context.getBean(ReplicaThenPrimary.class);
    }

    @AfterAll
    static void stop() {
        context.close();
    }

    /** What OpenEntityManagerInViewInterceptor does around a web request. */
    private static <T> T inAWebRequest(Supplier<T> work) {
        EntityManagerFactory factory = context.getBean(EntityManagerFactory.class);
        EntityManager entityManager = factory.createEntityManager();
        TransactionSynchronizationManager.bindResource(factory, new EntityManagerHolder(entityManager));
        try {
            return work.get();
        } finally {
            TransactionSynchronizationManager.unbindResource(factory);
            EntityManagerFactoryUtils.closeEntityManager(entityManager);
        }
    }

    private static String sourceOf(Optional<ProbeCall> call) {
        return call.map(ProbeCall::getSource).orElse(null);
    }

    @Test
    void aPlainReadGoesToTheReplicaAndMissesTheNewCall() {
        // the fault this class is for: the row exists, and the read says it does not
        assertEquals("replica", sourceOf(calls.findById(OLD_CALL)));
        assertTrue(calls.findById(NEW_CALL).isEmpty());
        assertEquals("replica", inAWebRequest(() -> sourceOf(calls.findById(OLD_CALL))));
        assertTrue(inAWebRequest(() -> calls.findById(NEW_CALL)).isEmpty());
    }

    @Test
    void theLookupFindsTheNewCallOnThePrimary() {
        assertEquals("primary", sourceOf(lookup.find(() -> calls.findById(NEW_CALL))));
        assertEquals("primary",
                inAWebRequest(() -> sourceOf(lookup.find(() -> calls.findById(NEW_CALL)))));
    }

    @Test
    void theLookupStillAsksTheReplicaFirst() {
        assertEquals("replica", sourceOf(lookup.find(() -> calls.findById(OLD_CALL))));
        assertEquals("replica",
                inAWebRequest(() -> sourceOf(lookup.find(() -> calls.findById(OLD_CALL)))));
    }

    @Test
    void aReadAfterTheLookupInTheSameRequestGoesBackToTheReplica() {
        // the primary is asked for the one row only; the rest of the request reads as before
        String next = inAWebRequest(() -> {
            assertEquals("primary", sourceOf(lookup.find(() -> calls.findById(NEW_CALL))));
            return sourceOf(calls.findById(OLD_CALL));
        });
        assertEquals("replica", next);
    }

    @Test
    void aCallThatIsNowhereIsNotFound() {
        assertTrue(lookup.find(() -> calls.findById("no-such-call")).isEmpty());
        assertTrue(inAWebRequest(() -> lookup.find(() -> calls.findById("no-such-call"))).isEmpty());
    }

    @Test
    void insideACallersTransactionTheReadStaysInThatTransaction() {
        TransactionTemplate writing = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        assertEquals("primary",
                writing.execute(status -> sourceOf(lookup.find(() -> calls.findById(OLD_CALL)))));
        TransactionTemplate reading = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        reading.setReadOnly(true);
        assertTrue(reading.execute(status -> lookup.find(() -> calls.findById(NEW_CALL))).isEmpty());
    }

    /**
     * The second read reaches the primary only when a connection is taken for each transaction.
     * Spring's own default holds one for the whole entity manager, and a web request then asks
     * the replica again. The live profile sets the per-transaction mode; this keeps it set.
     */
    @Test
    void theLiveProfileTakesAConnectionForEachTransaction() throws IOException {
        Properties live = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application-stage.properties")) {
            assertNotNull(in, "application-stage.properties is the profile the image starts with");
            live.load(in);
        }
        assertEquals(PER_TRANSACTION, live.getProperty("spring.jpa.properties." + HANDLING_MODE));
    }
}
