package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AuthoringAnswerAccess;
import vacademy.io.admin_core_service.features.learner_quiz.repository.LearnerQuizAttemptRepository.CourseOwnerRow;
import vacademy.io.admin_core_service.features.learner_quiz.repository.LearnerQuizAttemptRepository.SlideMembershipRow;
import vacademy.io.admin_core_service.features.learner_quiz.repository.LearnerQuizAttemptRepository;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.admin_core_service.features.learner_study_library.util.LearnerPeopleAnswer;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Test support for the routes that read course content by id: a course that two institutes share,
 * with its chapter, batch and slide, the people who come across it, and one request to a real
 * handler under a value of security.reads.mode. Spring wires the handlers, the rule and its tests
 * as in the service. The services behind the handlers and the two lookups are mocks; what
 * auth_service says of a caller comes from the test.
 */
abstract class CourseContentReadRoutes {

    static final ObjectMapper JSON = new ObjectMapper();
    static final List<String> MODES = List.of("off", "log", "enforce");
    static final String REFUSED = "You do not have access to this record.";
    /** What a refusal is made of: the address asked for, the sentence above, the status and the time. */
    static final Set<String> REFUSAL_FIELDS = Set.of("url", "ex", "responseCode", "date");

    /** The course is linked to the first two institutes; the third has nothing of it. */
    static final String HERE = "inst-here";
    static final String ALSO = "inst-also";
    static final String ELSEWHERE = "inst-elsewhere";

    static final String CHAPTER = "chapter-1";
    static final String BATCH = "batch-1";
    static final String SLIDE = "slide-1";

    static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    static final SignedInCaller TEACHER = SignedInCaller.of("teacher-1").with(HERE, "TEACHER").selecting(HERE);
    /** A role the institute made itself. */
    static final SignedInCaller OWN_ROLE = SignedInCaller.of("staff-1").with(HERE, "CONTENT TEAM").selecting(HERE);
    /** Staff who are enrolled in a course as well. */
    static final SignedInCaller ENROLLED_COUNSELLOR =
            SignedInCaller.of("staff-2").with(HERE, "STUDENT", "COUNSELLOR").selecting(HERE);
    static final SignedInCaller ENROLLED_OWN_ROLE =
            SignedInCaller.of("staff-3").with(HERE, "STUDENT", "CONTENT TEAM").selecting(HERE);
    /** Signed up as a learner where learners make courses, and made this one. */
    static final SignedInCaller CREATOR =
            SignedInCaller.of("creator-1").with(HERE, "STUDENT", "TEACHER").selecting(HERE);
    static final SignedInCaller CREATOR_IN_THE_SECOND_INSTITUTE = CREATOR.with(ALSO, "STUDENT").selecting(ALSO);
    static final SignedInCaller ADMIN_OF_THE_SECOND_INSTITUTE =
            SignedInCaller.of("admin-2").with(ALSO, "ADMIN").selecting(ALSO);

    /** Works where the course is, with an app that selects no institute: the token says so. */
    static final SignedInCaller ADMIN_WITH_NO_INSTITUTE_SELECTED =
            SignedInCaller.of("admin-4").with(HERE, "ADMIN").selecting(null);

    /** Who writes the course: staff where it is, in either institute, and its creator. */
    static final List<SignedInCaller> AUTHORS = List.of(ADMIN, TEACHER, OWN_ROLE, ENROLLED_COUNSELLOR,
            ENROLLED_OWN_ROLE, CREATOR, CREATOR_IN_THE_SECOND_INSTITUTE, ADMIN_OF_THE_SECOND_INSTITUTE,
            ADMIN_WITH_NO_INSTITUTE_SELECTED);
    /** The authors who are staff. */
    static final List<SignedInCaller> STAFF_OF_THE_COURSE = List.of(ADMIN, TEACHER, OWN_ROLE, ENROLLED_COUNSELLOR,
            ENROLLED_OWN_ROLE, ADMIN_OF_THE_SECOND_INSTITUTE);

    static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    /** A learner of the institute, in no batch of the course. */
    static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    /** A learner with a live membership in the batch. */
    static final SignedInCaller ENROLLED = SignedInCaller.of("learner-3").with(HERE, "STUDENT").selecting(HERE);
    /** Signed up as a learner where learners make courses; this course is someone else's. */
    static final SignedInCaller LEARNER_WITH_OWN_COURSES =
            SignedInCaller.of("learner-2").with(HERE, "STUDENT", "TEACHER").selecting(HERE);
    static final SignedInCaller PARENT = SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE);
    static final SignedInCaller SHOP_STAFF =
            SignedInCaller.of("shop-1").with(HERE, "COMMERCE_POS_CASHIER").selecting(HERE);
    /** Works where the course is, with the app in another institute. */
    static final SignedInCaller ADMIN_WITH_ANOTHER_INSTITUTE_SELECTED =
            SignedInCaller.of("admin-3").with(HERE, "ADMIN").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    static final SignedInCaller STAFF_ELSEWHERE_WITH_NO_INSTITUTE_SELECTED =
            SignedInCaller.of("other-3").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(null);
    static final SignedInCaller LEARNER_WITH_NO_INSTITUTE_SELECTED =
            SignedInCaller.of("learner-4").with(HERE, "STUDENT").selecting(null);
    static final SignedInCaller STAFF_ELSEWHERE_LEARNER_HERE =
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE);

    /** Everyone else who can sign in, the learners of the batch aside. */
    static final List<SignedInCaller> NOT_AUTHORS = List.of(STAFF_ELSEWHERE, LEARNER, LEARNER_WITH_OWN_COURSES,
            PARENT, SHOP_STAFF, ADMIN_WITH_ANOTHER_INSTITUTE_SELECTED, STAFF_ELSEWHERE_WITH_NO_INSTITUTE_SELECTED,
            LEARNER_WITH_NO_INSTITUTE_SELECTED, STAFF_ELSEWHERE_LEARNER_HERE);

    static final SignedInCaller SUPER_ADMIN = SignedInCaller.of("platform-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);

    interface Check {
        void run() throws Exception;
    }

    record Answer(int status, JsonNode body) {
    }

    /**
     * A route by its name in the line, the word for what its caller lacks, a request to it, what its
     * handler answers from the service behind it, the check that this service was asked, and whether
     * the handler reads from that service before it asks who is calling.
     */
    record Route(String name, String reason, Class<?> handler, String path, Object answer, Check asked,
                 boolean readsFirst) {

        Route(String name, String reason, Class<?> handler, String path, Object answer, Check asked) {
            this(name, reason, handler, path, answer, asked, false);
        }

        /** The answer as it is written and read back, so that numbers compare as a client reads them. */
        Answer served() {
            try {
                return new Answer(200, JSON.readTree(JSON.writeValueAsString(answer)));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }

        Route at(String otherPath, Object otherAnswer, Check otherAsked) {
            return new Route(name, reason, handler, otherPath, otherAnswer, otherAsked, readsFirst);
        }

        /** The same route, for a handler that needs the record to know whether to ask who is calling. */
        Route readingFirst() {
            return new Route(name, reason, handler, path, answer, asked, true);
        }
    }

    /** The statements that find the institutes and the creator of a course. */
    final LearnerQuizAttemptRepository links = mock(LearnerQuizAttemptRepository.class);
    /** The lookup by index of the institutes a record is in. */
    final RecordInstituteResolver resolver = mock(RecordInstituteResolver.class);
    final ValidatorWithRoleLookup validator = spy(new ValidatorWithRoleLookup());

    private final Logger ruleLog = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Map<String, RuleDeployment> started = new HashMap<>();
    private Level levelBefore;

    /** The handlers under test. */
    abstract Class<?>[] handlers();

    /** The mocks behind those handlers: what they read the records with. */
    abstract Object[] behind();

    @BeforeEach
    void theCourseAndTheLog() {
        List<CourseOwnerRow> owners = List.of(owner(HERE), owner(ALSO));
        when(links.findOwnersOfChapter(CHAPTER)).thenReturn(owners);
        when(links.findOwnersOfBatch(BATCH)).thenReturn(owners);
        when(links.findOwnersOfSlide(SLIDE)).thenReturn(owners);
        when(links.findInstitutesOfSlide(SLIDE)).thenReturn(List.of(HERE, ALSO));
        when(links.findLiveMemberships(ENROLLED.userId(), SLIDE)).thenReturn(List.of(mock(SlideMembershipRow.class)));
        when(resolver.institutesOf(InstituteRecord.CHAPTER, List.of(CHAPTER)))
                .thenReturn(Map.of(CHAPTER, Set.of(HERE, ALSO)));
        when(resolver.institutesOf(InstituteRecord.BATCH, List.of(BATCH)))
                .thenReturn(Map.of(BATCH, Set.of(HERE, ALSO)));
        when(resolver.institutesOf(InstituteRecord.SLIDE, List.of(SLIDE)))
                .thenReturn(Map.of(SLIDE, Set.of(HERE, ALSO)));
        levelBefore = ruleLog.getLevel();
        ruleLog.setLevel(Level.INFO);
        logs.start();
        ruleLog.addAppender(logs);
    }

    @AfterEach
    void stop() {
        started.values().forEach(RuleDeployment::close);
        ruleLog.detachAppender(logs);
        ruleLog.setLevel(levelBefore);
    }

    /** One institute of the course, with the person who created the course. */
    static CourseOwnerRow owner(String institute) {
        CourseOwnerRow row = mock(CourseOwnerRow.class);
        when(row.getInstituteId()).thenReturn(institute);
        when(row.getCreatedByUserId()).thenReturn(CREATOR.userId());
        return row;
    }

    private RuleDeployment start(String mode) {
        List<Class<?>> classes = new ArrayList<>(List.of(ReadRule.class, AuthoringAnswerAccess.class,
                LearnerQuizAccessService.class, ReadTestsCourseContent.class, InstituteStaffCheck.class,
                AudienceRoleAccessService.class, LearnerPeopleAnswer.class));
        classes.addAll(List.of(handlers()));
        return RuleDeployment.readingIn(mode).given(links, resolver, validator).given(behind())
                .given(mock(InstituteSettingService.class), mock(CounselorPoolRepository.class))
                .start(classes.toArray(Class<?>[]::new));
    }

    /** One request to the service started with {@code mode}; null for a service with nothing set. */
    Answer answer(String mode, SignedInCaller caller, Route route) throws Exception {
        validator.knows(caller);
        RuleDeployment service = started.computeIfAbsent(String.valueOf(mode),
                key -> start(mode));
        logs.list.clear(); // the line written at startup is ReadRule's own
        clearInvocations(links, resolver, validator);
        clearInvocations(behind());
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(route.path());
        MockHttpServletResponse response = service.routes(route.handler()).perform(caller.send(request))
                .andReturn().getResponse();
        String body = response.getContentAsString();
        return new Answer(response.getStatus(), body.isEmpty() ? null : JSON.readTree(body));
    }

    List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    static String line(String word, Route route, SignedInCaller caller, String mode) {
        return word + " route=" + route.name() + " reason=" + route.reason() + " user=" + caller.userId()
                + " institute=" + (caller.selected() == null ? "-" : caller.selected()) + " mode=" + mode;
    }

    /** Every mode gives the handler's answer and writes no line; off looks nothing up. */
    void inside(SignedInCaller caller, Route route) throws Exception {
        for (String mode : MODES) {
            assertEquals(route.served(), answer(mode, caller, route), mode + " " + caller);
            route.asked().run();
            assertEquals(List.of(), lines(), mode + " " + caller);
            if ("off".equals(mode)) {
                verifyNoInteractions(links, resolver, validator);
            }
        }
    }

    /**
     * off and log give the handler's answer, off without a lookup and log with the line. enforce
     * answers 403 in plain words and nothing else, writes the line, and the handler reads nothing;
     * a handler that reads first has read once and does nothing more.
     */
    void outside(SignedInCaller caller, Route route) throws Exception {
        assertEquals(route.served(), answer("off", caller, route), "off " + caller);
        route.asked().run();
        assertEquals(List.of(), lines(), "off " + caller);
        verifyNoInteractions(links, resolver, validator);

        assertEquals(route.served(), answer("log", caller, route), "log " + caller);
        route.asked().run();
        assertEquals(List.of(line("READ_WOULD_REFUSE", route, caller, "log")), lines(), "log " + caller);

        Answer refused = answer("enforce", caller, route);
        assertEquals(403, refused.status(), "enforce " + caller);
        assertEquals(REFUSED, refused.body().get("ex").asText(), "enforce " + caller);
        Set<String> fields = new TreeSet<>();
        refused.body().fieldNames().forEachRemaining(fields::add);
        assertEquals(REFUSAL_FIELDS, fields, "enforce " + caller);
        assertEquals(List.of(line("READ_REFUSED", route, caller, "enforce")), lines(), "enforce " + caller);
        if (route.readsFirst()) {
            route.asked().run();
            verifyNoMoreInteractions(behind());
        } else {
            verifyNoInteractions(behind());
        }
    }

    /** While open, this person is on the list of platform super admins. */
    static MockedStatic<SuperAdminAuthUtil> allowlist(SignedInCaller person) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> person.userId().equals(call.getArgument(0)));
        return allowlist;
    }
}
