package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.core.security.TimeLimitedInternalClient.NoAnswer;
import vacademy.io.assessment_service.features.learner_assessment.service.BatchEnrolmentLookup.Batch;
import vacademy.io.common.tracing.RequestIds;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.A;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.B;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.CALLER;

/** The lookup of enrolments in admin_core and the calls it is made of: limits, places, the secret, and what is remembered. */
class BatchEnrolmentLookupTest {

    private static final Batch B1 = new Batch(A, "b-1");
    private static final Batch B2 = new Batch(A, "b-2");

    private final StartWorld world = new StartWorld();

    @BeforeEach
    void setUp() {
        world.rule("enforce");
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
        world.close();
    }

    private Map<Batch, List<String>> ask(Batch... batches) {
        return world.enrolmentLookup.statuses(CALLER, List.of(batches));
    }

    private void assertNoAnswer(String reason, Batch... batches) {
        assertThatThrownBy(() -> ask(batches)).isInstanceOf(NoAnswer.class).hasMessage(reason);
    }

    private static Batch[] batches(int count) {
        return IntStream.range(0, count).mapToObj(i -> new Batch(A, "b-" + i)).toArray(Batch[]::new);
    }

    // ---- the call --------------------------------------------------------------------------------

    @Test
    void theCallNamesTheLearnerTheInstituteAndTheBatchesAndCarriesTheRequestId() {
        AtomicReference<String> asked = new AtomicReference<>();
        world.adminCore = exchange -> {
            asked.set(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("Content-Type")
                    + " " + exchange.getRequestHeaders().getFirst(RequestIds.HEADER));
            StartWorld.reply(exchange, 200, "[{\"package_session_id\":\"b-1\",\"status\":\"INVITED\",\"id\":7},"
                    + "{\"packageSessionId\":\"b-1\",\"status\":\"ACTIVE\"},{\"package_session_id\":\"b-9\",\"status\":\"ACTIVE\"}]");
        };
        MDC.put(RequestIds.MDC_KEY, "req-1");
        // Every row of the batches asked about, with either spelling of the batch id.
        assertThat(ask(B1, B2)).isEqualTo(Map.of(B1, List.of("INVITED", "ACTIVE"), B2, List.of()));
        assertThat(asked).hasValue("POST " + BatchEnrolmentLookup.ROUTE + " application/json req-1");
        assertThat(world.lookups).containsExactly(List.of("b-1", "b-2"));
    }

    @Test
    void whatNamesNoLearnerOrNoBatchIsNotAskedAbout() {
        assertThat(world.enrolmentLookup.statuses(null, List.of(B1))).isEqualTo(Map.of(B1, List.of()));
        assertThat(ask(new Batch(null, "b-1"), new Batch(A, " "))).hasSize(2).allSatisfy((batch, statuses) -> assertThat(statuses).isEmpty());
        assertThat(world.lookups).isEmpty();
        assertThat(world.secretReads).hasValue(0);
    }

    @Test
    void moreBatchesThanOneCallTakesAreAskedInSeveral() {
        world.enrolled(CALLER, A, "b-0", "ACTIVE").enrolled(CALLER, A, "b-200", "PAUSED").enrolled(CALLER, B, "b-1", "ACTIVE");
        Map<Batch, List<String>> found = ask(batches(201));
        assertThat(found).hasSize(201).containsEntry(new Batch(A, "b-0"), List.of("ACTIVE"))
                .containsEntry(new Batch(A, "b-200"), List.of("PAUSED")).containsEntry(B1, List.of());
        assertThat(world.lookups).extracting(List::size).containsExactly(200, 1);
    }

    // ---- limits ----------------------------------------------------------------------------------

    @Test
    void severalCallsShareOneLimit() {
        world.lookupLimitMs = 1_500;
        world.rule("enforce");
        world.adminCoreMs = 900;
        assertNoAnswer("too_slow", batches(401));
        assertThat(world.lookups).hasSize(2);
    }

    @Test
    void anAnswerInPiecesHasTheSameLimitAndItsConnectionIsClosed() throws Exception {
        world.lookupLimitMs = 1_000;
        world.rule("enforce");
        AtomicInteger pieces = new AtomicInteger();
        AtomicReference<IOException> cutOff = new AtomicReference<>();
        world.adminCore = exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try {
                for (; pieces.get() < 600; pieces.incrementAndGet()) {
                    exchange.getResponseBody().write(' ');
                    exchange.getResponseBody().flush();
                    Thread.sleep(50);
                }
            } catch (IOException e) {
                cutOff.set(e);
                throw e;
            }
        };
        assertNoAnswer("too_slow", B1);
        for (int i = 0; i < 200 && cutOff.get() == null; i++) {
            Thread.sleep(50);
        }
        assertThat(cutOff.get()).isNotNull();
        assertThat(pieces.get()).isBetween(1, 599);
    }

    @Test
    void theWaitForTheSecretIsNoPartOfTheLimitAndTakesNoPlace() {
        world.lookupLimitMs = 1_500;
        world.rule("enforce");
        AtomicInteger freePlaces = new AtomicInteger();
        world.before = statement -> {
            freePlaces.set(((Semaphore) ReflectionTestUtils.getField(world.enrolmentLookup, "places")).availablePermits());
            StartWorld.pause(1_700);
        };
        world.enrolled(CALLER, A, "b-1", "ACTIVE");
        assertThat(ask(B1)).containsEntry(B1, List.of("ACTIVE"));
        assertThat(freePlaces).hasValue(world.lookupPlaces);
        world.before = statement -> {
            throw new java.sql.SQLException("no database");
        };
        world.rule("enforce");
        // A failing exam database is not taken for a service that does not answer.
        assertThatThrownBy(() -> ask(B1)).isNotInstanceOf(NoAnswer.class);
    }

    @Test
    void aPlaceIsGivenBackHoweverTheLookupEnds() {
        world.lookupPlaces = 1;
        world.placeWaitMs = 0;
        world.lookupLimitMs = 1_500;
        world.rule("enforce");
        world.adminCore = exchange -> StartWorld.pause(60_000);
        assertNoAnswer("too_slow", B1);
        world.adminCore = exchange -> StartWorld.reply(exchange, 200, "junk");
        assertNoAnswer("unreadable", B1);
        world.adminCore = exchange -> StartWorld.reply(exchange, 500, "");
        assertNoAnswer("status_500", B1);
        world.adminCore = null;
        assertThat(ask(B1)).containsEntry(B1, List.of());
        assertThat(world.lookups).hasSize(4);
    }

    // ---- the connection and the secret -------------------------------------------------------------

    /** Reads one request and its body off a connection; false when there is none. */
    private static boolean readRequest(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        for (int c; !head.toString().endsWith("\r\n\r\n"); head.append((char) c)) {
            if ((c = in.read()) < 0) {
                return false;
            }
        }
        in.readNBytes(Integer.parseInt(head.toString().toLowerCase().split("content-length: ")[1].split("\r")[0]));
        return true;
    }

    /** Listens on a port: every connection gets this many answers and is then closed on the next request. */
    private ServerSocket answers(int perConnection, AtomicInteger connections) throws IOException {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread thread = new Thread(() -> {
            try {
                while (true) {
                    try (Socket connection = server.accept()) {
                        connections.incrementAndGet();
                        for (int i = 0; readRequest(connection.getInputStream()) && i < perConnection; i++) {
                            connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n[]".getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            } catch (IOException e) {
                // The test has ended.
            }
        });
        thread.setDaemon(true);
        thread.start();
        return server;
    }

    @Test
    void aConnectionThatBreaksIsReplacedOnce() throws IOException {
        AtomicInteger connections = new AtomicInteger();
        try (ServerSocket server = answers(1, connections)) {
            BatchEnrolmentLookup lookup = lookupAt(server);
            assertThat(lookup.statuses(CALLER, List.of(B1))).containsEntry(B1, List.of());
            // The kept connection is closed when the second request arrives on it: the request is sent again on a new one.
            assertThat(lookup.statuses(CALLER, List.of(B1))).containsEntry(B1, List.of());
            assertThat(connections).hasValue(2);
        }
        connections.set(0);
        try (ServerSocket server = answers(0, connections)) {
            assertThatThrownBy(() -> lookupAt(server).statuses(CALLER, List.of(B1))).isInstanceOf(NoAnswer.class).hasMessage("IOException");
            assertThat(connections).hasValue(2);
        }
    }

    private BatchEnrolmentLookup lookupAt(ServerSocket server) {
        return lookupAt("http://127.0.0.1:" + server.getLocalPort());
    }

    private BatchEnrolmentLookup lookupAt(String adminCore) {
        return new BatchEnrolmentLookup(world.client, adminCore, 30_000, 32, 500, world.clock::get);
    }

    @Test
    void theSecretIsReadOnceAndAgainWhenAServiceRefusesIt() {
        ask(B1);
        ask(B1);
        assertThat(world.secretReads).hasValue(1);
        world.secret = "secret-2";
        assertNoAnswer("status_401", B1);
        assertThat(ask(B1)).containsEntry(B1, List.of());
        assertThat(world.secretReads).hasValue(2);
    }

    @Test
    void whatCannotBeSentIsNoAnswerAndIsNotQuoted() {
        for (String address : List.of("admin-core:8072", "http://admin core", "")) {
            assertThatThrownBy(() -> lookupAt(address).statuses(CALLER, List.of(B1))).isInstanceOf(NoAnswer.class).hasMessage("IllegalArgumentException");
        }
        world.rule("enforce");
        world.secret = "secret\n1";
        assertNoAnswer("IllegalArgumentException", B1);
        assertThat(world.lookups).isEmpty();
    }

    // ---- what is remembered ------------------------------------------------------------------------

    private void at(Duration time) {
        world.clock.set(time.toNanos());
    }

    @Test
    void anActiveEnrolmentIsRememberedForTwoMinutesAndUsedFromTheTenthSecondOn() {
        world.enrolled(CALLER, A, "b-1", " active ");
        ask(B1);
        at(Duration.ofMillis(9_999));
        assertThat(ask(B1)).containsEntry(B1, List.of(" active "));
        assertThat(world.lookups).hasSize(2);
        at(Duration.ofSeconds(10));
        assertThat(ask(B1)).containsEntry(B1, List.of("ACTIVE"));
        // Only the batch that is not remembered is asked about.
        ask(B1, B2);
        at(Duration.ofMillis(119_999));
        ask(B1);
        assertThat(world.lookups).containsExactly(List.of("b-1"), List.of("b-1"), List.of("b-2"));
        // Two minutes after the first answer, whatever was asked in between.
        at(Duration.ofMinutes(2));
        ask(B1);
        assertThat(world.lookups).hasSize(4);
        // It is this learner's.
        world.enrolmentLookup.statuses("u-2", List.of(B1));
        assertThat(world.lookups).hasSize(5);
    }

    @Test
    void nothingElseIsRemembered() {
        world.enrolled(CALLER, A, "b-1", "TERMINATED");
        assertThat(ask(B1)).containsEntry(B1, List.of("TERMINATED"));
        world.adminCore = exchange -> StartWorld.reply(exchange, 503, "");
        assertNoAnswer("status_503", B1);
        world.adminCore = null;
        world.enrolled(CALLER, A, "b-1", "ACTIVE");
        at(Duration.ofSeconds(30));
        assertThat(ask(B1)).containsEntry(B1, List.of("TERMINATED", "ACTIVE"));
        assertThat(world.lookups).hasSize(3);
    }
}
