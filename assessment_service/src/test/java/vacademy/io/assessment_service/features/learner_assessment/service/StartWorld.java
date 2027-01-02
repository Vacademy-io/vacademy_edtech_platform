package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Ticker;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.InstituteRoleLookup;
import vacademy.io.assessment_service.core.security.TimeLimitedInternalClient;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentBatchRegistration;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.assessment.repository.QuestionAssessmentSectionMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.AssessmentWorkflowEventPublisher;
import vacademy.io.assessment_service.features.exam_interface.service.ExamInterfaceService;
import vacademy.io.assessment_service.features.learner_assessment.controller.StudentAssessmentAttemptStartController;
import vacademy.io.assessment_service.features.learner_assessment.dto.LearnerAssessmentStartPreviewResponse;
import vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentAttemptStartManager;
import vacademy.io.assessment_service.features.translation.service.TranslationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.student.dto.BasicParticipantDTO;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * The route that opens a test, with the real controller, manager, rule and clients, over stand-ins
 * for what lies outside the service: an exam database that keeps what the route stores (rows are
 * seen by others once they are committed, and one registration per test and learner is allowed),
 * and admin_core and auth-service on a local port.
 */
final class StartWorld implements AutoCloseable {

    static final String A = "inst-a";
    static final String B = "inst-b";
    static final String TEST = "as-1";
    static final String CALLER = "u-1";
    /** The username on a registration that was there before the request. */
    static final String STORED_BEFORE = "stored-before";

    /** What one request got: the answer, and what it asked the exam database, in order. */
    record Answer(String text, List<String> statements, long millis) {
        boolean started() {
            return text.startsWith("200");
        }
    }

    /** Runs before a statement is answered; it can wait or throw. */
    interface Before {
        void statement(String statement) throws SQLException;
    }

    /** Answers one call to admin_core or auth-service in place of the stand-in. */
    interface Script {
        void answer(HttpExchange exchange) throws IOException, InterruptedException;
    }

    // ---- the exam database
    private final Map<String, Assessment> tests = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> institutesOfTheTest = new ConcurrentHashMap<>();
    private final Map<String, AssessmentUserRegistration> registrations = new LinkedHashMap<>();
    private final Map<String, List<StudentAttempt>> attempts = new LinkedHashMap<>();
    final AtomicInteger connectionsInUse = new AtomicInteger();
    final AtomicInteger secretReads = new AtomicInteger();
    volatile Before before = statement -> { };
    /** The pool the service takes its connections from; a test may put a real one in front of {@link #connections}. */
    volatile DataSource pool = connections();
    private final AtomicInteger ids = new AtomicInteger();
    private final ThreadLocal<List<String>> asked = new ThreadLocal<>();
    final List<String> askedOutsideARequest = Collections.synchronizedList(new ArrayList<>());
    final List<String> startEvents = Collections.synchronizedList(new ArrayList<>());

    // ---- admin_core and auth-service
    /** {learner, institute, batch, status} */
    final List<String[]> enrolments = Collections.synchronizedList(new ArrayList<>());
    volatile Set<String> assignedRoles = Set.of();
    volatile boolean learnersMayCreateCourses;
    volatile Script adminCore;
    volatile Script authService;
    volatile long adminCoreMs;
    /** While this is closed, admin_core and auth-service answer nothing; whoever still waits after five seconds gets 504. */
    volatile CountDownLatch gate = new CountDownLatch(0);
    /** The batch ids of each lookup, as admin_core got them. */
    final List<List<String>> lookups = Collections.synchronizedList(new ArrayList<>());
    final AtomicInteger staffQuestions = new AtomicInteger();
    final AtomicInteger connectionsInUseDuringACall = new AtomicInteger();
    private final HttpServer server;
    private final ExecutorService serverThreads = Executors.newCachedThreadPool();

    // ---- the service
    final AtomicLong clock = new AtomicLong();
    /** Far beyond what a call to the stand-ins takes on a busy machine; a test about a limit sets a short one. */
    long lookupLimitMs = 30_000;
    int lookupPlaces = 32;
    long placeWaitMs = 30_000;
    long staffLimitMs = 30_000;
    int checksPerCaller = 2;
    volatile String secret = "secret-1";
    TimeLimitedInternalClient client;
    BatchEnrolmentLookup enrolmentLookup;
    private StartRegistrationRule rule;
    private StudentAssessmentAttemptStartController controller;
    final ListAppender<ILoggingEvent> log = new ListAppender<>();
    private final List<Logger> loggers = new ArrayList<>();

    StartWorld() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 200);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(serverThreads);
        server.createContext("/", this::answer);
        server.start();
        log.start();
        test(TEST);
    }

    // ---- setting the scene ---------------------------------------------------------------------

    /** The test, found by institute A; made when it is not there. */
    Assessment test(String id) {
        institutesOfTheTest.computeIfAbsent(id, test -> new LinkedHashSet<>(Set.of(A)));
        return tests.computeIfAbsent(id, test -> {
            Assessment made = new Assessment();
            made.setId(test);
            made.setReattemptCount(2);
            made.setPreviewTime(5);
            made.setDuration(60);
            made.setBatchRegistrations(new LinkedHashSet<>());
            return made;
        });
    }

    StartWorld assigned(String test, String batchId, String instituteId) {
        AssessmentBatchRegistration registration = new AssessmentBatchRegistration();
        registration.setId("abr-" + ids.incrementAndGet());
        registration.setBatchId(batchId);
        registration.setInstituteId(instituteId);
        test(test).getBatchRegistrations().add(registration);
        return this;
    }

    StartWorld foundBy(String test, String instituteId) {
        institutesOfTheTest.get(test).add(instituteId);
        return this;
    }

    StartWorld enrolled(String learner, String instituteId, String batchId, String status) {
        enrolments.add(new String[] {learner, instituteId, batchId, status});
        return this;
    }

    StartWorld registered(String test, String userId) {
        AssessmentUserRegistration row = new AssessmentUserRegistration();
        row.setId("reg-" + ids.incrementAndGet());
        row.setUserId(userId);
        row.setInstituteId(A);
        row.setSourceId("b-1");
        row.setUsername(STORED_BEFORE);
        registrations.put(test + "|" + userId, row);
        return this;
    }

    static CustomUserDetails user(String id, String username, String... authorities) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        // Ordinary learner accounts carry the root flag: it decides nothing.
        user.setRootUser(true);
        List<SimpleGrantedAuthority> all = Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
        return new CustomUserDetails(user, A, List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return all;
            }
        };
    }

    static BasicParticipantDTO body(String userId, String username) {
        return BasicParticipantDTO.builder().userId(userId).username(username).email("learner.one@example.com")
                .fullName("Learner One").mobileNumber("9000000001").fileId("face-1").build();
    }

    // ---- the service over the stand-ins ----------------------------------------------------------

    /** The rule as the container builds it, for this value of the switch. */
    StartRegistrationRule rule(String mode) {
        if (rule != null) {
            rule.stop();
        }
        HmacUtils hmac = new HmacUtils() {
            @Override
            public String retrieveSecretKeyFromDatabase(String clientName) {
                secretReads.incrementAndGet();
                try (Connection connection = pool.getConnection()) {
                    ask("select secret");
                } catch (SQLException e) {
                    throw new CannotCreateTransactionException("Could not open JPA EntityManager for transaction", e);
                }
                return secret;
            }
        };
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new TimeLimitedInternalClient(hmac, "assessment_service");
        InstituteRoleLookup roles = new InstituteRoleLookup(null);
        ReflectionTestUtils.setField(roles, "authServerBaseUrl", url);
        ReflectionTestUtils.setField(roles, "adminCoreServiceBaseUrl", url);
        enrolmentLookup = new BatchEnrolmentLookup(client, url, lookupLimitMs, lookupPlaces, placeWaitMs, clock::get);
        rule = new StartRegistrationRule(mode, checksPerCaller, staffLimitMs, pool, new AssessmentInstituteGuard("enforce", roles, null),
                enrolmentLookup, client);
        return rule;
    }

    /** The route with the switch at {@code mode}. */
    StartWorld route(String mode) {
        controller = new StudentAssessmentAttemptStartController();
        LearnerAssessmentAttemptStartManager manager = new LearnerAssessmentAttemptStartManager();
        StartRegistrationRule rule = rule(mode);
        ReflectionTestUtils.setField(manager, "startRegistrationRule", rule);
        ReflectionTestUtils.setField(controller, "startRegistrationRule", rule);
        ReflectionTestUtils.setField(controller, "learnerAssessmentAttemptStartManager", overTheDatabase(manager));
        return this;
    }

    StudentAssessmentAttemptStartController controller() {
        return controller;
    }

    /** The manager with its repositories stood in for, in the transactions its annotations ask for. */
    <T> T overTheDatabase(T manager) {
        ReflectionTestUtils.setField(manager, "assessmentRepository", stub(AssessmentRepository.class, (proxy, method, args) -> {
            ask("select test");
            Set<String> institutes = institutesOfTheTest.getOrDefault((String) args[0], Set.of());
            return institutes.contains((String) args[1]) ? Optional.of(tests.get((String) args[0])) : Optional.empty();
        }));
        ReflectionTestUtils.setField(manager, "userRegistrationService", new UserRegistrationService() {
            @Override
            public Optional<AssessmentUserRegistration> findByAssessmentIdAndUserId(String test, String userId) {
                ask("select registration");
                return Optional.ofNullable(load(test, userId));
            }
        });
        ReflectionTestUtils.setField(manager, "assessmentUserRegistrationRepository",
                stub(AssessmentUserRegistrationRepository.class, (proxy, method, args) -> {
                    AssessmentUserRegistration row = (AssessmentUserRegistration) args[0];
                    if (row.getUserId() == null || row.getUsername() == null) {
                        throw new DataIntegrityViolationException("not-null property references a null or transient value");
                    }
                    row.setId("reg-" + ids.incrementAndGet());
                    Tx.current().registrations.add(row);
                    ask("insert registration");
                    return row;
                }));
        ReflectionTestUtils.setField(manager, "studentAttemptRepository", stub(StudentAttemptRepository.class, (proxy, method, args) -> {
            StudentAttempt row = (StudentAttempt) args[0];
            row.setId("att-" + ids.incrementAndGet());
            Tx.current().attempts.add(row);
            ask("insert attempt");
            return row;
        }));
        ReflectionTestUtils.setField(manager, "questionAssessmentSectionMappingRepository",
                stub(QuestionAssessmentSectionMappingRepository.class, (proxy, method, args) -> {
                    ask("select questions");
                    return new ArrayList<>();
                }));
        ReflectionTestUtils.setField(manager, "assessmentWorkflowEventPublisher",
                Mockito.mock(AssessmentWorkflowEventPublisher.class, Mockito.withSettings().stubOnly().defaultAnswer(call -> {
                    StudentAttempt attempt = call.getArgument(0);
                    startEvents.add("attempt " + attempt.getAttemptNumber() + " of " + attempt.getRegistration().getUserId()
                            + " at " + call.getArgument(2));
                    return null;
                })));
        ReflectionTestUtils.setField(manager, "translationService", Mockito.mock(TranslationService.class, Mockito.withSettings().stubOnly()));
        ReflectionTestUtils.setField(manager, "examInterfaceService", Mockito.mock(ExamInterfaceService.class, Mockito.withSettings().stubOnly()));
        ProxyFactory proxies = new ProxyFactory(manager);
        proxies.setProxyTargetClass(true);
        proxies.addAdvice(new TransactionInterceptor((TransactionManager) new Transactions(), new AnnotationTransactionAttributeSource()));
        @SuppressWarnings("unchecked")
        T proxied = (T) proxies.getProxy();
        return proxied;
    }

    /** The route a request takes: the controller, unless a test puts another one here. */
    interface Through {
        ResponseEntity<LearnerAssessmentStartPreviewResponse> open(CustomUserDetails user, String clientId,
                BasicParticipantDTO body, String test, String batchIds, String instituteId) throws Exception;
    }

    Through through = (user, clientId, body, test, batchIds, instituteId) ->
            controller.startAssessmentPreview(user, clientId, body, test, batchIds, instituteId);

    /** Opens a test. */
    Answer open(CustomUserDetails user, String clientId, BasicParticipantDTO body, String test, String batchIds, String instituteId) {
        List<String> statements = new ArrayList<>();
        asked.set(statements);
        long from = System.nanoTime();
        String text;
        try {
            ResponseEntity<LearnerAssessmentStartPreviewResponse> answer =
                    through.open(user, clientId, body, test, batchIds, instituteId);
            LearnerAssessmentStartPreviewResponse preview = answer.getBody();
            text = answer.getStatusCode().value() + " registration=" + preview.getAssessmentUserRegistrationId()
                    + " attempt=" + preview.getAttemptId() + " preview=" + preview.getPreviewTotalTime();
        } catch (Exception e) {
            text = e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            asked.remove();
        }
        return new Answer(text, statements, (System.nanoTime() - from) / 1_000_000);
    }

    // ---- the exam database -----------------------------------------------------------------------

    /** The stored registrations of a test: user, batch, institute, username and how many attempts, one line each. */
    synchronized List<String> stored(String test) {
        return registrations.entrySet().stream().filter(row -> row.getKey().startsWith(test + "|")).map(Map.Entry::getValue)
                .map(row -> "user=" + row.getUserId() + " batch=" + row.getSourceId() + " institute=" + row.getInstituteId()
                        + " username=" + row.getUsername() + " attempts=" + attempts.getOrDefault(row.getId(), List.of()).size())
                .toList();
    }

    private void ask(String statement) {
        List<String> ofTheRequest = asked.get();
        (ofTheRequest == null ? askedOutsideARequest : ofTheRequest).add(statement);
        try {
            before.statement(statement);
        } catch (SQLException e) {
            throw new org.springframework.jdbc.UncategorizedSQLException(statement, "", e);
        }
    }

    private synchronized AssessmentUserRegistration load(String test, String userId) {
        AssessmentUserRegistration stored = registrations.get(test + "|" + userId);
        if (stored == null) {
            return null;
        }
        AssessmentUserRegistration row = new AssessmentUserRegistration();
        row.setId(stored.getId());
        row.setUserId(stored.getUserId());
        row.setInstituteId(stored.getInstituteId());
        row.setStudentAttempts(new LinkedHashSet<>(attempts.getOrDefault(stored.getId(), List.of())));
        return row;
    }

    private synchronized void store(Tx tx) {
        for (AssessmentUserRegistration row : tx.registrations) {
            if (registrations.containsKey(row.getAssessment().getId() + "|" + row.getUserId())) {
                throw new DataIntegrityViolationException("duplicate key value: assessment_user_registration_unique");
            }
        }
        tx.registrations.forEach(row -> registrations.put(row.getAssessment().getId() + "|" + row.getUserId(), row));
        tx.attempts.forEach(row -> attempts.computeIfAbsent(row.getRegistration().getId(), id -> new ArrayList<>()).add(row));
    }

    private static final class Tx {
        private static final ThreadLocal<Tx> CURRENT = new ThreadLocal<>();
        private final List<AssessmentUserRegistration> registrations = new ArrayList<>();
        private final List<StudentAttempt> attempts = new ArrayList<>();
        private Connection connection;

        static Tx current() {
            return CURRENT.get();
        }
    }

    /** Spring's own transaction handling over the stand-in: a connection from the pool for the whole transaction. */
    private final class Transactions extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Tx();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            try {
                ((Tx) transaction).connection = pool.getConnection();
            } catch (SQLException e) {
                throw new CannotCreateTransactionException("Could not open JPA EntityManager for transaction", e);
            }
            Tx.CURRENT.set((Tx) transaction);
            ask("begin");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            ask("commit");
            store((Tx) status.getTransaction());
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            ask("rollback");
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            Tx.CURRENT.remove();
            try {
                ((Tx) transaction).connection.close();
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Connections that count how many are in use and answer the statement of the rule from the rows stored. */
    DataSource connections() {
        return stub(DataSource.class, (proxy, method, args) -> {
            if (!method.getName().equals("getConnection")) {
                return empty(method);
            }
            connectionsInUse.incrementAndGet();
            boolean[] open = {true};
            return stub(Connection.class, (connection, call, given) -> {
                switch (call.getName()) {
                    case "prepareStatement" -> {
                        return statement((String) given[0]);
                    }
                    case "close" -> {
                        if (open[0]) {
                            open[0] = false;
                            connectionsInUse.decrementAndGet();
                        }
                        return null;
                    }
                    case "isValid", "getAutoCommit" -> {
                        return true;
                    }
                    default -> {
                        return empty(call);
                    }
                }
            });
        });
    }

    /** The statement of the rule, answered by the conditions it states: one it does not state holds for every row. */
    private PreparedStatement statement(String sql) {
        List<String> columns = Pattern.compile("(\\w+\\.\\w+) = \\?").matcher(sql).results().map(found -> found.group(1)).toList();
        Map<String, String> where = new HashMap<>();
        int[] timeout = {0};
        return stub(PreparedStatement.class, (proxy, method, args) -> {
            switch (method.getName()) {
                case "setString" -> where.put(columns.get((Integer) args[0] - 1), (String) args[1]);
                case "setNull" -> where.put(columns.get((Integer) args[0] - 1), null);
                case "setQueryTimeout" -> timeout[0] = (Integer) args[0];
                case "executeQuery" -> {
                    if (!sql.startsWith("SELECT abr.batch_id, abr.institute_id")) {
                        throw new SQLException("another statement: " + sql);
                    }
                    ask("select batches without a registration, " + timeout[0] + " s");
                    return batches(sql, where);
                }
                default -> {
                    return empty(method);
                }
            }
            return null;
        });
    }

    private synchronized ResultSet batches(String sql, Map<String, String> where) {
        boolean found = !sql.contains("AND EXISTS (SELECT 1 FROM assessment_institute_mapping aim") || institutesOfTheTest.entrySet().stream()
                .anyMatch(test -> holds(where, "aim.assessment_id", test.getKey())
                        && test.getValue().stream().anyMatch(institute -> holds(where, "aim.institute_id", institute)));
        boolean registered = sql.contains("AND NOT EXISTS (SELECT 1 FROM assessment_user_registration r") && registrations.keySet().stream()
                .map(key -> key.split("\\|", 2)).anyMatch(key -> holds(where, "r.assessment_id", key[0]) && holds(where, "r.user_id", key[1]));
        List<AssessmentBatchRegistration> rows = !found || registered ? List.of() : tests.values().stream()
                .filter(test -> holds(where, "abr.assessment_id", test.getId())).flatMap(test -> test.getBatchRegistrations().stream()).toList();
        int[] at = {-1};
        return stub(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
            case "next" -> ++at[0] < rows.size();
            case "getString" -> args[0].equals("batch_id") ? rows.get(at[0]).getBatchId() : rows.get(at[0]).getInstituteId();
            default -> empty(method);
        });
    }

    private static boolean holds(Map<String, String> where, String column, String value) {
        return !where.containsKey(column) || value.equals(where.get(column));
    }

    static Object empty(Method method) {
        Class<?> type = method.getReturnType();
        return type == boolean.class ? false : type == int.class ? 0 : type == long.class ? (Object) 0L : null;
    }

    @SuppressWarnings("unchecked")
    static <T> T stub(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) ->
                method.getDeclaringClass() != Object.class ? handler.invoke(proxy, method, args)
                        : switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> "stub of " + type.getSimpleName();
                        });
    }

    // ---- admin_core and auth-service -------------------------------------------------------------

    private void answer(HttpExchange exchange) throws IOException {
        connectionsInUseDuringACall.accumulateAndGet(connectionsInUse.get(), Math::max);
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            Script script = path.startsWith("/auth-service") ? authService : adminCore;
            JsonNode asked = path.endsWith("/enrolments-of-user")
                    ? new ObjectMapper().readTree(exchange.getRequestBody().readAllBytes()) : null;
            if (asked != null) {
                List<String> batches = new ArrayList<>();
                asked.get("package_session_ids").forEach(batch -> batches.add(batch.asText()));
                lookups.add(batches);
            } else {
                staffQuestions.incrementAndGet();
            }
            if (!gate.await(5, TimeUnit.SECONDS)) {
                reply(exchange, 504, "");
            } else if (!secret.equals(exchange.getRequestHeaders().getFirst("Signature"))
                    || !"assessment_service".equals(exchange.getRequestHeaders().getFirst("clientName"))) {
                reply(exchange, 401, "");
            } else if (script != null) {
                script.answer(exchange);
            } else {
                Thread.sleep(adminCoreMs);
                reply(exchange, 200, asked != null ? enrolmentRows(asked) : path.endsWith("/institute-roles")
                        ? new ObjectMapper().writeValueAsString(Map.of(exchange.getRequestURI().getQuery().replaceAll(".*userIds=", ""), assignedRoles))
                        : "{\"permissions\":{\"allowLearnersToCreateCourses\":" + learnersMayCreateCourses + "}}");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String enrolmentRows(JsonNode asked) throws IOException {
        List<Map<String, String>> rows = new ArrayList<>();
        for (String[] row : enrolments.toArray(new String[0][])) {
            if (row[0].equals(asked.get("user_id").asText()) && row[1].equals(asked.get("institute_id").asText())
                    && asked.get("package_session_ids").toString().contains("\"" + row[2] + "\"")) {
                Map<String, String> found = new LinkedHashMap<>();
                found.put("package_session_id", row[2]);
                found.put("status", row[3]);
                rows.add(found);
            }
        }
        return new ObjectMapper().writeValueAsString(rows);
    }

    /** From now on nobody listens where admin_core and auth-service were. */
    void stopServer() {
        server.stop(0);
    }

    static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }

    // ---- the lines -------------------------------------------------------------------------------

    /** Collects what these classes log from INFO on. */
    StartWorld listen(Class<?>... classes) {
        for (Class<?> type : classes) {
            Logger logger = (Logger) LoggerFactory.getLogger(type);
            logger.setLevel(Level.INFO);
            logger.addAppender(log);
            loggers.add(logger);
        }
        return this;
    }

    /** The lines written so far, once the checks that were handed over have been made. */
    List<String> lines() {
        Object checker = ReflectionTestUtils.getField(rule, "checker");
        if (checker != null) {
            ThreadPoolExecutor checks = (ThreadPoolExecutor) ReflectionTestUtils.getField(checker, "threads");
            for (int i = 0; i < 6_000 && checks.getCompletedTaskCount() < checks.getTaskCount(); i++) {
                pause(5);
            }
        }
        rule.stop();
        return written();
    }

    /** The lines written so far. */
    List<String> written() {
        synchronized (log) {
            return log.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }
    }

    static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        if (rule != null) {
            rule.stop();
        }
        server.stop(0);
        serverThreads.shutdownNow();
        loggers.forEach(logger -> {
            logger.detachAppender(log);
            logger.setLevel(null);
        });
    }
}
