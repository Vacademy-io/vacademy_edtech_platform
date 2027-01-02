package vacademy.io.admin_core_service.features.learner_study_library.util;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.admin_core_service.core.security.GuardianLinkCacheService;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsCourseContent;
import vacademy.io.admin_core_service.core.security.ReadTestsD;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.common.controller.RatingController;
import vacademy.io.admin_core_service.features.common.dto.RatingDetailDTO;
import vacademy.io.admin_core_service.features.common.service.RatingChangeRule;
import vacademy.io.admin_core_service.features.common.service.RatingService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.course.dto.CourseDTOWithDetails;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.mentorship.controller.MyMentorshipController;
import vacademy.io.admin_core_service.features.mentorship.dto.MentorDTO;
import vacademy.io.admin_core_service.features.mentorship.service.MentorAssignmentService;
import vacademy.io.admin_core_service.features.mentorship.service.MentorDiscoveryService;
import vacademy.io.admin_core_service.features.mentorship.service.MentorFeedbackService;
import vacademy.io.admin_core_service.features.mentorship.service.MentorService;
import vacademy.io.admin_core_service.features.mentorship.service.MentorSessionService;
import vacademy.io.admin_core_service.features.packages.controller.LearnerPackageDetailController;
import vacademy.io.admin_core_service.features.packages.controller.PackageController;
import vacademy.io.admin_core_service.features.packages.dto.PackageDetailDTO;
import vacademy.io.admin_core_service.features.packages.service.LearnerPackageService;
import vacademy.io.admin_core_service.features.packages.service.PackageAutocompleteService;
import vacademy.io.admin_core_service.features.packages.service.PackageInitService;
import vacademy.io.admin_core_service.features.packages.service.PackageService;
import vacademy.io.admin_core_service.features.study_library.controller.StudyLibraryController;
import vacademy.io.admin_core_service.features.study_library.dto.LevelDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.dto.SessionDTOWithDetails;
import vacademy.io.admin_core_service.features.study_library.service.StudyLibraryService;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope;
import vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService;
import vacademy.io.common.institute.entity.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.account;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.emailOf;
import static vacademy.io.admin_core_service.features.learner_study_library.util.OpenPeopleDeployment.loginOf;

/**
 * The routes that answer a signed-in person with teachers, mentors and writers of ratings, for each value of
 * LEARNER_PEOPLE_ANSWER: who gets the account record and who the copy. The controllers and the rules are the
 * service's own, wired by Spring with its settings file; the services behind them are mocks.
 */
class LearnerPeopleRoutesTest {

    private static final String BASE = "/admin-core-service";
    private static final String PERSON = "teacher-1";
    /** The e-mail address, the phone number and the user name of that person, as the copy never carries them. */
    private static final List<String> WITHHELD = List.of(emailOf(PERSON), "919800", loginOf(PERSON));

    private static final Class<?>[] CONTROLLERS = {StudyLibraryController.class, PackageController.class,
            LearnerPackageDetailController.class, MyMentorshipController.class, RatingController.class};

    /** Staff of institute a, however their app is set. */
    private static final List<SignedInCaller> STAFF = List.of(
            SignedInCaller.of("admin").with("a", "ADMIN").selecting("a"),
            SignedInCaller.of("teacher").with("a", "TEACHER").selecting("a"),
            SignedInCaller.of("own-role").with("a", "STUDENT", "CONTENT TEAM").selecting("a"),
            SignedInCaller.of("author").with("a", "STUDENT", "TEACHER").selecting("a"),
            SignedInCaller.of("admin").with("a", "ADMIN").with("b", "STUDENT").selecting("b"),
            SignedInCaller.of("admin").with("a", "ADMIN").selecting(null));
    /** Surely nobody of the staff. */
    private static final List<SignedInCaller> OTHERS = List.of(
            SignedInCaller.of("learner").with("a", "STUDENT").selecting("a"),
            SignedInCaller.of("learner").with("a", "STUDENT").selecting(null),
            SignedInCaller.of("parent").with("a", "PARENT", "STUDENT").selecting("a"),
            SignedInCaller.of("both").with("a", "STUDENT").with("b", "ADMIN").selecting("a"),
            SignedInCaller.of("shop").with("a", "COMMERCE_POS_CASHIER").selecting("a"));

    private final StudyLibraryService library = mock(StudyLibraryService.class);
    private final PackageService packages = mock(PackageService.class);
    private final LearnerPackageService learnerPackages = mock(LearnerPackageService.class);
    private final MentorAssignmentService mentors = mock(MentorAssignmentService.class);
    private final RatingService ratings = mock(RatingService.class);
    private final TeacherScopeService scopes = mock(TeacherScopeService.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final Map<String, RuleDeployment> started = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(scopes.scopeFor(any(), any())).thenReturn(TeacherScope.OFF);
        when(scopes.scopeForClientInstitute(any())).thenReturn(TeacherScope.OFF);
        when(records.institutesOf(any(), anyCollection())).thenAnswer(call -> {
            Map<String, Set<String>> found = new HashMap<>();
            call.<java.util.Collection<String>>getArgument(1).forEach(id -> found.put(id, Set.of("a")));
            return found;
        });
        when(library.getStudyLibraryInitDetails("a")).thenAnswer(call -> course());
        when(library.getCourseInitDetails(any(), any(), any())).thenAnswer(call -> course());
        when(packages.getcourseCatalogDetail(any(), any(), anyInt(), anyInt())).thenAnswer(call -> page(taught()));
        when(packages.getPackageDetailById("course-1")).thenAnswer(call -> taught());
        when(learnerPackages.getLearnerPackageDetail(any(), any(), any(), anyInt(), anyInt()))
                .thenAnswer(call -> page(taught()));
        when(learnerPackages.getPackageDetailById("course-1")).thenAnswer(call -> taught());
        when(mentors.mentorsForStudent(any(), any())).thenAnswer(call -> List.of(MentorDTO.builder().id("m-1")
                .displayName("Meera").email(emailOf(PERSON)).mobileNumber("919800000001").build()));
        when(ratings.getRatingsForPackage(any(), anyInt(), anyInt())).thenAnswer(call -> page(rated()));
        when(ratings.getRatingsForSource(any(), anyInt(), anyInt(), any())).thenAnswer(call -> page(rated()));
        when(ratings.getRatingsForSourceExcludingDeleted(any(), anyInt(), anyInt(), any()))
                .thenAnswer(call -> page(rated()));
    }

    @AfterEach
    void stop() {
        started.values().forEach(RuleDeployment::close);
    }

    private static <T> Page<T> page(T only) {
        return new PageImpl<>(List.of(only), PageRequest.of(0, 10), 1);
    }

    private static List<CourseDTOWithDetails> course() {
        LevelDTOWithDetails level = new LevelDTOWithDetails(new Level(), List.of(), List.of(account(PERSON, "Meera Nair")));
        return new ArrayList<>(List.of(new CourseDTOWithDetails(null, new ArrayList<>(List.of(new SessionDTOWithDetails(null, new ArrayList<>(List.of(level))))))));
    }

    private static PackageDetailDTO taught() {
        PackageDetailDTO course = new PackageDetailDTO();
        course.setId("course-1");
        course.setPackageName("Algebra");
        course.setInstructors(List.of(account(PERSON, "Meera Nair")));
        return course;
    }

    private static RatingDetailDTO rated() {
        RatingDetailDTO rating = new RatingDetailDTO();
        rating.setId("rating-1");
        rating.setUser(account(PERSON, "Meera Nair"));
        return rating;
    }

    private MockHttpServletResponse ask(String value, SignedInCaller caller, Class<?> controller, MockHttpServletRequestBuilder request) throws Exception {
        validator.knows(caller);
        RuleDeployment service = started.computeIfAbsent(value, key -> RuleDeployment
                .with(Map.of("LEARNER_PEOPLE_ANSWER", key, "SECURITY_READS_MODE", "enforce", "SECURITY_RATING_CHANGES_MODE", "enforce"))
                .given(library, packages, learnerPackages, mentors, ratings, scopes, records, validator,
                        mock(ReadTestsCourseContent.class), mock(PackageInitService.class), mock(PackageAutocompleteService.class),
                        mock(MentorService.class), mock(MentorDiscoveryService.class), mock(MentorFeedbackService.class),
                        mock(MentorSessionService.class), mock(GuardianLinkCacheService.class), mock(InstituteSettingService.class),
                        mock(CounselorPoolRepository.class))
                .start(joined(ReadRule.class, ReadTestsD.class, InstituteStaffCheck.class, AudienceRoleAccessService.class,
                        LearnerPeopleAnswer.class, RatingChangeRule.class)));
        return service.routes(controller).perform(caller.send(request)).andReturn().getResponse();
    }

    private static Class<?>[] joined(Class<?>... rules) {
        List<Class<?>> all = new ArrayList<>(List.of(rules));
        all.addAll(List.of(CONTROLLERS));
        return all.toArray(Class<?>[]::new);
    }

    private static MockHttpServletRequestBuilder get(String path) {
        return MockMvcRequestBuilders.get(BASE + path);
    }

    private static MockHttpServletRequestBuilder post(String path, String body) {
        return MockMvcRequestBuilders.post(BASE + path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private void full(String value, SignedInCaller caller, Class<?> controller, MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse answer = ask(value, caller, controller, request);
        assertEquals(200, answer.getStatus(), caller.toString());
        assertTrue(answer.getContentAsString().contains(emailOf(PERSON)), value + " " + caller + " " + answer.getContentAsString());
    }

    private void shortened(SignedInCaller caller, Class<?> controller, MockHttpServletRequestBuilder request) throws Exception {
        MockHttpServletResponse answer = ask("minimal", caller, controller, request);
        assertEquals(200, answer.getStatus(), caller.toString());
        String body = answer.getContentAsString();
        assertTrue(body.contains("Meera"), caller + " " + body);
        WITHHELD.forEach(text -> assertFalse(body.contains(text), caller + " " + text + " " + body));
    }

    @Test
    @DisplayName("course pages: staff keep the account record, whichever institute their app selects; a learner gets the profile")
    void coursePages() throws Exception {
        for (String path : List.of("/v1/study-library/init?instituteId=a", "/v1/study-library/course-init?courseId=course-1&instituteId=a")) {
            for (SignedInCaller caller : STAFF) {
                full("minimal", caller, StudyLibraryController.class, get(path));
            }
            for (SignedInCaller caller : OTHERS) {
                shortened(caller, StudyLibraryController.class, get(path));
                full("full", caller, StudyLibraryController.class, get(path));
            }
        }
    }

    @Test
    @DisplayName("the dashboard's course list and one course: the same people keep the account record")
    void dashboardLists() throws Exception {
        for (SignedInCaller caller : STAFF) {
            full("minimal", caller, PackageController.class, post("/packages/v1/search?instituteId=a", "{}"));
        }
        // One course names no institute: the selected one decides.
        for (SignedInCaller caller : STAFF.subList(0, 4)) {
            full("minimal", caller, PackageController.class, get("/packages/v1/package-detail?packageId=course-1"));
        }
        for (SignedInCaller caller : OTHERS) {
            shortened(caller, PackageController.class, post("/packages/v1/search?instituteId=a", "{}"));
            shortened(caller, PackageController.class, get("/packages/v1/package-detail?packageId=course-1"));
            full("full", caller, PackageController.class, post("/packages/v1/search?instituteId=a", "{}"));
            full("full", caller, PackageController.class, get("/packages/v1/package-detail?packageId=course-1"));
        }
    }

    @Test
    @DisplayName("the learner app's own lists: everybody gets the short form")
    void learnerLists() throws Exception {
        List<SignedInCaller> everybody = new ArrayList<>(OTHERS);
        everybody.add(STAFF.get(0));
        for (SignedInCaller caller : everybody) {
            shortened(caller, LearnerPackageDetailController.class, post("/learner-packages/v1/search?instituteId=a", "{}"));
            full("full", caller, LearnerPackageDetailController.class, post("/learner-packages/v1/search?instituteId=a", "{}"));
        }
        SignedInCaller learner = OTHERS.get(0);
        shortened(learner, MyMentorshipController.class, get("/mentorship/v1/my-mentors?instituteId=a"));
        full("full", learner, MyMentorshipController.class, get("/mentorship/v1/my-mentors?instituteId=a"));
    }

    @Test
    @DisplayName("ratings: id, name and picture on the lists anybody may read; the list for approval is for staff of the course")
    void ratings() throws Exception {
        String source = "{\"source_id\":\"batch-1\",\"source_type\":\"PACKAGE_SESSION\"}";
        for (String path : List.of("/rating/get-package-ratings", "/rating/get-source-ratings")) {
            shortened(OTHERS.get(0), RatingController.class, post(path, source));
            full("full", OTHERS.get(0), RatingController.class, post(path, source));
        }
        String forApproval = "/rating/get-source-ratings-admin";
        for (SignedInCaller caller : List.of(STAFF.get(0), STAFF.get(1), STAFF.get(2), STAFF.get(4), STAFF.get(5))) {
            full("minimal", caller, RatingController.class, post(forApproval, source));
        }
        List<SignedInCaller> refused = new ArrayList<>(OTHERS);
        refused.add(SignedInCaller.of("other").with("b", "ADMIN").selecting("b"));
        for (SignedInCaller caller : refused) {
            assertEquals(403, ask("minimal", caller, RatingController.class, post(forApproval, source)).getStatus(), caller.toString());
        }
    }
}
