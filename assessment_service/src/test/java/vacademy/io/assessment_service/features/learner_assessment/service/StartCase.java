package vacademy.io.assessment_service.features.learner_assessment.service;

import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.A;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.B;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.CALLER;
import static vacademy.io.assessment_service.features.learner_assessment.service.StartWorld.TEST;

/**
 * One request to open a test, the state it meets, and what comes of it: with the switch off or at
 * log ({@code today}) and in enforce mode.
 *
 * <p>Unless a case says otherwise: the test is found by institute A and assigned to the batches
 * b-1 and b-2 of institute A, in that order; the caller is the learner u-1, signed in to institute
 * A, who has no registration for it, and names institute A, both batches, their own user id and
 * username; admin_core has no enrolment row of theirs. The caller has a registration for another
 * test, which is assigned to b-9 and found by institutes A and B.
 */
final class StartCase {

    /** An earlier request of the same caller, through the whole route. */
    enum Earlier {
        NONE,
        /** It is answered before this one is sent. */
        ANSWERED,
        /** Both find no registration; this one is stored first. */
        STORED_AFTER_THIS_ONE,
        /** Both find no registration; the earlier one is stored first. */
        STORED_BEFORE_THIS_ONE
    }

    /** The answer to this request, and the registration it leaves (null = none). */
    record Expected(String answer, String stored) {

        static Expected created(String batch, String institute, String user) {
            return new Expected("200", "user=" + user + " batch=" + batch + " institute=" + institute);
        }

        static Expected refused(String message) {
            return new Expected("VacademyException: " + message, null);
        }

        static final Expected NOT_ENROLLED =
                new Expected("ForbiddenException: You are not enrolled in a batch this assessment is assigned to", null);
        /** The caller's registration, stored before, is used. */
        static final Expected EXISTING = new Expected("200", null);
        static final String DUPLICATE = "DataIntegrityViolationException: duplicate key value: assessment_user_registration_unique";
        static final Expected NOT_NULL =
                new Expected("DataIntegrityViolationException: not-null property references a null or transient value", null);
    }

    private static final String ANOTHER_TEST = "as-9";

    final String name;
    private Consumer<StartWorld> scene = world -> { };
    String[] authorities = {"STUDENT"};
    boolean superAdmin;
    String clientId = A;
    String instituteId = A;
    String batchIds = "b-1,b-2";
    String bodyUserId = CALLER;
    String bodyUsername = CALLER;
    String callerUsername = CALLER;
    boolean standardBatches = true;
    Date opens;
    Date closes;
    Earlier earlier = Earlier.NONE;

    Expected today = Expected.created("b-1", A, CALLER);
    Expected enforce = today;
    /** The lines of log mode; enforce mode writes the same with its own mode word. {@code %s} = the mode. */
    List<String> lines = List.of();
    /** The batch ids of each call admin_core gets about the caller's enrolments in log mode. */
    List<List<String>> asked = List.of(List.of("b-1", "b-2"));
    /** The same in enforce mode, and the lines there, where they differ. */
    List<List<String>> askedEnforced;
    List<String> linesEnforced;

    private StartCase(String name) {
        this.name = name;
    }

    void applyTo(StartWorld world) {
        if (standardBatches) {
            world.assigned(TEST, "b-1", A).assigned(TEST, "b-2", A);
        }
        world.assigned(ANOTHER_TEST, "b-9", A).foundBy(ANOTHER_TEST, B).registered(ANOTHER_TEST, CALLER);
        world.test(TEST).setBoundStartTime(opens);
        world.test(TEST).setBoundEndTime(closes);
        scene.accept(world);
    }

    List<String> lines(String mode) {
        List<String> all = mode.equals("off") ? List.of() : mode.equals("enforce") && linesEnforced != null ? linesEnforced : lines;
        return all.stream().map(line -> line.formatted(mode)).toList();
    }

    List<List<String>> asked(String mode) {
        return mode.equals("off") ? List.of() : mode.equals("enforce") && askedEnforced != null ? askedEnforced : asked;
    }

    Expected expected(String mode) {
        return mode.equals("enforce") ? enforce : today;
    }

    CustomUserDetails caller() {
        return StartWorld.user(CALLER, callerUsername, authorities);
    }

    StartWorld.Answer open(StartWorld world) {
        return world.open(caller(), clientId, StartWorld.body(bodyUserId, bodyUsername), TEST, batchIds, instituteId);
    }

    /** Sends the request, and the earlier one if there is one: {this one's answer, the earlier one's}. */
    List<StartWorld.Answer> send(StartWorld world) throws Exception {
        if (earlier == Earlier.NONE) {
            return List.of(open(world));
        }
        if (earlier == Earlier.ANSWERED) {
            StartWorld.Answer first = open(world);
            return List.of(open(world), first);
        }
        // Both have looked for a registration before one of them goes on to its commit.
        boolean thisOneFirst = earlier == Earlier.STORED_AFTER_THIS_ONE;
        CountDownLatch bothLooked = new CountDownLatch(2);
        CountDownLatch firstStored = new CountDownLatch(1);
        ThreadLocal<Boolean> earlierOne = ThreadLocal.withInitial(() -> false);
        world.before = statement -> {
            if (statement.equals("insert registration")) {
                bothLooked.countDown();
                await(bothLooked);
                if (earlierOne.get() == thisOneFirst) {
                    await(firstStored);
                }
            }
        };
        CompletableFuture<StartWorld.Answer> other = CompletableFuture.supplyAsync(() -> {
            earlierOne.set(true);
            StartWorld.Answer answer = open(world);
            if (!thisOneFirst) {
                firstStored.countDown();
            }
            return answer;
        });
        StartWorld.Answer mine = open(world);
        firstStored.countDown();
        return List.of(mine, other.get(30, TimeUnit.SECONDS));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the other request did not get there");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public String toString() {
        return name;
    }

    // ---- writing a case --------------------------------------------------------------------------

    private StartCase scene(Consumer<StartWorld> scene) {
        this.scene = scene;
        return this;
    }

    private StartCase set(Consumer<StartCase> change) {
        change.accept(this);
        return this;
    }

    private StartCase roles(String... authorities) {
        this.authorities = authorities;
        return this;
    }

    private StartCase nothingAsked() {
        this.asked = List.of();
        return this;
    }

    private StartCase asksAbout(String... batches) {
        this.asked = List.of(List.of(batches));
        return this;
    }

    private StartCase notEnrolled(String status) {
        this.enforce = Expected.NOT_ENROLLED;
        this.lines = List.of(line(A, "b-1", status, false));
        return this;
    }

    private StartCase enrolledElsewhere(String batch, String institute, String status) {
        this.enforce = Expected.created(batch, institute, CALLER);
        this.lines = List.of(line(A, "b-1", status, true));
        return this;
    }

    private StartCase checkFailed(String reason) {
        this.lines = List.of("TEST_START_CHECK_FAILED reason=" + reason + " user=u-1 assessment=as-1 mode=%s");
        return this;
    }

    private StartCase alsoWrites(String line) {
        List<String> all = new ArrayList<>(this.lines);
        all.add(line);
        this.lines = all;
        return this;
    }

    private StartCase refusedAlways(String message) {
        this.today = Expected.refused(message);
        this.enforce = this.today;
        return this;
    }

    /** The registration is created and rolled back: log mode has nothing to check, enforce mode has asked before. */
    private StartCase outsideTheWindow(String message) {
        this.askedEnforced = this.asked;
        return refusedAlways(message).nothingAsked();
    }

    /** The registration of today, for a body that names this user id; enforce mode stores the caller's own. */
    private StartCase storedFor(String user) {
        this.today = Expected.created("b-1", A, user);
        return this;
    }

    private static String line(String institute, String batch, String status, boolean elsewhere) {
        return "TEST_START_NOT_ENROLLED user=u-1 institute=" + institute + " assessment=as-1 batch=" + batch
                + " status=" + status + " enrolled_elsewhere=" + elsewhere + " mode=%s";
    }

    private static final String OTHER_USER = "TEST_START_OTHER_USER_NAMED user=u-1 named=u-2 assessment=as-1 mode=%s";
    private static final String OTHER_USERNAME = "TEST_START_OTHER_USERNAME_NAMED user=u-1 assessment=as-1 mode=%s";
    private static final long HOUR = 3_600_000;

    private static Consumer<StartWorld> enrolled(String batch, String status) {
        return world -> world.enrolled(CALLER, A, batch, status);
    }

    private static Consumer<StartWorld> adminCoreAnswers(int status, String body) {
        return world -> world.adminCore = exchange -> StartWorld.reply(exchange, status, body);
    }

    static List<StartCase> all() {
        return List.of(
                // ---- a learner and their enrolment
                new StartCase("active enrolment in the first named batch of the test").scene(enrolled("b-1", "ACTIVE")),
                new StartCase("active enrolment stored as ' Active '").scene(enrolled("b-1", " Active ")),
                new StartCase("active enrolment stored as 'active', next to an older TERMINATED row")
                        .scene(enrolled("b-1", "TERMINATED").andThen(enrolled("b-1", "active"))),
                new StartCase("the only enrolment has another status")
                        .scene(enrolled("b-1", "TERMINATED")).notEnrolled("TERMINATED"),
                new StartCase("the enrolments have other statuses: the first one answered is named")
                        .scene(enrolled("b-1", " INACTIVE ").andThen(enrolled("b-1", "EXPIRED")).andThen(enrolled("b-2", "INVITED")))
                        .notEnrolled("INACTIVE"),
                new StartCase("an enrolment row without a status").scene(enrolled("b-1", null)).notEnrolled("-"),
                new StartCase("no enrolment at all").notEnrolled("none"),
                new StartCase("enrolled in a named batch that is not a batch of the test")
                        .scene(enrolled("b-9", "ACTIVE")).set(c -> c.batchIds = "b-9,b-1").asksAbout("b-1").notEnrolled("none"),
                new StartCase("active enrolment only in the second named batch of the test")
                        .scene(enrolled("b-1", "EXPIRED").andThen(enrolled("b-2", "ACTIVE"))).enrolledElsewhere("b-2", A, "EXPIRED"),
                new StartCase("active in both batches, named in the other order: the test's order decides")
                        .scene(enrolled("b-1", "ACTIVE").andThen(enrolled("b-2", "ACTIVE"))).set(c -> c.batchIds = "b-2,b-1"),
                new StartCase("active in the second and third of three batches: the second is used")
                        .scene(enrolled("b-3", "ACTIVE").andThen(enrolled("b-2", "ACTIVE")).andThen(w -> w.assigned(TEST, "b-3", A)))
                        .set(c -> c.batchIds = "b-3,b-2,b-1").asksAbout("b-1", "b-2", "b-3").enrolledElsewhere("b-2", A, "none"),
                new StartCase("only one of the test's batches is named, and the enrolment is in the other")
                        .scene(enrolled("b-2", "ACTIVE")).set(c -> c.batchIds = "b-1").asksAbout("b-1").notEnrolled("none"),
                new StartCase("batch ids are matched as they are written: one with a space names no batch, one named twice names one")
                        .scene(enrolled("b-2", "ACTIVE")).set(c -> c.batchIds = "b-1, b-2,b-1").asksAbout("b-1").notEnrolled("none"),
                new StartCase("the enrolment is another learner's")
                        .scene(w -> w.enrolled("u-2", A, "b-1", "ACTIVE")).notEnrolled("none"),
                new StartCase("the enrolment in that batch is at another institute")
                        .scene(w -> w.enrolled(CALLER, B, "b-1", "ACTIVE")).notEnrolled("none"),
                new StartCase("the batches of the test are stored with two institutes: each is asked for its own")
                        .scene(w -> w.assigned(TEST, "b-1", A).assigned(TEST, "b-2", B).enrolled(CALLER, B, "b-2", "ACTIVE"))
                        .set(c -> {
                            c.standardBatches = false;
                            c.asked = List.of(List.of("b-1"), List.of("b-2"));
                        }).enrolledElsewhere("b-2", B, "none"),

                // ---- staff and platform super admins
                new StartCase("staff of the institute the test is opened in").roles("ADMIN").nothingAsked(),
                new StartCase("a teacher of the institute").roles("TEACHER").nothingAsked(),
                new StartCase("a learner the institute also assigned a staff role, not enrolled")
                        .roles("STUDENT", "EVALUATOR").scene(w -> w.assignedRoles = Set.of("STUDENT", "EVALUATOR")),
                new StartCase("a learner the institute also assigned a staff role, with an active enrolment only in the second named batch")
                        .roles("STUDENT", "EVALUATOR").scene(enrolled("b-2", "ACTIVE").andThen(w -> w.assignedRoles = Set.of("STUDENT", "EVALUATOR")))
                        .enrolledElsewhere("b-2", A, "none"),
                new StartCase("a learner with another authority the institute did not assign as a role")
                        .roles("STUDENT", "READ").scene(w -> w.assignedRoles = Set.of("STUDENT")).notEnrolled("none"),
                new StartCase("a learner who is also a teacher, where learners may not create courses")
                        .roles("STUDENT", "TEACHER").scene(w -> w.assignedRoles = Set.of("STUDENT", "TEACHER")),
                new StartCase("a learner who is also a teacher, where learners may create courses")
                        .roles("STUDENT", "TEACHER").scene(w -> {
                            w.assignedRoles = Set.of("STUDENT", "TEACHER");
                            w.learnersMayCreateCourses = true;
                        }).notEnrolled("none"),
                new StartCase("a learner with another authority whose roles cannot be read, with an active enrolment")
                        .roles("STUDENT", "EVALUATOR").scene(enrolled("b-1", "ACTIVE").andThen(StartCase::rolesCannotBeRead)),
                new StartCase("a learner with another authority whose roles cannot be read, not enrolled")
                        .roles("STUDENT", "EVALUATOR").scene(StartCase::rolesCannotBeRead).checkFailed("staff_unknown"),
                new StartCase("staff of a second institute the test is found by, who name that institute")
                        .roles("ADMIN").scene(w -> w.foundBy(TEST, B)).set(c -> c.clientId = c.instituteId = B).nothingAsked(),
                new StartCase("staff of another institute: the institute header is not the test's")
                        .roles("ADMIN").set(c -> c.clientId = B).notEnrolled("none"),
                new StartCase("staff who send no institute header")
                        .roles("ADMIN").set(c -> c.clientId = null).notEnrolled("none"),
                new StartCase("an account with no role in the institute").roles().notEnrolled("none"),
                new StartCase("a platform super admin").roles().set(c -> c.superAdmin = true).nothingAsked(),
                new StartCase("a platform super admin who sends no institute header")
                        .set(c -> {
                            c.superAdmin = true;
                            c.clientId = null;
                        }).nothingAsked(),

                // ---- nothing to decide
                new StartCase("the caller already has a registration").scene(w -> w.registered(TEST, CALLER))
                        .set(c -> c.today = c.enforce = Expected.EXISTING).nothingAsked(),
                new StartCase("a learner with another authority who already has a registration").roles("STUDENT", "EVALUATOR")
                        .scene(w -> w.registered(TEST, CALLER)).set(c -> c.today = c.enforce = Expected.EXISTING).nothingAsked(),
                new StartCase("no batch ids").set(c -> c.batchIds = null).refusedAlways("Batch ids not found").nothingAsked(),
                new StartCase("blank batch ids").set(c -> c.batchIds = "  ").refusedAlways("Batch ids not found").nothingAsked(),
                new StartCase("batch ids that name nothing").set(c -> c.batchIds = ",").refusedAlways("Assessment batch not found").nothingAsked(),
                new StartCase("no batch of the test among the named ones").scene(enrolled("b-9", "ACTIVE"))
                        .set(c -> c.batchIds = "b-9,b-8").refusedAlways("Assessment batch not found").nothingAsked(),
                new StartCase("the test is not found by the institute the request names").scene(enrolled("b-1", "ACTIVE"))
                        .set(c -> c.instituteId = B).refusedAlways("Assessment not found").nothingAsked(),
                new StartCase("the test is not found by the institute the request names, and the caller is staff there")
                        .roles("ADMIN").set(c -> c.clientId = c.instituteId = B).refusedAlways("Assessment not found").nothingAsked(),

                // ---- outside the test's window
                new StartCase("before the window, with an active enrolment").scene(enrolled("b-1", "ACTIVE"))
                        .set(c -> c.opens = new Date(System.currentTimeMillis() + HOUR)).outsideTheWindow("Assessment not yet started"),
                new StartCase("before the window, without an enrolment")
                        .set(c -> c.opens = new Date(System.currentTimeMillis() + HOUR)).outsideTheWindow("Assessment not yet started"),
                new StartCase("after the window, without an enrolment")
                        .set(c -> c.closes = new Date(System.currentTimeMillis() - HOUR)).outsideTheWindow("Assessment has ended"),

                // ---- the enrolment cannot be looked up
                new StartCase("the service has no secret for its calls: nothing is sent")
                        .scene(w -> w.secret = null).checkFailed("no_secret").nothingAsked(),
                new StartCase("admin_core answers 500").scene(adminCoreAnswers(500, "")).checkFailed("status_500"),
                new StartCase("admin_core answers 404").scene(adminCoreAnswers(404, "{}")).checkFailed("status_404"),
                new StartCase("admin_core answers an empty body").scene(adminCoreAnswers(200, "")).checkFailed("unreadable"),
                new StartCase("admin_core answers null").scene(adminCoreAnswers(200, "null")).checkFailed("unreadable"),
                new StartCase("admin_core answers junk").scene(adminCoreAnswers(200, "<html>busy</html>")).checkFailed("unreadable"),
                new StartCase("admin_core answers null in place of a row").scene(adminCoreAnswers(200, "[null]")).checkFailed("unreadable"),
                new StartCase("admin_core answers a row without a batch id")
                        .scene(adminCoreAnswers(200, "[{\"status\":\"ACTIVE\"}]")).checkFailed("unreadable"),
                new StartCase("admin_core takes longer than the limit").scene(w -> {
                    w.lookupLimitMs = 100;
                    w.adminCore = exchange -> StartWorld.pause(60_000);
                }).checkFailed("too_slow"),

                // ---- whose registration it is
                new StartCase("the body names another user").scene(enrolled("b-1", "ACTIVE"))
                        .set(c -> c.bodyUserId = "u-2").storedFor("u-2").alsoWrites(OTHER_USER),
                new StartCase("the body names no user").scene(enrolled("b-1", "ACTIVE")).set(c -> {
                    c.bodyUserId = null;
                    c.today = Expected.NOT_NULL;
                    c.askedEnforced = c.asked;
                }).nothingAsked(),
                new StartCase("the body names a blank user").scene(enrolled("b-1", "ACTIVE")).set(c -> c.bodyUserId = "  ").storedFor("  "),
                new StartCase("the body names another user and the caller has no enrolment")
                        .set(c -> c.bodyUserId = "u-2").storedFor("u-2").notEnrolled("none").alsoWrites(OTHER_USER),
                new StartCase("the body names another user and the caller is staff").roles("ADMIN")
                        .set(c -> c.bodyUserId = "u-2").storedFor("u-2").nothingAsked().alsoWrites(OTHER_USER),
                new StartCase("the body names another user and the lookup fails").scene(adminCoreAnswers(503, ""))
                        .set(c -> c.bodyUserId = "u-2").storedFor("u-2").checkFailed("status_503").alsoWrites(OTHER_USER),
                new StartCase("the body names another user and the caller already has a registration")
                        .scene(w -> w.registered(TEST, CALLER)).set(c -> {
                            c.bodyUserId = "u-2";
                            c.today = c.enforce = Expected.EXISTING;
                        }).nothingAsked(),
                new StartCase("the body names another user, who already has a registration").scene(enrolled("b-1", "ACTIVE")
                        .andThen(w -> w.registered(TEST, "u-2"))).set(c -> {
                            c.bodyUserId = "u-2";
                            c.today = new Expected(Expected.DUPLICATE, null);
                            c.askedEnforced = c.asked;
                            c.linesEnforced = List.of(OTHER_USER);
                        }).nothingAsked(),

                // ---- whose username it carries
                new StartCase("the body names another username").scene(enrolled("b-1", "ACTIVE"))
                        .set(c -> c.bodyUsername = "someone_else").alsoWrites(OTHER_USERNAME),
                new StartCase("the body names the caller's username in another letter case").scene(enrolled("b-1", "ACTIVE"))
                        .set(c -> c.bodyUsername = "U-1").alsoWrites(OTHER_USERNAME),
                new StartCase("the body names the caller's username with a space after it").scene(enrolled("b-1", "ACTIVE"))
                        .set(c -> c.bodyUsername = "u-1 ").alsoWrites(OTHER_USERNAME),
                new StartCase("the body names no username").scene(enrolled("b-1", "ACTIVE")).set(c -> {
                    c.bodyUsername = null;
                    c.today = c.enforce = Expected.NOT_NULL;
                    c.askedEnforced = c.asked;
                }).nothingAsked(),
                new StartCase("the body names a blank username").scene(enrolled("b-1", "ACTIVE")).set(c -> c.bodyUsername = "  "),
                new StartCase("the account's username has an invisible character that sign-in removes, and the body names it without")
                        .scene(enrolled("b-1", "ACTIVE")).set(c -> c.callerUsername = "\u200Bu-1"),
                new StartCase("the body names another username and another user, and the caller has no enrolment").set(c -> {
                    c.bodyUserId = "u-2";
                    c.bodyUsername = "someone_else";
                }).storedFor("u-2").notEnrolled("none").alsoWrites(OTHER_USER).alsoWrites(OTHER_USERNAME),

                // ---- what a line may carry
                new StartCase("ids and statuses that are not plain words are not written")
                        .scene(w -> w.assigned(TEST, "batch one", "institute\none")
                                .enrolled(CALLER, "institute\none", "batch one", "PENDING FOR APPROVAL"))
                        .set(c -> {
                            c.standardBatches = false;
                            c.batchIds = "batch one";
                            c.bodyUserId = "someone@example.com";
                            c.bodyUsername = "someone@example.com";
                            c.today = Expected.created("batch one", "institute\none", "someone@example.com");
                            c.enforce = Expected.NOT_ENROLLED;
                            c.lines = List.of("TEST_START_NOT_ENROLLED user=u-1 institute=invalid assessment=as-1 batch=invalid"
                                            + " status=invalid enrolled_elsewhere=false mode=%s",
                                    "TEST_START_OTHER_USER_NAMED user=u-1 named=invalid assessment=as-1 mode=%s", OTHER_USERNAME);
                        }).asksAbout("batch one"),

                // ---- an earlier request of the same caller, through the whole route
                new StartCase("after an earlier request was answered, enrolled").scene(enrolled("b-1", "ACTIVE"))
                        .set(c -> c.earlier = Earlier.ANSWERED),
                new StartCase("after an earlier request was answered, not enrolled").notEnrolled("none").set(c -> {
                    c.earlier = Earlier.ANSWERED;
                    c.askedEnforced = List.of(c.asked.get(0), c.asked.get(0));
                    c.linesEnforced = List.of(c.lines.get(0), c.lines.get(0));
                }),
                new StartCase("two overlapping requests, this one stored first").scene(enrolled("b-1", "ACTIVE")).set(c -> {
                    c.earlier = Earlier.STORED_AFTER_THIS_ONE;
                    c.askedEnforced = List.of(c.asked.get(0), c.asked.get(0));
                }),
                new StartCase("two overlapping requests, the earlier one stored first").scene(enrolled("b-1", "ACTIVE")).set(c -> {
                    c.earlier = Earlier.STORED_BEFORE_THIS_ONE;
                    c.askedEnforced = List.of(c.asked.get(0), c.asked.get(0));
                    c.today = c.enforce = new Expected(Expected.DUPLICATE, c.today.stored());
                })
        );
    }

    private static void rolesCannotBeRead(StartWorld world) {
        world.authService = exchange -> StartWorld.reply(exchange, 503, "");
    }
}
