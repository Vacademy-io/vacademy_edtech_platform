package vacademy.io.admin_core_service.features.packages.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.config.cache.ClientCacheResponseAdvice;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.GuardianLinkCacheService;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsD;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.faculty.dto.FacultyRoleLabelRow;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.faculty.service.CourseRoleLabelService;
import vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.Answered;
import vacademy.io.admin_core_service.features.packages.dto.PackageDetailDTO;
import vacademy.io.admin_core_service.features.packages.dto.PackageDetailProjection;
import vacademy.io.admin_core_service.features.packages.repository.PackageRepository;
import vacademy.io.admin_core_service.features.packages.service.LearnerPackageService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.JSON;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.PROFILE;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.account;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.reduced;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.send;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.withheldTextOf;

/**
 * GET /learner-packages/v1/package-detail for each value of security.reads.mode: who gets each
 * instructor of a course as the account record and who as the profile the course pages show, what
 * a request looks up and which line is written. Spring wires the controller, the service and the
 * rule as in the service; the institute check is the real one, and the repositories, the accounts
 * service and the lookup of a record's institute are mocks over rows kept here.
 */
class LearnerPackageDetailReadsTest {

    private static final String ROUTE = "/admin-core-service/learner-packages/v1/package-detail";
    private static final List<String> CHECKING = List.of("log", "enforce");
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private static final String CACHED_TWO_MINUTES = "public, max-age=120";
    private static final String VARIES_BY = "Authorization, X-Institute-Id, X-Package-Session-Id, X-User-Id";

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";

    /** Three instructors: one with a name and a word for the role, one without a name, one with a blank name. */
    private static final String COURSE_HERE = "course-1";
    private static final String COURSE_OF_BOTH = "course-2";
    private static final String COURSE_WITHOUT_INSTRUCTORS = "course-3";
    /** Linked to no institute. */
    private static final String COURSE_OF_NOBODY = "course-4";
    private static final String NO_SUCH_COURSE = "course-9";

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    private static final List<SignedInCaller> STAFF_HERE = List.of(ADMIN,
            SignedInCaller.of("staff-2").with(HERE, "COUNSELLOR").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "STUDENT", "ADMIN").selecting(HERE),
            SignedInCaller.of("staff-4").with(HERE, "COURSE DESK").selecting(HERE),
            SignedInCaller.of("staff-5").with(HERE, "TEACHER").with(ELSEWHERE, "ADMIN").selecting(HERE));
    private static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    private static final SignedInCaller LEARNER_HERE = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);

    /** Signed in, and not staff of this institute as the request is made. */
    private static final List<SignedInCaller> NOT_STAFF_HERE = List.of(STAFF_ELSEWHERE, LEARNER_HERE,
            SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE),
            SignedInCaller.of("staff-5").with(HERE, "TEACHER").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            ADMIN.selecting(null),
            SignedInCaller.of("nobody-1").selecting(HERE));

    private final AuthService accounts = mock(AuthService.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final GuardianLinkCacheService guardianLinks = mock(GuardianLinkCacheService.class);
    private final ValidatorWithRoleLookup validator = spy(new ValidatorWithRoleLookup());

    /** The accounts as the accounts service hands them over, the same objects on every call. */
    private final Map<String, UserDTO> stored = new LinkedHashMap<>();
    private final Map<String, PackageDetailProjection> courses = new LinkedHashMap<>();
    private final Map<String, Set<String>> institutesOfCourse = new LinkedHashMap<>();

    private final PackageRepository storedCourses = mock(PackageRepository.class, call -> {
        if (call.getMethod().getName().equals("getPackageDetailByIdWithSessionAndFacultyStatus")) {
            return Optional.ofNullable(courses.get(call.<String>getArgument(0)));
        }
        return Answers.RETURNS_DEFAULTS.answer(call);
    });
    private final FacultySubjectPackageSessionMappingRepository teachersOfCourses =
            mock(FacultySubjectPackageSessionMappingRepository.class);

    private final Collaborators behind = Collaborators
            .of(LearnerPackageDetailController.class, LearnerPackageService.class, CourseRoleLabelService.class,
                    ReadTestsD.class)
            .without(ReadRule.class, ReadTestsD.class, LearnerPackageService.class, CourseRoleLabelService.class)
            .with(PackageRepository.class, storedCourses)
            .with(AuthService.class, accounts)
            .with(FacultySubjectPackageSessionMappingRepository.class, teachersOfCourses)
            .with(RecordInstituteResolver.class, records)
            .with(GuardianLinkCacheService.class, guardianLinks)
            .with(InstituteAccessValidator.class, validator);

    private final Logger ruleLog = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        stored.put("teacher-1", account("teacher-1", "Asha Rao"));
        stored.put("teacher-2", account("teacher-2", null));
        stored.put("teacher-3", account("teacher-3", " "));

        course(COURSE_HERE, List.of("teacher-1", "teacher-2", "teacher-3"), HERE);
        course(COURSE_OF_BOTH, List.of("teacher-1"), HERE, ELSEWHERE);
        course(COURSE_WITHOUT_INSTRUCTORS, null, HERE);
        course(COURSE_OF_NOBODY, List.of("teacher-1"));

        when(accounts.getUsersFromAuthServiceByUserIds(anyList())).thenAnswer(call ->
                call.<List<String>>getArgument(0).stream().map(stored::get).filter(Objects::nonNull).toList());
        List<FacultyRoleLabelRow> words = List.of(word(COURSE_HERE, "teacher-1", "Acharya"));
        when(teachersOfCourses.findRoleLabelsByPackageIds(anyCollection())).thenReturn(words);
        when(records.institutesOf(eq(InstituteRecord.COURSE), any())).thenAnswer(call -> {
            Map<String, Set<String>> found = new LinkedHashMap<>();
            for (String id : call.<Collection<String>>getArgument(1)) {
                if (institutesOfCourse.containsKey(id)) {
                    found.put(id, new LinkedHashSet<>(institutesOfCourse.get(id)));
                }
            }
            return found;
        });

        levelBefore = ruleLog.getLevel();
        ruleLog.setLevel(Level.INFO);
        logs.start();
        ruleLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ruleLog.detachAppender(logs);
        ruleLog.setLevel(levelBefore);
    }

    private void course(String id, List<String> teacherIds, String... institutes) {
        PackageDetailProjection row = mock(PackageDetailProjection.class);
        when(row.getId()).thenReturn(id);
        when(row.getPackageName()).thenReturn("Name of " + id);
        when(row.getThumbnailFileId()).thenReturn("thumbnail-of-" + id);
        when(row.getIsCoursePublishedToCatalaouge()).thenReturn(true);
        when(row.getAboutTheCourseHtml()).thenReturn("<p>About " + id + "</p>");
        when(row.getCourseDepth()).thenReturn(5);
        when(row.getRating()).thenReturn(4.5);
        when(row.getPackageSessionId()).thenReturn("batch-of-" + id);
        when(row.getLevelId()).thenReturn("level-1");
        when(row.getLevelName()).thenReturn("Beginner");
        when(row.getFacultyUserIds()).thenReturn(teacherIds);
        when(row.getLevelIds()).thenReturn(List.of("level-1"));
        when(row.getPackageType()).thenReturn("COURSE");
        when(row.getEnrolledStudentCount()).thenReturn(40L);
        courses.put(id, row);
        institutesOfCourse.put(id, new LinkedHashSet<>(List.of(institutes)));
    }

    private static FacultyRoleLabelRow word(String courseId, String teacherId, String word) {
        return new FacultyRoleLabelRow() {
            @Override
            public String getPackageId() {
                return courseId;
            }

            @Override
            public String getUserId() {
                return teacherId;
            }

            @Override
            public String getRoleLabel() {
                return word;
            }
        };
    }

    // ── requests, answers and what they leave behind ───────────────────────────────────────

    private RuleDeployment service(String mode) {
        return behind.giveTo(RuleDeployment.readingIn(mode))
                .start(ReadRule.class, ReadTestsD.class, CourseRoleLabelService.class, LearnerPackageService.class,
                        LearnerPackageDetailController.class);
    }

    /**
     * One request to a service started with {@code mode}, answered with the service's JSON, its
     * cache headers and its answers for errors; what it asked of the mocks stays to be checked.
     */
    private Answered answer(String mode, SignedInCaller caller, String courseId) throws Exception {
        if (caller != null) {
            validator.knows(caller);
        }
        try (RuleDeployment service = service(mode)) {
            MockMvc routes = routes(service);
            logs.list.clear(); // the line written at startup has its own test
            clearInvocations(behind.mocks());
            clearInvocations(validator, records, guardianLinks, accounts, storedCourses, teachersOfCourses);
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(ROUTE).param("packageId", courseId);
            return send(routes, caller == null ? request : caller.send(request));
        }
    }

    /** The routes of the started controller, with the service's JSON, its cache headers and its answers for errors. */
    private static MockMvc routes(RuleDeployment service) {
        return MockMvcBuilders.standaloneSetup(service.bean(LearnerPackageDetailController.class))
                .setControllerAdvice(new ClientCacheResponseAdvice(), new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(JSON))
                .build();
    }

    /** The course as the service builds it, every instructor as the account record: the route's answer with the switch off. */
    private String built(String courseId) throws Exception {
        LearnerPackageService service = new LearnerPackageService();
        ReflectionTestUtils.setField(service, "packageRepository", storedCourses);
        ReflectionTestUtils.setField(service, "authService", accounts);
        ReflectionTestUtils.setField(service, "courseRoleLabelService", new CourseRoleLabelService(teachersOfCourses));
        return JSON.writeValueAsString(service.getPackageDetailById(courseId));
    }

    /** {@code built} with each instructor as the profile: the six keys of the profile as stored, every other key unset. */
    private static JsonNode withProfiles(String built) throws Exception {
        ObjectNode expected = (ObjectNode) JSON.readTree(built);
        ArrayNode profiles = JSON.createArrayNode();
        for (JsonNode person : expected.get("instructors")) {
            JsonNode name = person.get("full_name");
            profiles.add(reduced(person, PROFILE, name.isNull() ? null : name.asText()));
        }
        expected.set("instructors", profiles);
        return expected;
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String word, SignedInCaller caller, String mode) {
        return word + " route=learnerPackages.packageDetail reason=not_staff user=" + (caller == null ? "-" : caller.userId())
                + " institute=" + (caller == null || caller.selected() == null ? "-" : caller.selected())
                + " mode=" + mode;
    }

    /** Every instructor as the account record, with the cache headers of the route. */
    private void assertAccountRecords(String courseId, Answered answer) throws Exception {
        assertEquals(200, answer.status(), answer.body());
        assertEquals(built(courseId), answer.body());
        assertEquals(CACHED_TWO_MINUTES, answer.header("Cache-Control"));
        assertEquals(VARIES_BY, answer.header("Vary"));
    }

    /** The same course with each instructor as the profile, and nothing else of an account in the answer. */
    private void assertProfilesOnly(String courseId, Answered answer) throws Exception {
        String built = built(courseId);
        assertEquals(200, answer.status(), answer.body());
        assertEquals(withProfiles(built), answer.json());
        assertEquals(CACHED_TWO_MINUTES, answer.header("Cache-Control"));
        assertEquals(VARIES_BY, answer.header("Vary"));
        for (JsonNode person : JSON.readTree(built).get("instructors")) {
            for (String withheld : withheldTextOf(person.get("id").asText())) {
                assertTrue(built.contains(withheld), withheld + " is in the account record");
                assertFalse(answer.body().contains(withheld), withheld + " in " + answer.body());
            }
        }
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── who gets what ──────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the account record of an instructor carries login name, e-mail, phone and address; the profile carries six keys of it")
    void whatTheTwoAnswersHold() throws Exception {
        JsonNode wholeOnes = answer("enforce", ADMIN, COURSE_HERE).json().get("instructors");
        JsonNode profiles = answer("enforce", LEARNER_HERE, COURSE_HERE).json().get("instructors");
        assertEquals(3, wholeOnes.size());
        assertEquals(3, profiles.size());

        JsonNode whole = wholeOnes.get(0);
        assertEquals("teacher-1.login", whole.get("username").asText());
        assertEquals("teacher-1@example.com", whole.get("email").asText());
        assertEquals("12 Lake Road, flat of teacher-1", whole.get("address_line").asText());
        assertFalse(whole.get("mobile_number").isNull());
        assertEquals("Acharya", whole.get("role_label").asText());

        JsonNode profile = profiles.get(0);
        assertEquals("teacher-1", profile.get("id").asText());
        assertEquals("Asha Rao", profile.get("full_name").asText());
        assertEquals("picture-of-teacher-1", profile.get("profile_pic_file_id").asText());
        assertEquals("subtitle of teacher-1", profile.get("author_subtitle").asText());
        assertEquals("<p>about teacher-1</p>", profile.get("author_description").asText());
        assertEquals("Acharya", profile.get("role_label").asText());
        for (String unset : List.of("username", "email", "address_line", "mobile_number", "city", "pin_code",
                "date_of_birth", "gender", "roles", "last_login_time", "linked_parent_id")) {
            assertFalse(whole.get(unset).isNull(), unset + " of the account record");
            assertTrue(profile.get(unset).isNull(), unset + " of the profile");
        }
        // A name that is missing or blank stays as stored, in the same place of the list.
        assertEquals("teacher-2", profiles.get(1).get("id").asText());
        assertTrue(profiles.get(1).get("full_name").isNull());
        assertEquals("teacher-3", profiles.get(2).get("id").asText());
        assertEquals(" ", profiles.get(2).get("full_name").asText());
    }

    @Test
    @DisplayName("staff of an institute the course belongs to get the account records in every mode; one lookup, no line")
    void staffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            Answered off = answer("off", staff, COURSE_HERE);
            assertAccountRecords(COURSE_HERE, off);
            assertEquals(List.of(), lines(), "off " + staff);
            verifyNoInteractions(validator, records, guardianLinks);

            for (String mode : CHECKING) {
                assertEquals(off, answer(mode, staff, COURSE_HERE), mode + " " + staff);
                assertEquals(List.of(), lines(), mode + " " + staff);
                verify(records).institutesOf(InstituteRecord.COURSE, List.of(COURSE_HERE));
                verifyNoMoreInteractions(records);
                verifyNoInteractions(guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("anyone else gets the account records as before in off and log, with one line in log, and the profiles in enforce")
    void anyoneElse() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            Answered off = answer("off", caller, COURSE_HERE);
            assertAccountRecords(COURSE_HERE, off);
            assertEquals(List.of(), lines(), "off " + caller);
            verifyNoInteractions(validator, records, guardianLinks);

            assertEquals(off, answer("log", caller, COURSE_HERE), "log " + caller);
            assertEquals(List.of(line("READ_WOULD_REFUSE", caller, "log")), lines());

            Answered enforce = answer("enforce", caller, COURSE_HERE);
            assertProfilesOnly(COURSE_HERE, enforce);
            assertEquals(off.headers(), enforce.headers(), "enforce " + caller);
            assertEquals(List.of(line("READ_REFUSED", caller, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("a request without a signed-in caller on it is handled like any other caller who is not staff")
    void noCallerOnTheRequest() throws Exception {
        Answered off = answer("off", null, COURSE_HERE);
        assertAccountRecords(COURSE_HERE, off);
        assertEquals(off, answer("log", null, COURSE_HERE));
        assertEquals(List.of(line("READ_WOULD_REFUSE", null, "log")), lines());
        assertProfilesOnly(COURSE_HERE, answer("enforce", null, COURSE_HERE));
        assertEquals(List.of(line("READ_REFUSED", null, "enforce")), lines());
    }

    @Test
    @DisplayName("only staff where the request is made are looked up; a learner, a parent and a caller without a role cost no lookup")
    void lookupsOfThoseWhoAreNotStaff() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            boolean staffWhereAsked = ELSEWHERE.equals(caller.selected());
            for (String mode : CHECKING) {
                answer(mode, caller, COURSE_HERE);
                if (staffWhereAsked) {
                    verify(records).institutesOf(InstituteRecord.COURSE, List.of(COURSE_HERE));
                    verifyNoMoreInteractions(records);
                } else {
                    verifyNoInteractions(records);
                }
            }
        }
    }

    @Test
    @DisplayName("a course of two institutes: staff of either get the account records, a learner of either the profiles")
    void aCourseOfTwoInstitutes() throws Exception {
        for (SignedInCaller staff : List.of(ADMIN, STAFF_ELSEWHERE)) {
            for (String mode : MODES) {
                assertAccountRecords(COURSE_OF_BOTH, answer(mode, staff, COURSE_OF_BOTH));
                assertEquals(List.of(), lines(), mode + " " + staff);
            }
        }
        for (SignedInCaller learner : List.of(LEARNER_HERE,
                SignedInCaller.of("learner-2").with(ELSEWHERE, "STUDENT").selecting(ELSEWHERE))) {
            assertProfilesOnly(COURSE_OF_BOTH, answer("enforce", learner, COURSE_OF_BOTH));
            assertEquals(List.of(line("READ_REFUSED", learner, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("a course without instructors has nothing to hold back: the rule is not asked, for anyone, in any mode")
    void aCourseWithoutInstructors() throws Exception {
        String built = built(COURSE_WITHOUT_INSTRUCTORS);
        assertEquals(0, JSON.readTree(built).get("instructors").size());
        for (SignedInCaller caller : List.of(ADMIN, LEARNER_HERE, STAFF_ELSEWHERE)) {
            for (String mode : MODES) {
                Answered answer = answer(mode, caller, COURSE_WITHOUT_INSTRUCTORS);
                assertEquals(200, answer.status(), answer.body());
                assertEquals(built, answer.body(), mode + " " + caller);
                assertEquals(List.of(), lines(), mode + " " + caller);
                verifyNoInteractions(validator, records, guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("a course linked to no institute has no staff: in enforce everyone gets the profiles")
    void aCourseOfNoInstitute() throws Exception {
        for (SignedInCaller staff : List.of(ADMIN, STAFF_ELSEWHERE)) {
            Answered off = answer("off", staff, COURSE_OF_NOBODY);
            assertAccountRecords(COURSE_OF_NOBODY, off);
            assertEquals(off, answer("log", staff, COURSE_OF_NOBODY), "log " + staff);
            assertEquals(List.of(line("READ_WOULD_REFUSE", staff, "log")), lines());
            assertProfilesOnly(COURSE_OF_NOBODY, answer("enforce", staff, COURSE_OF_NOBODY));
            assertEquals(List.of(line("READ_REFUSED", staff, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("an id no course has is answered as before to everyone, without the rule being asked")
    void noSuchCourse() throws Exception {
        for (SignedInCaller caller : List.of(ADMIN, LEARNER_HERE, STAFF_ELSEWHERE)) {
            for (String mode : MODES) {
                Answered none = answer(mode, caller, NO_SUCH_COURSE);
                assertEquals(510, none.status(), none.body());
                assertEquals("Package not found", none.json().get("ex").asText());
                assertEquals(List.of(), lines());
                verifyNoInteractions(validator, records, guardianLinks, accounts);
            }
        }
    }

    @Test
    @DisplayName("when the institute cannot be looked up, the account records are answered and the failed check is written")
    void lookupFails() throws Exception {
        Answered off = answer("off", ADMIN, COURSE_HERE);
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection to " + COURSE_HERE));
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, ADMIN, COURSE_HERE), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=learnerPackages.packageDetail reason=not_staff user=staff-1"
                    + " institute=" + HERE + " error=IllegalStateException mode=" + mode), lines());
        }
    }

    @Test
    @DisplayName("a platform super admin gets the account records in every mode, also for a course of no institute, with no line and nothing looked up")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(platform.userId())) {
            for (String mode : MODES) {
                for (String courseId : List.of(COURSE_HERE, COURSE_OF_NOBODY)) {
                    assertAccountRecords(courseId, answer(mode, platform, courseId));
                    assertEquals(List.of(), lines(), mode);
                    verifyNoInteractions(records, guardianLinks);
                }
            }
            // The list does not make another caller pass.
            assertProfilesOnly(COURSE_HERE, answer("enforce", LEARNER_HERE, COURSE_HERE));
        }
    }

    @Test
    @DisplayName("the profiles are copies: the accounts the service was handed stay whole, and the next member of staff gets them")
    void theAccountsStayWhole() throws Exception {
        assertProfilesOnly(COURSE_HERE, answer("enforce", LEARNER_HERE, COURSE_HERE));
        assertEquals("teacher-1@example.com", stored.get("teacher-1").getEmail());
        assertEquals("teacher-1.login", stored.get("teacher-1").getUsername());
        assertAccountRecords(COURSE_HERE, answer("enforce", ADMIN, COURSE_HERE));
    }

    @Test
    @DisplayName("an empty place in the list of instructors stays empty: the profiles keep the length and the order of the list")
    void anEmptyPlaceStaysEmpty() throws Exception {
        LearnerPackageService handsOver = mock(LearnerPackageService.class);
        when(handsOver.getPackageDetailById(COURSE_HERE)).thenAnswer(call -> {
            PackageDetailDTO course = new PackageDetailDTO();
            course.setId(COURSE_HERE);
            course.setInstructors(Arrays.asList(stored.get("teacher-1"), null, stored.get("teacher-2")));
            return course;
        });
        Collaborators behindTheHandler = Collaborators.of(LearnerPackageDetailController.class, ReadTestsD.class)
                .without(ReadRule.class, ReadTestsD.class)
                .with(LearnerPackageService.class, handsOver)
                .with(RecordInstituteResolver.class, records)
                .with(GuardianLinkCacheService.class, guardianLinks)
                .with(InstituteAccessValidator.class, validator);
        validator.knows(ADMIN);
        validator.knows(LEARNER_HERE);

        try (RuleDeployment service = behindTheHandler.giveTo(RuleDeployment.readingIn("enforce"))
                .start(ReadRule.class, ReadTestsD.class, LearnerPackageDetailController.class)) {
            MockMvc routes = routes(service);
            JsonNode forStaff = send(routes, ADMIN.send(MockMvcRequestBuilders.get(ROUTE).param("packageId", COURSE_HERE)))
                    .json().get("instructors");
            JsonNode forLearner = send(routes, LEARNER_HERE.send(MockMvcRequestBuilders.get(ROUTE).param("packageId", COURSE_HERE)))
                    .json().get("instructors");

            assertEquals(3, forStaff.size());
            assertEquals("teacher-1@example.com", forStaff.get(0).get("email").asText());
            assertTrue(forStaff.get(1).isNull());
            assertEquals("teacher-2@example.com", forStaff.get(2).get("email").asText());

            assertEquals(3, forLearner.size());
            assertEquals("teacher-1", forLearner.get(0).get("id").asText());
            assertTrue(forLearner.get(0).get("email").isNull());
            assertTrue(forLearner.get(1).isNull());
            assertEquals("teacher-2", forLearner.get(2).get("id").asText());
            assertTrue(forLearner.get(2).get("email").isNull());
        }
    }

    @Test
    @DisplayName("whose course it is decides: once it belongs to the other institute, that institute's staff get the account records and this one's the profiles")
    void theInstituteOfTheCourseDecides() throws Exception {
        institutesOfCourse.put(COURSE_HERE, Set.of(ELSEWHERE));
        assertAccountRecords(COURSE_HERE, answer("enforce", STAFF_ELSEWHERE, COURSE_HERE));
        assertEquals(List.of(), lines());
        assertProfilesOnly(COURSE_HERE, answer("enforce", ADMIN, COURSE_HERE));
        assertEquals(List.of(line("READ_REFUSED", ADMIN, "enforce")), lines());
    }
}
