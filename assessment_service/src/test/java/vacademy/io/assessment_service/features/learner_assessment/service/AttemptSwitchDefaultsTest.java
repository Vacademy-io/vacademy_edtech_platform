package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.assessment_service.core.config.RegistrationUserDetails;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.core.security.RecordInstituteChecks;
import vacademy.io.assessment_service.core.security.SignedTokenIdentity;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentAttemptStatusManager;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The two rules of the attempt routes as the service's own application.properties sets them:
 * both in log mode, the name on the own row allowed, until the deployment sets the variables.
 */
class AttemptSwitchDefaultsTest {

    private static final String A = "aaaaaaaa-0000-4000-8000-00000000000a";
    private static final String PAPER = "{}";

    @AfterEach
    void release() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static Properties declared() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = AttemptSwitchDefaultsTest.class.getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        return declared;
    }

    private static MockEnvironment deployment() throws Exception {
        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared()));
        return deployment;
    }

    /** The placeholder a constructor parameter is filled from. */
    private static String placeholder(Constructor<?> constructor, int parameter) {
        return constructor.getParameters()[parameter].getAnnotation(Value.class).value();
    }

    private static Constructor<AttemptOwnerRule> ownerRule() throws Exception {
        return AttemptOwnerRule.class.getConstructor(String.class, String.class, AssessmentInstituteGuard.class,
                RecordInstituteChecks.class);
    }

    private static AttemptOwnerRule ownerRule(MockEnvironment deployment) throws Exception {
        return ownerRule().newInstance(deployment.resolveRequiredPlaceholders(placeholder(ownerRule(), 0)),
                deployment.resolveRequiredPlaceholders(placeholder(ownerRule(), 1)), null, null);
    }

    private static AttemptAfterHandIn afterHandIn(MockEnvironment deployment) throws Exception {
        Constructor<AttemptAfterHandIn> constructor = AttemptAfterHandIn.class.getConstructor(String.class);
        return constructor.newInstance(deployment.resolveRequiredPlaceholders(placeholder(constructor, 0)));
    }

    /** A request whose token names the same user as the row found, on an attempt of another user's row. */
    private static Boolean decisionOnAnotherUsersAttempt(AttemptOwnerRule rule, String tokenUser, String ownRowName) {
        AssessmentUserRegistration own = new AssessmentUserRegistration();
        own.setId("reg-own");
        own.setUserId("u-earlier");
        own.setUsername(ownRowName);
        own.setInstituteId(A);
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("attempt-1");
        attempt.setRegistration(own);
        UserServiceDTO found = new UserServiceDTO();
        found.setUserId("u-earlier");
        found.setUsername("amy");
        CustomUserDetails caller = new RegistrationUserDetails(found, "reg-newer");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", A);
        request.setAttribute(SignedTokenIdentity.ATTRIBUTE, new SignedTokenIdentity(tokenUser, "amy"));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return rule.decide(attempt, caller, "submit", true, true);
    }

    /** Handed in two minutes ago; its result is missing. */
    private static StudentAttempt handedIn() {
        return handedIn(120_000);
    }

    private static StudentAttempt handedIn(long millisAgo) {
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId("attempt-1");
        attempt.setStatus("ENDED");
        attempt.setSubmitTime(new Date(System.currentTimeMillis() - millisAgo));
        attempt.setSubmitData(PAPER);
        attempt.setAttemptData(PAPER);
        attempt.setResultStatus("PENDING");
        return attempt;
    }

    /** The thread a rule keeps for what it starts later. */
    private static ScheduledThreadPoolExecutor ownThread(AttemptAfterHandIn rule) {
        return (ScheduledThreadPoolExecutor) ReflectionTestUtils.getField(rule, "ownThread");
    }

    @Test
    void theFileDeclaresEachSwitchWithItsVariableAndItsDefault() throws Exception {
        Properties declared = declared();
        assertThat(declared.getProperty("assessment.attempt-owner.mode"))
                .isEqualTo("${ASSESSMENT_ATTEMPT_OWNER_MODE:log}");
        assertThat(declared.getProperty("assessment.attempt-owner.name-on-own-row"))
                .isEqualTo("${ASSESSMENT_ATTEMPT_OWNER_NAME_ON_OWN_ROW:allow}");
        assertThat(declared.getProperty("assessment.attempt-after-hand-in.mode"))
                .isEqualTo("${ASSESSMENT_ATTEMPT_AFTER_HAND_IN_MODE:log}");

        // Each rule reads the key the file declares, with the same default where the key is absent.
        assertThat(placeholder(ownerRule(), 0)).isEqualTo("${assessment.attempt-owner.mode:log}");
        assertThat(placeholder(ownerRule(), 1)).isEqualTo("${assessment.attempt-owner.name-on-own-row:allow}");
        assertThat(placeholder(AttemptAfterHandIn.class.getConstructor(String.class), 0))
                .isEqualTo("${assessment.attempt-after-hand-in.mode:log}");
    }

    @Test
    void builtFromTheFileBothRulesOnlyWriteTheirLines() throws Exception {
        MockEnvironment deployment = deployment();
        assertThat(deployment.resolveRequiredPlaceholders(placeholder(ownerRule(), 0))).isEqualTo("log");
        assertThat(deployment.resolveRequiredPlaceholders(placeholder(ownerRule(), 1))).isEqualTo("allow");

        // Log mode: no decision of its own, for a caller enforce mode refuses and for one it passes.
        assertThat(decisionOnAnotherUsersAttempt(ownerRule(deployment), "u-now", "bob")).isNull();
        assertThat(decisionOnAnotherUsersAttempt(ownerRule(deployment), "u-now", "amy")).isNull();
        assertThat(afterHandIn(deployment).leavesAsHandedIn(handedIn(), "submit", PAPER)).isFalse();
        assertThat(afterHandIn(deployment).isEnforced()).isFalse();
        // No work of a hand-in starts again, now or later, and the rule has no thread.
        AttemptAfterHandIn fromTheFile = afterHandIn(deployment);
        assertThat(fromTheFile.millisUntilWorkStartsAgain(handedIn())).isEqualTo(AttemptAfterHandIn.NOT_AT_ALL);
        assertThat(fromTheFile.millisUntilWorkStartsAgain(handedIn(3_000))).isEqualTo(AttemptAfterHandIn.NOT_AT_ALL);
        assertThat(ownThread(fromTheFile).getPoolSize()).isZero();
        assertThat(ownThread(fromTheFile).getQueue()).isEmpty();
    }

    @Test
    void theDeploymentsVariablesReachTheRules() throws Exception {
        MockEnvironment deployment = deployment();
        deployment.setProperty("ASSESSMENT_ATTEMPT_OWNER_MODE", "enforce");
        assertThat(decisionOnAnotherUsersAttempt(ownerRule(deployment), "u-now", "bob")).isFalse();
        assertThat(decisionOnAnotherUsersAttempt(ownerRule(deployment), "u-now", "amy")).isTrue();
        // The hand-in rule has a variable of its own: it is still in log mode.
        assertThat(afterHandIn(deployment).leavesAsHandedIn(handedIn(), "submit", PAPER)).isFalse();

        deployment.setProperty("ASSESSMENT_ATTEMPT_OWNER_NAME_ON_OWN_ROW", "refuse");
        assertThat(decisionOnAnotherUsersAttempt(ownerRule(deployment), "u-now", "amy")).isFalse();

        deployment.setProperty("ASSESSMENT_ATTEMPT_AFTER_HAND_IN_MODE", "enforce");
        assertThat(afterHandIn(deployment).leavesAsHandedIn(handedIn(), "submit", PAPER)).isTrue();
        assertThat(afterHandIn(deployment).isEnforced()).isTrue();
        // The work of a hand-in starts again: now for one of two minutes ago, within its first minute later.
        assertThat(afterHandIn(deployment).millisUntilWorkStartsAgain(handedIn())).isZero();
        assertThat(afterHandIn(deployment).millisUntilWorkStartsAgain(handedIn(3_000))).isBetween(1L, 57_001L);

        deployment.setProperty("ASSESSMENT_ATTEMPT_OWNER_MODE", "off");
        deployment.setProperty("ASSESSMENT_ATTEMPT_AFTER_HAND_IN_MODE", "off");
        assertThat(decisionOnAnotherUsersAttempt(ownerRule(deployment), "u-now", "bob")).isNull();
        assertThat(afterHandIn(deployment).leavesAsHandedIn(handedIn(), "submit", PAPER)).isFalse();
    }

    @Test
    void theContainerBuildsBothRulesFromTheFileAndPutsThemWhereTheyAreAsked() throws Exception {
        AttemptOwnerRule before = AttemptOwnerRule.current();
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        Logger[] loggers = {(Logger) LoggerFactory.getLogger(AttemptOwnerRule.class),
                (Logger) LoggerFactory.getLogger(AttemptAfterHandIn.class)};
        for (Logger logger : loggers) {
            logger.addAppender(log);
        }
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources()
                    .addLast(new PropertiesPropertySource("application", declared()));
            put(context, AssessmentInstituteGuard.class);
            put(context, RecordInstituteChecks.class);
            // The manager and the restart as the container fills them: everything but the rule is a mock.
            Set<Class<?>> parts = new LinkedHashSet<>();
            for (Class<?> asks : List.of(LearnerAssessmentAttemptStatusManager.class, RestartAssessmentService.class)) {
                for (Field part : asks.getDeclaredFields()) {
                    if (part.isAnnotationPresent(Autowired.class)) {
                        parts.add(part.getType());
                    }
                }
            }
            assertThat(parts).contains(AttemptAfterHandIn.class, RestartAssessmentService.class);
            parts.removeAll(Set.of(AttemptAfterHandIn.class, RestartAssessmentService.class));
            parts.forEach(part -> put(context, part));
            context.register(AttemptOwnerRule.class, AttemptAfterHandIn.class, RestartAssessmentService.class,
                    LearnerAssessmentAttemptStatusManager.class);
            context.refresh();

            assertThat(AttemptOwnerRule.current()).isSameAs(context.getBean(AttemptOwnerRule.class)).isNotSameAs(before);
            for (Object asks : List.of(context.getBean(LearnerAssessmentAttemptStatusManager.class),
                    context.getBean(RestartAssessmentService.class))) {
                assertThat(ReflectionTestUtils.getField(asks, "attemptAfterHandIn"))
                        .isSameAs(context.getBean(AttemptAfterHandIn.class));
            }
            // Each property is named once at the start, with the value it has.
            assertThat(log.list).extracting(ILoggingEvent::getLevel).containsOnly(Level.INFO);
            assertThat(log.list).extracting(ILoggingEvent::getFormattedMessage).containsExactlyInAnyOrder(
                    "assessment.attempt-owner.mode=log", "assessment.attempt-owner.name-on-own-row=allow",
                    "assessment.attempt-after-hand-in.mode=log");
        } finally {
            for (Logger logger : loggers) {
                logger.detachAppender(log);
            }
            before.install();
        }
    }

    @Test
    void theContainerStopsTheThreadOfTheHandInRuleAndWhatStillWaitsIsDropped() throws Exception {
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        Logger logger = (Logger) LoggerFactory.getLogger(AttemptAfterHandIn.class);
        logger.addAppender(log);
        List<String> ran = new CopyOnWriteArrayList<>();
        ScheduledThreadPoolExecutor thread;
        try {
            try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
                context.getEnvironment().getPropertySources()
                        .addLast(new PropertiesPropertySource("application", declared()));
                context.register(AttemptAfterHandIn.class);
                context.refresh();
                AttemptAfterHandIn rule = context.getBean(AttemptAfterHandIn.class);
                thread = ownThread(rule);
                // As the container builds it there is no thread: it comes with the first piece of work that is left.
                assertThat(thread.getPoolSize()).isZero();
                rule.later(600_000, () -> ran.add("later"));
                assertThat(thread.getPoolSize()).isEqualTo(1);
                assertThat(thread.getQueue()).hasSize(1);
                assertThat(thread.isShutdown()).isFalse();
            }
            assertThat(thread.isShutdown()).isTrue();
            assertThat(thread.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
            assertThat(thread.getPoolSize()).isZero();
            assertThat(ran).isEmpty();
            assertThat(log.list).extracting(ILoggingEvent::getFormattedMessage)
                    .contains("ATTEMPT_LATER_STARTS_DROPPED count=1");
        } finally {
            logger.detachAppender(log);
        }
    }

    private static void put(AnnotationConfigApplicationContext context, Class<?> type) {
        context.getBeanFactory().registerSingleton(type.getName(), mock(type));
    }
}
