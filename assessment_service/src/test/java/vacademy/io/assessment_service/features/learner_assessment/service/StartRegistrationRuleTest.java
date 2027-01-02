package vacademy.io.assessment_service.features.learner_assessment.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.A;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.B;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.CALLER;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.TEST;

/** The rule beyond one request at a time: a caller's requests at once, places, limits, and data that changes under way. */
class StartRegistrationRuleTest {

    private static final String TRY_AGAIN = "VacademyException: The test could not be opened just now. Please try again in a moment.";
    private static final String NOT_ENROLLED = "ForbiddenException: You are not enrolled in a batch this assessment is assigned to";

    private final StartWorld world = new StartWorld();
    private final ExecutorService requests = Executors.newCachedThreadPool();

    @AfterEach
    void tearDown() {
        world.close();
        requests.shutdownNow();
    }

    private StartWorld.Answer open(String learner, String test, String batchIds, String... authorities) {
        return world.open(StartWorld.user(learner, learner, authorities), A, StartWorld.body(learner, learner), test, batchIds, A);
    }

    private StartWorld.Answer open(String learner, String test) {
        return open(learner, test, "b-1", "STUDENT");
    }

    private Future<StartWorld.Answer> openMeanwhile(String learner, String test) {
        return requests.submit(() -> open(learner, test));
    }

    private static void waitUntil(BooleanSupplier reached) throws InterruptedException {
        for (long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); !reached.getAsBoolean(); Thread.sleep(2)) {
            assertThat(System.nanoTime()).isLessThan(until);
        }
    }

    private Map<?, ?> checksUnderWay() {
        return (Map<?, ?>) ReflectionTestUtils.getField(ReflectionTestUtils.getField(world.controller(), "startRegistrationRule"), "checksUnderWay");
    }

    // ---- one caller, several requests ------------------------------------------------------------

    @Test
    void aCallerHasTwoChecksUnderWayAtMostAndIsAskedToTryAgainForOneMore() throws Exception {
        for (String test : List.of(TEST, "as-2", "as-3", "as-4")) {
            world.assigned(test, "b-1", A);
        }
        world.registered("as-4", CALLER).enrolled(CALLER, A, "b-1", "ACTIVE").enrolled("u-2", A, "b-1", "ACTIVE").route("enforce");
        world.gate = new CountDownLatch(1);
        Future<StartWorld.Answer> first = openMeanwhile(CALLER, TEST);
        Future<StartWorld.Answer> second = openMeanwhile(CALLER, "as-2");
        waitUntil(() -> world.lookups.size() == 2);

        assertThat(open(CALLER, "as-3").text()).isEqualTo(TRY_AGAIN);
        assertThat(world.stored("as-3")).isEmpty();
        assertThat(world.lookups).hasSize(2);
        // Another caller has a count of their own.
        Future<StartWorld.Answer> another = openMeanwhile("u-2", TEST);
        waitUntil(() -> world.lookups.size() == 3);
        // What needs no check is not counted: a caller with a registration, and staff.
        assertThat(open(CALLER, "as-4").started()).isTrue();
        assertThat(open(CALLER, "as-3", "b-1", "ADMIN").started()).isTrue();

        world.gate.countDown();
        for (Future<StartWorld.Answer> answer : List.of(first, second, another)) {
            assertThat(answer.get(20, TimeUnit.SECONDS).started()).isTrue();
        }
        assertThat(checksUnderWay()).isEmpty();
        assertThat(open(CALLER, TEST).started()).isTrue();
    }

    @Test
    void theCountIsGivenBackHoweverTheCheckEnds() {
        world.checksPerCaller = 1;
        world.assigned(TEST, "b-1", A).route("enforce");
        world.before = statement -> {
            if (statement.equals("select secret")) {
                throw new SQLException("no database");
            }
        };
        assertThat(open(CALLER, TEST).text()).startsWith("UncategorizedSQLException");
        assertThat(checksUnderWay()).isEmpty();
        world.before = statement -> { };
        assertThat(open(CALLER, TEST).text()).isEqualTo(NOT_ENROLLED);
        assertThat(checksUnderWay()).isEmpty();
        world.adminCore = exchange -> StartWorld.reply(exchange, 500, "");
        assertThat(open(CALLER, TEST).started()).isTrue();
        assertThat(checksUnderWay()).isEmpty();
    }

    @Test
    void manyRequestsAtOnceOfACallerWithoutAnEnrolmentRegisterNobody() throws Exception {
        List<String> tests = List.of(TEST, "as-2", "as-3");
        tests.forEach(test -> world.assigned(test, "b-1", A).assigned(test, "b-2", A));
        world.adminCoreMs = 10;
        world.route("enforce");
        List<Future<StartWorld.Answer>> all = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            String test = tests.get(i % 3);
            String batchIds = i % 5 == 0 ? null : i % 5 == 1 ? "b-2,b-1" : "b-1";
            String institute = i % 7 == 0 ? B : A;
            all.add(requests.submit(() -> world.open(StartWorld.user(CALLER, CALLER, "STUDENT"), institute,
                    StartWorld.body(CALLER, CALLER), test, batchIds, institute)));
        }
        List<String> answers = new ArrayList<>();
        for (Future<StartWorld.Answer> answer : all) {
            answers.add(answer.get(30, TimeUnit.SECONDS).text());
        }
        assertThat(tests).allSatisfy(test -> assertThat(world.stored(test)).isEmpty());
        assertThat(answers.stream().collect(Collectors.toSet())).isEqualTo(Set.of(NOT_ENROLLED, TRY_AGAIN,
                "VacademyException: Batch ids not found", "VacademyException: Assessment not found"));
    }

    @Test
    void aCallerWithoutAnIdIsNotRegistered() {
        world.assigned(TEST, "b-1", A).route("enforce");
        assertThat(open(null, TEST).text()).isEqualTo(NOT_ENROLLED);
        assertThat(world.stored(TEST)).isEmpty();
        assertThat(world.lookups).isEmpty();
    }

    // ---- the data changes between the check and the registration ------------------------------------

    @Test
    void aRegistrationThatNothingWasFoundOutAboutIsNotCreated() {
        world.enrolled(CALLER, A, "b-1", "ACTIVE").route("enforce");
        // The batch is assigned to the test when the check has already seen the test without it.
        world.before = statement -> {
            if (statement.equals("begin")) {
                world.assigned(TEST, "b-1", A);
            }
        };
        assertThat(open(CALLER, TEST).text()).isEqualTo(TRY_AGAIN);
        assertThat(world.stored(TEST)).isEmpty();
        world.before = statement -> { };
        assertThat(open(CALLER, TEST).started()).isTrue();
    }

    @Test
    void aNamedBatchThatWasAssignedAfterTheCheckIsNotDecidedAbout() {
        world.assigned(TEST, "b-1", A).enrolled(CALLER, A, "b-2", "ACTIVE").route("enforce");
        world.before = statement -> {
            if (statement.equals("begin")) {
                world.assigned(TEST, "b-2", A);
            }
        };
        assertThat(open(CALLER, TEST, "b-1,b-2", "STUDENT").text()).isEqualTo(TRY_AGAIN);
        assertThat(world.stored(TEST)).isEmpty();
        assertThat(world.lookups).containsExactly(List.of("b-1"));
    }

    // ---- another service does not answer in time ---------------------------------------------------

    @Test
    void withoutAFreePlaceTheTestStartsAfterTheWait() throws Exception {
        world.lookupPlaces = 1;
        world.placeWaitMs = 100;
        world.listen(StartRegistrationRule.class).assigned(TEST, "b-1", A).route("enforce");
        world.gate = new CountDownLatch(1);
        Future<StartWorld.Answer> first = openMeanwhile("u-2", TEST);
        waitUntil(() -> world.lookups.size() == 1);
        // The first one still has the only place when the second one is answered.
        StartWorld.Answer second = open(CALLER, TEST);
        assertThat(second.started()).isTrue();
        assertThat(second.millis()).isBetween(100L, 20_000L);
        world.gate.countDown();
        assertThat(first.get(20, TimeUnit.SECONDS).text()).isEqualTo(NOT_ENROLLED);
        assertThat(world.lookups).hasSize(1);
        assertThat(world.lines()).containsExactly("TEST_START_CHECK_FAILED reason=busy user=u-1 assessment=as-1 mode=enforce",
                "TEST_START_NOT_ENROLLED user=u-2 institute=inst-a assessment=as-1 batch=b-1 status=none enrolled_elsewhere=false mode=enforce");
    }

    @Test
    void theQuestionWhetherALearnerIsStaffTooHasItsOwnLimit() {
        world.staffLimitMs = 200;
        world.listen(StartRegistrationRule.class).assigned(TEST, "b-1", A).route("enforce");
        world.authService = exchange -> StartWorld.pause(60_000);
        StartWorld.Answer answer = open(CALLER, TEST, "b-1", "STUDENT", "EVALUATOR");
        assertThat(answer.started()).isTrue();
        assertThat(answer.millis()).isBetween(200L, 20_000L);
        assertThat(world.lines()).containsExactly("TEST_START_CHECK_FAILED reason=staff_unknown user=u-1 assessment=as-1 mode=enforce");
    }

    @Test
    void aRequestThatIsInterruptedWhileItWaitsIsAskedToTryAgain() throws Exception {
        world.lookupPlaces = 1;
        world.assigned(TEST, "b-1", A).route("enforce");
        world.gate = new CountDownLatch(1);
        Map<String, String> answers = new ConcurrentHashMap<>();
        Function<String, Thread> request = learner -> {
            Thread thread = new Thread(() -> answers.put(learner,
                    open(learner, TEST).text() + " interrupted=" + Thread.currentThread().isInterrupted()));
            thread.start();
            return thread;
        };
        Thread waitsForTheAnswer = request.apply(CALLER);
        waitUntil(() -> world.lookups.size() == 1);
        Thread waitsForAPlace = request.apply("u-2");
        waitUntil(() -> ((Semaphore) ReflectionTestUtils.getField(world.enrolmentLookup, "places")).hasQueuedThreads());
        for (Thread waiting : List.of(waitsForAPlace, waitsForTheAnswer)) {
            waiting.interrupt();
            waiting.join(20_000);
        }
        assertThat(answers).isEqualTo(Map.of(CALLER, TRY_AGAIN + " interrupted=true", "u-2", TRY_AGAIN + " interrupted=true"));
        assertThat(world.stored(TEST)).isEmpty();
    }

    // ---- log mode ----------------------------------------------------------------------------------

    @Test
    void aCheckInTheBackgroundThatCannotReadTheSecretSaysSo() {
        world.listen(StartRegistrationRule.class).assigned(TEST, "b-1", A).route("log");
        world.before = statement -> {
            if (statement.equals("select secret")) {
                throw new SQLException("no database");
            }
        };
        assertThat(open(CALLER, TEST).started()).isTrue();
        assertThat(world.lines()).containsExactly("TEST_START_CHECK_FAILED reason=UncategorizedSQLException user=u-1 assessment=as-1 mode=log");
    }

    @Test
    void whatGoesWrongWhileACheckIsHandedOverStaysOutOfTheRequest() {
        StartRegistrationRule rule = world.listen(StartRegistrationRule.class).rule("log");
        StartRegistrationRule.Opening opening = rule.opening(StartWorld.user(CALLER, CALLER, "STUDENT"), A, TEST, A, "b-1");
        rule.registered(opening, List.of(), null);
        assertThat(world.lines()).containsExactly("Start registration check could not be handed over: NullPointerException");
        // It holds the signed-in user: written out, it is one word.
        assertThat(opening).hasToString("Opening");
    }
}
