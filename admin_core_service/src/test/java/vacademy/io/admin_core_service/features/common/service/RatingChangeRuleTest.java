package vacademy.io.admin_core_service.features.common.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.common.dto.RatingDTO;
import vacademy.io.admin_core_service.features.common.entity.Rating;
import vacademy.io.admin_core_service.features.common.repository.RatingRepository;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What is stored of a new rating and of a change, for staff of the course's institute and for everybody else. */
class RatingChangeRuleTest {

    private static final SignedInCaller STAFF = SignedInCaller.of("staff").with("a", "ADMIN").selecting("a");
    private static final SignedInCaller LEARNER = SignedInCaller.of("learner").with("a", "STUDENT").selecting("a");
    private static final SignedInCaller STAFF_OF_B = SignedInCaller.of("other").with("b", "ADMIN").selecting("b");

    private final RatingRepository stored = mock(RatingRepository.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final InstituteStaffCheck staff = new InstituteStaffCheck(validator,
            new AudienceRoleAccessService(mock(InstituteSettingService.class), mock(CounselorPoolRepository.class)));

    @BeforeEach
    void setUp() {
        when(records.institutesOf(any(), anyCollection())).thenReturn(Map.of());
        when(records.institutesOf(InstituteRecord.BATCH, List.of("batch"))).thenReturn(Map.of("batch", Set.of("a")));
        when(records.institutesOf(InstituteRecord.COURSE, List.of("course"))).thenReturn(Map.of("course", Set.of("a")));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private RatingService service(String mode) {
        RatingService service = new RatingService();
        ReflectionTestUtils.setField(service, "ratingRepository", stored);
        ReflectionTestUtils.setField(service, "changeRule", new RatingChangeRule(staff, records, mode));
        return service;
    }

    private static RatingDTO asked(double points, String text, String status, long likes, long dislikes) {
        RatingDTO asked = new RatingDTO();
        asked.setId("rating");
        asked.setUserId("somebody");
        asked.setSourceId("batch");
        asked.setSourceType("PACKAGE_SESSION");
        asked.setPoints(points);
        asked.setText(text);
        asked.setStatus(status);
        asked.setLikes(likes);
        asked.setDislikes(dislikes);
        return asked;
    }

    private static String shown(Rating rating) {
        return rating.getUserId() + " " + rating.getPoints() + " " + rating.getText() + " " + rating.getStatus() + " "
                + rating.getLikes() + "/" + rating.getDislikes();
    }

    private void as(SignedInCaller caller) {
        validator.knows(caller);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
    }

    /** What is stored when this person asks for a new rating. */
    private String added(String mode, SignedInCaller caller, RatingDTO asked) {
        as(caller);
        clearInvocations(stored);
        service(mode).addRating(asked, caller.principal());
        ArgumentCaptor<Rating> saved = ArgumentCaptor.forClass(Rating.class);
        verify(stored).save(saved.capture());
        return shown(saved.getValue());
    }

    /** A stored rating of 4 points, "Good", 5 likes and 1 dislike, after this person has asked for a change. */
    private String changed(String mode, SignedInCaller caller, String writer, String status, RatingDTO asked) {
        return changed(mode, caller, writer, status, "PACKAGE_SESSION", "batch", asked);
    }

    private String changed(String mode, SignedInCaller caller, String writer, String status, String sourceType,
                           String sourceId, RatingDTO asked) {
        Rating rating = new Rating(4, writer, sourceId, sourceType, 5, 1, "Good");
        rating.setId("rating");
        rating.setStatus(status);
        when(stored.findById("rating")).thenReturn(Optional.of(rating));
        as(caller);
        service(mode).updateRating(asked, caller.principal());
        return shown(rating);
    }

    @Test
    @DisplayName("staff of the course's institute store what they ask for: approve, decline, remove, their own rating")
    void staffStoreWhatTheyAskFor() {
        for (SignedInCaller caller : List.of(STAFF, STAFF.selecting(null), STAFF.with("b", "STUDENT").selecting("b"),
                SignedInCaller.of("teacher").with("a", "TEACHER").selecting("a"))) {
            assertEquals("somebody 9.0 Great ACTIVE 7/3", added("enforce", caller, asked(9, "Great", "ACTIVE", 7, 3)));
            assertEquals("writer 4.0 Good ACTIVE 5/1",
                    changed("enforce", caller, "writer", "PENDING", asked(4, "Good", "ACTIVE", 5, 1)));
            assertEquals("writer 4.0 Good DELETED 5/1",
                    changed("enforce", caller, "writer", "ACTIVE", asked(4, "Good", "DELETED", 5, 1)));
            assertEquals("writer 4.0 Good ACTIVE 5/1",
                    changed("enforce", caller, "writer", "DELETED", asked(4, "Good", "ACTIVE", 5, 1)));
        }
    }

    @Test
    @DisplayName("a rating of the course itself, or a batch id under the wrong word, finds the same staff")
    void theCourseItself() {
        for (String[] source : new String[][] {{"PACKAGE", "course"}, {"PACKAGE_SESSION", "course"}, {"PACKAGE", "batch"}}) {
            assertEquals("writer 4.0 Good ACTIVE 5/1",
                    changed("enforce", STAFF, "writer", "PENDING", source[0], source[1], asked(4, "Good", "ACTIVE", 5, 1)));
            assertThrows(ForbiddenException.class,
                    () -> changed("enforce", LEARNER, "writer", "PENDING", source[0], source[1], asked(4, "Good", "ACTIVE", 5, 1)));
        }
    }

    @Test
    @DisplayName("everybody else rates in their own name, without likes, and waits for approval")
    void aNewRatingIsTheCallersOwn() {
        for (SignedInCaller caller : List.of(LEARNER, LEARNER.selecting(null), STAFF_OF_B,
                SignedInCaller.of("parent").with("a", "PARENT").selecting("a"))) {
            String own = caller.userId();
            assertEquals(own + " 5.0 Great PENDING 0/0", added("enforce", caller, asked(5, "Great", "ACTIVE", 700, 3)));
            assertEquals(own + " 5.0 Great PENDING 0/0", added("enforce", caller, asked(1000, "Great", null, 0, 0)));
            assertEquals(own + " 0.0 Great PENDING 0/0", added("enforce", caller, asked(-4, "Great", "PENDING", 0, 0)));
        }
        RatingDTO nowhere = asked(5, "Great", "ACTIVE", 0, 0);
        nowhere.setSourceId("no-such-batch");
        assertEquals("staff 5.0 Great PENDING 0/0", added("enforce", STAFF, nowhere));
    }

    @Test
    @DisplayName("a like or a dislike adds one, whatever number is sent; nothing else of the rating changes")
    void likes() {
        for (String writer : List.of("writer", "learner")) {
            assertEquals(writer + " 4.0 Good ACTIVE 6/1", changed("enforce", LEARNER, writer, "ACTIVE", asked(4, "Good", "ACTIVE", 6, 1)));
            assertEquals(writer + " 4.0 Good ACTIVE 6/2", changed("enforce", LEARNER, writer, "ACTIVE", asked(4, "Good", "ACTIVE", 9000, 10010)));
            assertEquals(writer + " 4.0 Good ACTIVE 5/1", changed("enforce", LEARNER, writer, "ACTIVE", asked(4, "Good", null, 0, 0)));
        }
        assertEquals("writer 4.0 Good ACTIVE 6/1", changed("enforce", LEARNER, "writer", "ACTIVE", asked(1, "Bad", "ACTIVE", 6, 1)));
    }

    @Test
    @DisplayName("the own rating: taken back; changed, it waits for approval again")
    void theOwnRating() {
        assertEquals("learner 4.0 Good DELETED 5/1", changed("enforce", LEARNER, "learner", "ACTIVE", asked(1, "x", "DELETED", 5, 1)));
        assertEquals("learner 4.0 Good DELETED 5/1", changed("enforce", LEARNER, "learner", "PENDING", asked(4, "Good", "DELETED", 5, 1)));
        assertEquals("learner 2.0 Good PENDING 5/1", changed("enforce", LEARNER, "learner", "ACTIVE", asked(2, "Good", "ACTIVE", 5, 1)));
        assertEquals("learner 4.0 Bad PENDING 5/1", changed("enforce", LEARNER, "learner", "ACTIVE", asked(4, "Bad", "ACTIVE", 5, 1)));
        assertEquals("learner 4.0 null PENDING 5/1", changed("enforce", LEARNER, "learner", "ACTIVE", asked(4, null, "ACTIVE", 5, 1)));
    }

    @Test
    @DisplayName("approving, declining or removing somebody else's rating, or approving the own one, is for staff")
    void refused() {
        for (SignedInCaller caller : List.of(LEARNER, STAFF_OF_B, LEARNER.with("b", "ADMIN").selecting("b"))) {
            assertThrows(ForbiddenException.class, () -> changed("enforce", caller, "writer", "ACTIVE", asked(4, "Good", "DELETED", 5, 1)));
            assertThrows(ForbiddenException.class, () -> changed("enforce", caller, "writer", "PENDING", asked(4, "Good", "ACTIVE", 5, 1)));
            assertThrows(ForbiddenException.class, () -> changed("enforce", caller, "writer", "ACTIVE", asked(4, "Good", "PENDING", 5, 1)));
            assertThrows(ForbiddenException.class, () -> changed("enforce", caller, caller.userId(), "PENDING", asked(4, "Good", "ACTIVE", 5, 1)));
            // One that has been removed stays as it is, the own one too.
            assertThrows(ForbiddenException.class, () -> changed("enforce", caller, "writer", "DELETED", asked(4, "Good", "ACTIVE", 6, 1)));
            assertThrows(ForbiddenException.class, () -> changed("enforce", caller, caller.userId(), "DELETED", asked(4, "Good", "ACTIVE", 5, 1)));
        }
        verify(stored, never()).save(any());
    }

    @Test
    @DisplayName("log and off store what was asked for, by anybody")
    void logAndOff() {
        for (String mode : new String[] {"log", "off", null, "something"}) {
            assertEquals("somebody 9.0 Great ACTIVE 7/3", added(mode, LEARNER, asked(9, "Great", "ACTIVE", 7, 3)));
            assertEquals("writer 1.0 Bad DELETED 900/0", changed(mode, LEARNER, "writer", "ACTIVE", asked(1, "Bad", "DELETED", 900, 0)));
            assertEquals("writer 4.0 Good ACTIVE 5/1", changed(mode, LEARNER, "writer", "DELETED", asked(4, "Good", "ACTIVE", 5, 1)));
        }
    }

    @Test
    @DisplayName("a lookup that fails changes nothing")
    void aFailedLookup() {
        when(records.institutesOf(eq(InstituteRecord.BATCH), anyCollection())).thenThrow(new IllegalStateException("no answer"));
        assertEquals("somebody 5.0 Great ACTIVE 0/0", added("enforce", LEARNER, asked(5, "Great", "ACTIVE", 0, 0)));
        assertEquals("writer 4.0 Good DELETED 5/1", changed("enforce", LEARNER, "writer", "ACTIVE", asked(4, "Good", "DELETED", 5, 1)));
    }
}
