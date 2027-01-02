package vacademy.io.admin_core_service.features.slide.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.servlet.handler.WebRequestHandlerInterceptorAdapter;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.common.entity.RichTextData;
import vacademy.io.admin_core_service.features.common.repository.RichTextDataRepository;
import vacademy.io.admin_core_service.features.common.service.RichTextDataService;
import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AnswerKeyAccess;
import vacademy.io.admin_core_service.features.slide.cbe.CbeEvaluationSecretService;
import vacademy.io.admin_core_service.features.slide.cbe.QuizCbeSecretService;
import vacademy.io.admin_core_service.features.slide.controller.AssignmentSlideController;
import vacademy.io.admin_core_service.features.slide.controller.QuestionSlideController;
import vacademy.io.admin_core_service.features.slide.controller.QuizSlideController;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlide;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlideQuestion;
import vacademy.io.admin_core_service.features.slide.entity.AssignmentSlideQuestionOption;
import vacademy.io.admin_core_service.features.slide.entity.Option;
import vacademy.io.admin_core_service.features.slide.entity.QuestionSlide;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlide;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlideQuestion;
import vacademy.io.admin_core_service.features.slide.entity.QuizSlideQuestionOption;
import vacademy.io.admin_core_service.features.slide.repository.AssignmentSlideRepository;
import vacademy.io.admin_core_service.features.slide.repository.OptionRepository;
import vacademy.io.admin_core_service.features.slide.repository.QuestionSlideRepository;
import vacademy.io.admin_core_service.features.slide.repository.QuizSlideRepository;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Test support: the save routes of the quiz, question and assignment slides as the service runs
 * them, once for each value of security.slide-part-ids.mode. Spring builds the controllers, the
 * services, the rule and the repositories; a request has one persistence context from its start to
 * its end; the tables are made from the entities in an in-memory database that the three
 * deployments share. The slide row itself and the rule of who may edit a slide are not part of it.
 */
final class SlideSaveRoutes implements AutoCloseable {

    static final List<String> MODES = List.of("off", "log", "enforce");
    static final String REFUSED = "Access denied: this record belongs to another slide";
    static final String HERE = "inst-here";
    static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern MADE_HERE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final List<String> TABLES = List.of("quiz_slide", "quiz_slide_question", "quiz_slide_question_options",
            "question_slide", "option", "assignment_slide", "assignment_slide_question",
            "assignment_slide_question_options", "rich_text_data");
    private static final List<String> TIMES = List.of("created_at", "updated_at", "created_on", "updated_on");

    /**
     * What one save answered and left behind: the rows as {@link #rows()} gives them, the lines of the
     * rule, the statements sent, and how often the slide row itself was written.
     */
    record Outcome(int status, String body, List<String> rows, List<String> lines, List<String> statements,
                   int slideRowWrites) {
    }

    /** The statements one deployment has sent. A test can have the ones that contain a text fail. */
    static final class Statements implements StatementInspector {
        private final List<String> sent = new ArrayList<>();
        private String failing;

        @Override
        public String inspect(String sql) {
            sent.add(sql);
            return failing != null && sql.contains(failing) ? "select 1 from a_table_that_is_not_there" : sql;
        }
    }

    /** The database side of a deployment. Only {@link SlideSaveRoutes} registers it. */
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = {QuizSlideRepository.class, RichTextDataRepository.class},
            includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = {
                    QuizSlideRepository.class, QuestionSlideRepository.class, OptionRepository.class,
                    AssignmentSlideRepository.class, RichTextDataRepository.class}))
    static class Database {

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource, Statements statements) {
            LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setManagedTypes(PersistenceManagedTypes.of(QuizSlide.class.getName(), QuizSlideQuestion.class.getName(),
                    QuizSlideQuestionOption.class.getName(), QuestionSlide.class.getName(), Option.class.getName(),
                    AssignmentSlide.class.getName(), AssignmentSlideQuestion.class.getName(),
                    AssignmentSlideQuestionOption.class.getName(), RichTextData.class.getName()));
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            Map<String, Object> settings = new HashMap<>();
            settings.put("hibernate.hbm2ddl.auto", "update");
            settings.put("hibernate.physical_naming_strategy",
                    "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
            settings.put("hibernate.implicit_naming_strategy",
                    "org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy");
            settings.put("hibernate.session_factory.statement_inspector", statements);
            factory.setJpaPropertyMap(settings);
            return factory;
        }

        @Bean
        JpaTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
            return new JpaTransactionManager(entityManagerFactory);
        }
    }

    private record Deployment(RuleDeployment service, MockMvc routes, Statements statements, SlideService slides) {
    }

    private final Map<String, Deployment> deployments = new LinkedHashMap<>();
    private final JdbcTemplate db;
    private final LogLines log = LogLines.of(SlidePartIdsGuard.class);

    SlideSaveRoutes() {
        DataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:slide_saves_" + UUID.randomUUID().toString().replace("-", "")
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(dataSource);
        for (String mode : MODES) {
            Statements statements = new Statements();
            SlideService slides = mock(SlideService.class);
            when(slides.saveSlide(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenAnswer(call -> call.getArgument(0));
            RuleDeployment service = RuleDeployment.with(Map.of("SECURITY_SLIDE_PART_IDS_MODE", mode))
                    .given("dataSource", dataSource)
                    .given(statements, slides, mock(ContentScopeGuard.class), new InstituteAccessValidator(),
                            new AnswerKeyAccess(false, false, false, false), mock(QuizCbeSecretService.class),
                            mock(CbeEvaluationSecretService.class))
                    .start(Database.class, SlidePartIdsGuard.class, RichTextDataService.class, QuizSlideService.class,
                            QuestionSlideService.class, AssignmentSlideService.class, QuizSlideController.class,
                            QuestionSlideController.class, AssignmentSlideController.class);
            OpenEntityManagerInViewInterceptor onePerRequest = new OpenEntityManagerInViewInterceptor();
            onePerRequest.setEntityManagerFactory(service.bean(EntityManagerFactory.class));
            MockMvc routes = MockMvcBuilders.standaloneSetup(service.bean(QuizSlideController.class),
                            service.bean(QuestionSlideController.class), service.bean(AssignmentSlideController.class))
                    .setControllerAdvice(new GlobalExceptionHandler())
                    .addInterceptors(new WebRequestHandlerInterceptorAdapter(onePerRequest)).build();
            deployments.put(mode, new Deployment(service, routes, statements, slides));
        }
    }

    /** Empties every table. */
    void empty() {
        db.execute("SET REFERENTIAL_INTEGRITY FALSE");
        TABLES.forEach(table -> db.execute("DELETE FROM " + table));
        db.execute("SET REFERENTIAL_INTEGRITY TRUE");
    }

    JdbcTemplate db() {
        return db;
    }

    /**
     * Sends {@code body} to {@code /admin-core-service/slide/<kind>/add-or-update} of the deployment in
     * {@code mode}, as a member of staff.
     */
    Outcome save(String mode, String kind, SlideDTO body) {
        Deployment deployment = deployments.get(mode);
        deployment.statements().sent.clear();
        clearInvocations(deployment.slides());
        log.clear();
        try {
            MockHttpServletResponse answer = deployment.routes().perform(STAFF.send(
                            MockMvcRequestBuilders.post("/admin-core-service/slide/" + kind + "/add-or-update")
                                    .param("chapterId", "chapter-1").param("instituteId", HERE)
                                    .param("packageSessionId", "batch-1").param("subjectId", "subject-1")
                                    .param("moduleId", "module-1")
                                    .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body))))
                    .andReturn().getResponse();
            List<String> statements = List.copyOf(deployment.statements().sent);
            return new Outcome(answer.getStatus(), answer.getContentAsString(), rows(), log.with("SLIDE_PART_"),
                    statements, mockingDetails(deployment.slides()).getInvocations().size());
        } catch (Exception e) {
            throw new AssertionError("The save did not answer", e);
        }
    }

    /**
     * As {@link #save}, while the database refuses every statement of that deployment that contains
     * {@code part}.
     */
    Outcome saveWhileFailing(String part, String mode, String kind, SlideDTO body) {
        Statements statements = deployments.get(mode).statements();
        statements.failing = part;
        try {
            return save(mode, kind, body);
        } finally {
            statements.failing = null;
        }
    }

    /**
     * Every stored row, one line each, sorted: a text is named by what it says and not by its id, an
     * id the database made reads {@code made}, and the times a row was written are left out.
     */
    List<String> rows() {
        Map<String, String> texts = new HashMap<>();
        db.queryForList("SELECT id, type, content FROM rich_text_data").forEach(text ->
                texts.put((String) text.get("ID"), "text[" + text.get("TYPE") + "|" + text.get("CONTENT") + "]"));
        List<String> rows = new ArrayList<>();
        for (String table : TABLES) {
            for (Map<String, Object> stored : db.queryForList("SELECT * FROM " + table)) {
                Map<String, Object> row = new TreeMap<>();
                stored.forEach((column, value) -> {
                    String name = column.toLowerCase(Locale.ROOT);
                    if (TIMES.contains(name)) {
                        return;
                    }
                    String text = value == null ? null : texts.get(value.toString());
                    if (table.equals("rich_text_data") && name.equals("id")) {
                        return;
                    }
                    row.put(name, text != null ? text
                            : value != null && MADE_HERE.matcher(value.toString()).matches() ? "made" : value);
                });
                rows.add(table + row);
            }
        }
        return rows.stream().sorted().toList();
    }

    /** The rows of {@code table} among {@link #rows()}. */
    List<String> rows(String table) {
        return rows().stream().filter(row -> row.startsWith(table + "{")).toList();
    }

    /** The statements of {@code more} that {@code fewer} does not have, each as often as it is extra. */
    static List<String> extra(List<String> more, List<String> fewer) {
        List<String> left = new ArrayList<>(more);
        fewer.forEach(left::remove);
        return left;
    }

    @Override
    public void close() {
        log.close();
        deployments.values().forEach(deployment -> deployment.service().close());
        db.execute("SHUTDOWN");
    }
}
