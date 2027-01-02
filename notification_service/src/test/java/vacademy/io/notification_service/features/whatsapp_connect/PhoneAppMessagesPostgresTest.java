package vacademy.io.notification_service.features.whatsapp_connect;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.MutablePersistenceUnitInfo;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowSessionRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotEscalationService;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.combot.service.CombotWebhookService;
import vacademy.io.notification_service.features.engagement_ledger.repository.EngagementContactRepository;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The queries themselves, on a real Postgres: one row per message however often and in parallel Meta
 * sends it, and old chats that are nobody's new work. Runs only when INBOX_LEAD_NOTIF_PG_URL names a
 * scratch database on this machine; empties notification_log.
 */
@EnabledIfEnvironmentVariable(named = "INBOX_LEAD_NOTIF_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
class PhoneAppMessagesPostgresTest {

    /** Not a @Configuration: the application's own scan would pick it up in every other test. */
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = {NotificationLogRepository.class, EngagementContactRepository.class},
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                    classes = {NotificationLogRepository.class, EngagementContactRepository.class}),
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = ".*\\.(?!NotificationLogRepository$|EngagementContactRepository$)[A-Za-z]+Repository$"))
    static class Database {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource(System.getenv("INBOX_LEAD_NOTIF_PG_URL"), "postgres", "");
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.jdbc.time_zone", "UTC")); // as in application.properties
            factory.setPackagesToScan(NotificationLog.class.getPackageName());
            factory.setPersistenceUnitPostProcessors((MutablePersistenceUnitInfo unit) ->
                    unit.getManagedClassNames().removeIf(name -> !name.equals(NotificationLog.class.getName())));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }
    }

    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(Database.class);
    private final NotificationLogRepository logs = context.getBean(NotificationLogRepository.class);
    private final JdbcTemplate jdbc = new JdbcTemplate(context.getBean(DataSource.class));
    private PhoneAppMessages phoneApp;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE notification_log CASCADE");
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setInstituteId("inst");
        ChannelToInstituteMappingRepository mappings = mock(ChannelToInstituteMappingRepository.class);
        when(mappings.findById("P1")).thenReturn(Optional.of(mapping));
        CombotWebhookService messages = mock(CombotWebhookService.class);
        when(messages.displayText(any())).thenAnswer(i -> i.<Map<String, Object>>getArgument(0).get("type").toString());
        phoneApp = new PhoneAppMessages(logs, mappings, messages, mock(ChatbotFlowSessionRepository.class),
                mock(ChatbotEscalationService.class), context.getBean(PlatformTransactionManager.class), new ObjectMapper());
    }

    @AfterEach
    void close() {
        context.close();
    }

    private static String message(String from, String id, Instant at, String type) {
        return "{\"from\":\"" + from + "\",\"to\":\"919000000009\",\"id\":\"" + id + "\",\"timestamp\":\"" + at.getEpochSecond()
                + "\",\"type\":\"" + type + "\"}";
    }

    private Void send(String rest) throws Exception {
        phoneApp.history(new ObjectMapper().readTree(
                "{\"metadata\":{\"phone_number_id\":\"P1\",\"display_phone_number\":\"919000000001\"}," + rest + "}"));
        return null;
    }

    private static String thread(String messages) {
        return "\"history\":[{\"threads\":[{\"id\":\"919000000009\",\"messages\":[" + messages + "]}]}]";
    }

    @Test
    void parallelRepeatsGiveOneRowAndThePhotoWins() throws Exception {
        Instant at = Instant.now().minus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        String chunk = thread(message("919000000009", "a", at, "media_placeholder") + "," + message("919000000001", "b", at, "text"));
        String photo = "\"messages\":[" + message("919000000009", "a", at, "image") + "]";
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Void>> all = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                String body = i % 3 == 0 ? photo : chunk;
                all.add(pool.submit(() -> send(body)));
            }
            for (Future<Void> one : all) one.get();
        } finally {
            pool.shutdownNow();
        }
        List<NotificationLog> rows = logs.findByInstituteIdAndSourceIdInAndNotificationTypeIn("inst", List.of("a", "b"),
                List.of("WHATSAPP_MESSAGE_INCOMING", "WHATSAPP_MESSAGE_OUTGOING"));
        assertThat(rows).extracting(NotificationLog::getSourceId).containsExactlyInAnyOrder("a", "b");
        assertThat(rows).extracting(NotificationLog::getBody).containsExactlyInAnyOrder("image", "text");
        assertThat(rows).extracting(NotificationLog::getNotificationDate).as("same clock as every other row").containsOnly(at);
    }

    @Test
    void oldChatsAreNobodysNewWorkAndAnswersCountAsAPerson() throws Exception {
        Instant hourAgo = Instant.now().minus(1, ChronoUnit.HOURS);
        send(thread(message("919000000009", "in", hourAgo, "text")));
        List<String> phone = List.of("919000000009");
        List<String> nobody = List.of("__none__");
        Instant since = Instant.now().minus(1, ChronoUnit.DAYS);
        assertThat(logs.findConversationsForInbox("inst", 10, 0)).hasSize(1);
        assertThat(logs.findUnansweredConversations("inst", nobody, 10, 0)).isEmpty();
        assertThat(logs.findConversationsByNumbers("inst", "9000000009", false, "UNANSWERED", nobody, "x", 10, 0)).isEmpty();
        assertThat(logs.batchCountUnreadMessages(phone)).isEmpty();
        assertThat(logs.findInboundRepliesSince("inst", since)).isEmpty();

        // A message that arrives live, stored as it always was (no source on some of them).
        NotificationLog live = new NotificationLog();
        live.setNotificationType("WHATSAPP_MESSAGE_INCOMING");
        live.setChannelId("919000000009");
        live.setInstituteId("inst");
        live.setSourceId("live");
        live.setNotificationDate(Instant.now().minusSeconds(60));
        logs.save(live);
        assertThat(logs.findUnansweredConversations("inst", nobody, 10, 0)).hasSize(1);
        assertThat(logs.findConversationsByNumbers("inst", "9000000009", false, "UNANSWERED", nobody, "x", 10, 0)).hasSize(1);
        assertThat(logs.batchCountUnreadMessages(phone)).hasSize(1);
        assertThat(logs.findInboundRepliesSince("inst", since)).hasSize(1);

        send(thread(message("919000000001", "out", Instant.now(), "text")));
        assertThat(PhoneAppMessages.lastReplyFromPhone(logs, "P1", "919000000009", hourAgo)).isPresent();
        assertThat(PhoneAppMessages.lastReplyFromPhone(logs, "P1", "919000000009", Instant.now().plusSeconds(5))).isEmpty();
        EngagementContactRepository.ContactRow row = context.getBean(EngagementContactRepository.class)
                .contactsSince("inst", phone, since).get(0);
        assertThat(row.getTouches()).isZero();
        assertThat(row.getLastHumanSentAt()).isNotNull();
    }
}
