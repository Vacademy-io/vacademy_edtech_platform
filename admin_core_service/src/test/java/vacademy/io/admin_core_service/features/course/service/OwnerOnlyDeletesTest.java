package vacademy.io.admin_core_service.features.course.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.commerce.common.CommerceLegacyGuard;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionLearnerInvitationToPaymentOptionRepository;
import vacademy.io.admin_core_service.features.learner_invitation.services.LearnerInvitationService;
import vacademy.io.admin_core_service.features.packages.repository.PackageRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.PackageEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Deleting courses and payment options by id: staff of the institute the records belong to. */
class OwnerOnlyDeletesTest {

    private final PackageRepository courses = mock(PackageRepository.class);
    private final PaymentOptionRepository options = mock(PaymentOptionRepository.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final InstituteStaffCheck staff = mock(InstituteStaffCheck.class);
    private final PaymentOptionService optionService = new PaymentOptionService();
    private CourseService courseService;
    private final List<PackageEntity> courseRows = new ArrayList<>();
    private final List<PaymentOption> optionRows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // Built without its constructor: these are the parts a delete reaches.
        courseService = mock(CourseService.class, Mockito.CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(courseService, "packageRepository", courses);
        ReflectionTestUtils.setField(courseService, "packageSessionRepository", mock(PackageSessionRepository.class));
        ReflectionTestUtils.setField(courseService, "learnerInvitationService", mock(LearnerInvitationService.class));
        ReflectionTestUtils.setField(courseService, "packageSessionLearnerInvitationToPaymentOptionRepository",
                mock(PackageSessionLearnerInvitationToPaymentOptionRepository.class));
        ReflectionTestUtils.setField(courseService, "commerceLegacyGuard", mock(CommerceLegacyGuard.class));
        ReflectionTestUtils.setField(courseService, "recordInstituteResolver", records);
        ReflectionTestUtils.setField(courseService, "instituteStaffCheck", staff);
        ReflectionTestUtils.setField(optionService, "paymentOptionRepository", options);
        ReflectionTestUtils.setField(optionService, "commerceLegacyGuard", mock(CommerceLegacyGuard.class));
        ReflectionTestUtils.setField(optionService, "recordInstituteResolver", records);
        ReflectionTestUtils.setField(optionService, "instituteStaffCheck", staff);

        when(records.institutesOf(any(), anyCollection())).thenReturn(
                Map.of("of-a", Set.of("a"), "of-a-too", Set.of("a"), "of-b", Set.of("b"), "of-nobody", Set.of()));
        when(courses.findAllById(anyIterable())).thenAnswer(call -> {
            for (String id : call.<Iterable<String>>getArgument(0)) {
                PackageEntity course = new PackageEntity();
                course.setId(id);
                course.setStatus("ACTIVE");
                courseRows.add(course);
            }
            return courseRows;
        });
        when(options.findAllById(anyIterable())).thenAnswer(call -> {
            for (String id : call.<Iterable<String>>getArgument(0)) {
                PaymentOption option = new PaymentOption();
                option.setId(id);
                option.setStatus("ACTIVE");
                optionRows.add(option);
            }
            return optionRows;
        });
    }

    private static CustomUserDetails user(String... roles) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn("caller");
        Mockito.doReturn(java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()).when(user).getAuthorities();
        return user;
    }

    private void refused(List<String> ids, String institute, CustomUserDetails user) {
        assertThrows(ForbiddenException.class, () -> courseService.deleteCourses(ids, institute, user));
        assertThrows(ForbiddenException.class, () -> optionService.deletePaymentOption(ids, institute, user));
        verify(courses, never()).saveAll(anyIterable());
        verify(options, never()).saveAll(anyIterable());
    }

    @Test
    void staffDeleteTheRecordsOfTheirInstitute() {
        for (String role : List.of("ADMIN", "TEACHER", "Branch Manager")) {
            assertEquals("Course deleted successfully",
                    courseService.deleteCourses(List.of("of-a", " of-a-too ", "of-a"), "a", user("STUDENT", role)));
            assertEquals("success", optionService.deletePaymentOption(List.of("of-a", "of-a-too"), " a ", user(role)));
        }
        assertEquals(Set.of("DELETED"), Set.copyOf(courseRows.stream().map(PackageEntity::getStatus).toList()));
        assertEquals(Set.of("of-a", "of-a-too"), Set.copyOf(courseRows.stream().map(PackageEntity::getId).toList()));
        assertEquals(Set.of("DELETED"), Set.copyOf(optionRows.stream().map(PaymentOption::getStatus).toList()));
        verify(records, Mockito.times(3)).institutesOf(eq(InstituteRecord.COURSE_OWNER), eq(List.of("of-a", "of-a-too")));
        verify(records, Mockito.times(3)).institutesOf(eq(InstituteRecord.PAYMENT_OPTION), eq(List.of("of-a", "of-a-too")));
    }

    @Test
    void oneRecordOfAnotherInstituteStopsTheWholeRequest() {
        refused(List.of("of-b"), "a", user("ADMIN"));
        refused(List.of("of-a", "of-b"), "a", user("ADMIN"));
        refused(List.of("of-a"), "b", user("ADMIN"));
    }

    @Test
    void someoneWhoWorksInBothInstitutesDeletesFromEither() {
        CustomUserDetails both = user("ADMIN");
        when(staff.worksIn(both, "b")).thenReturn(true);
        assertEquals("Course deleted successfully", courseService.deleteCourses(List.of("of-a", "of-b"), "a", both));
        assertEquals("success", optionService.deletePaymentOption(List.of("of-a", "of-b"), "a", both));
        assertEquals(Set.of("of-a", "of-b"), Set.copyOf(courseRows.stream().map(PackageEntity::getId).toList()));
        // The selected institute is asked about first, and there a learner is nobody's staff.
        CustomUserDetails learnerHere = user("STUDENT");
        when(staff.worksIn(learnerHere, "b")).thenReturn(true);
        assertThrows(ForbiddenException.class, () -> courseService.deleteCourses(List.of("of-b"), "a", learnerHere));
        assertThrows(ForbiddenException.class, () -> optionService.deletePaymentOption(List.of("of-b"), "a", learnerHere));
    }

    @Test
    void onlyStaffWithTheInstituteNamed() {
        refused(List.of("of-a"), "a", user("STUDENT", "PARENT"));
        refused(List.of("of-a"), "a", user());
        refused(List.of("of-a"), "a", null);
        refused(List.of("of-a"), null, user("ADMIN"));
        refused(List.of("of-a"), " ", user("ADMIN"));
        refused(List.of("of-a"), "null", user("ADMIN"));
    }

    @Test
    void aCourseWithoutAnInstituteStaysAndAnOptionWithoutOneCanGo() {
        assertThrows(ForbiddenException.class, () -> courseService.deleteCourses(List.of("of-nobody"), "a", user("ADMIN")));
        assertThrows(ForbiddenException.class, () -> courseService.deleteCourses(List.of("no-such-row"), "a", user("ADMIN")));
        verify(courses, never()).saveAll(anyIterable());
        assertEquals("success", optionService.deletePaymentOption(List.of("of-nobody", "of-a"), "a", user("ADMIN")));
        assertEquals("success", optionService.deletePaymentOption(List.of("no-such-row"), "a", user("ADMIN")));
    }

    @Test
    void aListIsNeitherEmptyNorEndless() {
        List<String> tooMany = IntStream.range(0, 501).mapToObj(i -> "of-a").toList();
        for (List<String> ids : List.of(List.<String>of(), List.of(" "), tooMany)) {
            assertEquals(VacademyException.class, assertThrows(RuntimeException.class,
                    () -> courseService.deleteCourses(ids, "a", user("ADMIN"))).getClass());
            assertEquals(VacademyException.class, assertThrows(RuntimeException.class,
                    () -> optionService.deletePaymentOption(ids, "a", user("ADMIN"))).getClass());
        }
    }

    @Test
    void whenTheInstituteCannotBeLookedUpNothingIsDeleted() {
        when(records.institutesOf(any(), anyCollection())).thenThrow(new IllegalStateException("no answer"));
        assertThrows(IllegalStateException.class, () -> courseService.deleteCourses(List.of("of-a"), "a", user("ADMIN")));
        assertThrows(IllegalStateException.class, () -> optionService.deletePaymentOption(List.of("of-a"), "a", user("ADMIN")));
        verify(courses, never()).saveAll(anyIterable());
        verify(options, never()).saveAll(anyIterable());
    }
}
