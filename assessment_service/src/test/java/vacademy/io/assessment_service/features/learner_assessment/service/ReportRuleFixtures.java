package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentUserRegistration;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.List;

/** People, tests and attempts for the tests of the learner report rules, and the lines those rules write. */
public final class ReportRuleFixtures {

    public static final Date LAST_WEEK = new Date(System.currentTimeMillis() - 7 * 86_400_000L);
    public static final Date NEXT_WEEK = new Date(System.currentTimeMillis() + 7 * 86_400_000L);
    /** The end time of a test that never ends. */
    public static final Date NEVER = Date.from(java.time.Instant.parse("9999-12-31T00:00:00Z"));

    private ReportRuleFixtures() {
    }

    /** A signed-in account. The root flag is set: ordinary learner accounts carry it. */
    public static CustomUserDetails user(String id, String... authorities) {
        User user = new User();
        user.setId(id);
        user.setUsername(id);
        user.setRootUser(true);
        return new CustomUserDetails(user, "inst-a", List.of()) {
            @Override
            public Collection<? extends GrantedAuthority> getAuthorities() {
                return Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList();
            }
        };
    }

    public static Assessment assessment(String id, String playMode, String resultType, Date end) {
        Assessment assessment = new Assessment();
        assessment.setId(id);
        assessment.setName("Test " + id);
        assessment.setPlayMode(playMode);
        assessment.setResultType(resultType);
        assessment.setBoundEndTime(end);
        return assessment;
    }

    public static AssessmentUserRegistration registration(String id, String userId, String instituteId,
                                                          Assessment assessment) {
        AssessmentUserRegistration registration = new AssessmentUserRegistration();
        registration.setId(id);
        registration.setUserId(userId);
        registration.setInstituteId(instituteId);
        registration.setAssessment(assessment);
        return registration;
    }

    public static StudentAttempt attempt(String id, AssessmentUserRegistration registration, String status,
                                         String releaseStatus) {
        StudentAttempt attempt = new StudentAttempt();
        attempt.setId(id);
        attempt.setRegistration(registration);
        attempt.setStatus(status);
        attempt.setReportReleaseStatus(releaseStatus);
        return attempt;
    }

    /** The lines written to the loggers of the given classes while it is open. */
    public static final class Lines implements AutoCloseable {

        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        private final List<Logger> loggers = new ArrayList<>();
        private final List<Level> levels = new ArrayList<>();

        public Lines(Class<?>... writers) {
            appender.start();
            for (Class<?> writer : writers) {
                Logger logger = (Logger) LoggerFactory.getLogger(writer);
                loggers.add(logger);
                levels.add(logger.getLevel());
                if (!logger.isInfoEnabled()) {
                    logger.setLevel(Level.INFO);
                }
                logger.addAppender(appender);
            }
        }

        public List<String> all() {
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }

        /** The lines that start with this word, in the order written. */
        public List<String> of(String firstWord) {
            return all().stream().filter(line -> line.startsWith(firstWord + " ")).toList();
        }

        public List<String> atLevel(Level level) {
            return appender.list.stream().filter(event -> event.getLevel() == level)
                    .map(ILoggingEvent::getFormattedMessage).toList();
        }

        public void clear() {
            appender.list.clear();
        }

        @Override
        public void close() {
            for (int i = 0; i < loggers.size(); i++) {
                loggers.get(i).detachAppender(appender);
                loggers.get(i).setLevel(levels.get(i));
            }
        }
    }
}
