package vacademy.io.admin_core_service.features.user_subscription.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralOption;
import vacademy.io.admin_core_service.features.user_subscription.repository.ReferralOptionRepository;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * How the referral options a request names are read: {@code findByIdIn} in one statement and
 * without a transaction of its own, so a request that has begun none is not answered as a read-only
 * one; and what it has read is what a later read by id in the same request is given, without
 * another statement. Hibernate on an in-memory database, with one persistence context for the
 * request as the service has it.
 */
class ReferralOptionNamedReadTest {

    /** What was true when a statement was sent. */
    private record Sent(String statement, boolean inTransaction, boolean readOnly) {
    }

    static final class Statements implements StatementInspector {
        private final List<Sent> sent = new ArrayList<>();

        @Override
        public String inspect(String sql) {
            sent.add(new Sent(sql, TransactionSynchronizationManager.isActualTransactionActive(),
                    TransactionSynchronizationManager.isCurrentTransactionReadOnly()));
            return sql;
        }
    }

    /** Not a configuration class: only this test registers it. */
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = ReferralOptionRepository.class,
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = ReferralOptionRepository.class))
    static class Database {

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource, Statements statements) {
            LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setManagedTypes(PersistenceManagedTypes.of(ReferralOption.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            Map<String, Object> settings = new HashMap<>();
            settings.put("hibernate.hbm2ddl.auto", "update");
            settings.put("hibernate.physical_naming_strategy",
                    "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
            settings.put("hibernate.session_factory.statement_inspector", statements);
            factory.setJpaPropertyMap(settings);
            return factory;
        }

        @Bean
        JpaTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
            return new JpaTransactionManager(entityManagerFactory);
        }
    }

    private static AnnotationConfigApplicationContext context;
    private static JdbcTemplate db;
    private static final Statements STATEMENTS = new Statements();

    private ReferralOptionRepository options;
    private EntityManagerFactory factory;
    private EntityManager ofTheRequest;

    @BeforeAll
    static void start() {
        DataSource dataSource = new DriverManagerDataSource("jdbc:h2:mem:referral_options_"
                + UUID.randomUUID().toString().replace("-", "") + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(dataSource);
        context = new AnnotationConfigApplicationContext();
        context.getBeanFactory().registerSingleton("dataSource", dataSource);
        context.getBeanFactory().registerSingleton("statements", STATEMENTS);
        context.register(Database.class);
        context.refresh();
    }

    @AfterAll
    static void stop() {
        context.close();
        db.execute("SHUTDOWN");
    }

    /** Two stored options, and one persistence context from here to the end of the test. */
    @BeforeEach
    void aRequestBegins() {
        db.update("DELETE FROM referral_option");
        for (String id : List.of("option-1", "option-2")) {
            db.update("INSERT INTO referral_option (id, name, source, source_id, status) VALUES (?, 'Stored', 'INSTITUTE', 'inst-1', 'ACTIVE')", id);
        }
        options = context.getBean(ReferralOptionRepository.class);
        factory = context.getBean(EntityManagerFactory.class);
        ofTheRequest = factory.createEntityManager();
        TransactionSynchronizationManager.bindResource(factory, new EntityManagerHolder(ofTheRequest));
        STATEMENTS.sent.clear();
    }

    @AfterEach
    void theRequestEnds() {
        TransactionSynchronizationManager.unbindResource(factory);
        ofTheRequest.close();
    }

    @Test
    @DisplayName("findByIdIn sends one statement outside any transaction; findAllById has a read-only one of its own")
    void whereTheStatementsAreSent() {
        assertEquals(2, options.findByIdIn(List.of("option-1", "option-2", "option-of-nothing")).size());
        assertEquals(1, STATEMENTS.sent.size());
        assertEquals(false, STATEMENTS.sent.get(0).inTransaction());
        assertEquals(false, STATEMENTS.sent.get(0).readOnly());

        ofTheRequest.clear();
        STATEMENTS.sent.clear();
        assertEquals(2, options.findAllById(List.of("option-1", "option-2", "option-of-nothing")).size());
        assertEquals(1, STATEMENTS.sent.size());
        assertEquals(true, STATEMENTS.sent.get(0).inTransaction());
        assertEquals(true, STATEMENTS.sent.get(0).readOnly());
    }

    @Test
    @DisplayName("inside a transaction findByIdIn is part of it")
    void insideATransaction() {
        new TransactionTemplate(context.getBean(JpaTransactionManager.class)).executeWithoutResult(status ->
                assertEquals(2, options.findByIdIn(List.of("option-1", "option-2")).size()));
        assertEquals(1, STATEMENTS.sent.size());
        assertEquals(true, STATEMENTS.sent.get(0).inTransaction());
        assertEquals(false, STATEMENTS.sent.get(0).readOnly());
    }

    @Test
    @DisplayName("what findByIdIn has read, a read by id in a later transaction of the request is given without a statement")
    void aLaterReadByIdSendsNothing() {
        List<ReferralOption> named = options.findByIdIn(List.of("option-1"));
        STATEMENTS.sent.clear();

        new TransactionTemplate(context.getBean(JpaTransactionManager.class)).executeWithoutResult(status -> {
            assertSame(named.get(0), options.findById("option-1").orElseThrow());
            assertEquals(List.of(), STATEMENTS.sent);
            // One the request has not read is read now.
            assertEquals("option-2", options.findById("option-2").orElseThrow().getId());
            assertEquals(1, STATEMENTS.sent.size());
        });
    }

    @Test
    @DisplayName("the service reads the named options in one statement, and sends none for no ids")
    void theServiceReadsTheNamedOptionsOnce() {
        ReferralOptionService service = new ReferralOptionService(options, null, null, null);

        assertEquals(List.of(), service.findAllNamed(List.of()));
        assertEquals(List.of(), STATEMENTS.sent);

        List<ReferralOption> named = service.findAllNamed(new LinkedHashSet<>(List.of("option-1", "option-2", "option-of-nothing")));
        assertEquals(List.of("option-1", "option-2"), named.stream().map(ReferralOption::getId).sorted().toList());
        assertEquals(1, STATEMENTS.sent.size());
    }
}
