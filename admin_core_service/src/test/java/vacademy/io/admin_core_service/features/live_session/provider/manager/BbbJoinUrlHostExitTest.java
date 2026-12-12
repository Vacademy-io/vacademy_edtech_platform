package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.provider.entity.BbbServerPool;
import vacademy.io.admin_core_service.features.live_session.provider.repository.LiveSessionProviderConfigRepository;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbActivenessTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbCameraBackgroundService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbServerRouter;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.institute.entity.Institute;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A presenter (MODERATOR) who ends a class must not land on the learner feedback page the
 * meeting-wide logoutURL sends everyone to; their own join carries a logoutURL to the admin portal.
 * Learners' links are untouched.
 */
class BbbJoinUrlHostExitTest {

    private InstituteRepository institutes;
    private BbbMeetingManager manager;

    @BeforeEach
    void setUp() {
        BbbServerRouter router = mock(BbbServerRouter.class);
        BbbServerPool server = BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build();
        when(router.getServer("srv-1")).thenReturn(server);
        institutes = mock(InstituteRepository.class);
        manager = new BbbMeetingManager(new ObjectMapper(), mock(LiveSessionProviderConfigRepository.class),
                mock(WebClient.Builder.class), institutes, mock(MediaService.class),
                router, mock(BbbActivenessTokenService.class),
                mock(BbbMediaUploadTokenService.class), mock(BbbCameraBackgroundService.class));
    }

    private String join(String role, String admin, String teacher) {
        Institute institute = new Institute();
        institute.setAdminPortalBaseUrl(admin);
        institute.setTeacherPortalBaseUrl(teacher);
        when(institutes.findById(anyString())).thenReturn(Optional.of(institute));
        return manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", role, "inst-1", "srv-1",
                null, null, false);
    }

    @Test
    @DisplayName("presenter join carries a logoutURL to the admin portal live classes page")
    void presenterGoesToAdminPortal() {
        String url = join("MODERATOR", "admin.example.com", null);
        assertTrue(url.contains("logoutURL=https%3A%2F%2Fadmin.example.com%2Fstudy-library%2Flive-session"), url);
    }

    @Test
    @DisplayName("learner join keeps the meeting's own logoutURL (no override)")
    void learnerUnchanged() {
        assertFalse(join("VIEWER", "admin.example.com", null).contains("logoutURL"));
    }

    @Test
    @DisplayName("falls back to the teacher portal, and to nothing when neither is set")
    void fallbacks() {
        assertTrue(join("MODERATOR", " ", "https://teach.example.com/").contains(
                "logoutURL=https%3A%2F%2Fteach.example.com%2Fstudy-library%2Flive-session"));
        assertFalse(join("MODERATOR", null, null).contains("logoutURL"));
    }

    @Test
    @DisplayName("presenter of a class with tutor feedback on: exit URL names the class, so the portal opens its form")
    void presenterExitNamesTheClassWhenFeedbackIsOn() {
        Institute institute = new Institute();
        institute.setAdminPortalBaseUrl("admin.example.com");
        when(institutes.findById(anyString())).thenReturn(Optional.of(institute));
        String url = manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", "MODERATOR", "inst-1", "srv-1",
                null, null, false, "sched 1");
        assertTrue(url.contains("logoutURL=https%3A%2F%2Fadmin.example.com%2Fstudy-library%2Flive-session"
                + "%3FclassFeedback%3Dsched%2B1"), url);
    }

    @Test
    @DisplayName("a learner's link never names a class, even if one is passed")
    void learnerNeverGetsTheFeedbackExit() {
        Institute institute = new Institute();
        institute.setAdminPortalBaseUrl("admin.example.com");
        when(institutes.findById(anyString())).thenReturn(Optional.of(institute));
        String url = manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", "VIEWER", "inst-1", "srv-1",
                null, null, false, "sched-1");
        assertFalse(url.contains("logoutURL"), url);
    }

    @Test
    @DisplayName("hostExitUrl tolerates a missing institute")
    void noInstitute() {
        assertNull(BbbMeetingManager.hostExitUrl(null));
        Institute i = new Institute();
        i.setAdminPortalBaseUrl("https://a.test");
        assertEquals("https://a.test/study-library/live-session", BbbMeetingManager.hostExitUrl(i));
    }

    private String presenterJoin(String learner, String admin, String teacher) {
        Institute institute = new Institute();
        institute.setLearnerPortalBaseUrl(learner);
        institute.setAdminPortalBaseUrl(admin);
        institute.setTeacherPortalBaseUrl(teacher);
        when(institutes.findById(anyString())).thenReturn(Optional.of(institute));
        return manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", "MODERATOR", "inst-1", "srv-1",
                null, null, false, "sched-1");
    }

    @Test
    @DisplayName("no admin or teacher URL on a Vacademy-hosted learner portal: presenter goes to the shared admin app and its form opens")
    void sharedAdminFallbackForVacademyHostedInstitute() {
        String url = presenterJoin("ogi.vacademy.io", null, null);
        assertTrue(url.contains("logoutURL=https%3A%2F%2Fdash.vacademy.io%2Fstudy-library%2Flive-session"
                + "%3FclassFeedback%3Dsched-1"), url);
        assertTrue(presenterJoin("https://ogi.vacademy.io/", " ", " ").contains("dash.vacademy.io"));
    }

    @Test
    @DisplayName("the shared admin app never replaces the institute's own portal, and never reaches a white-label institute")
    void sharedAdminFallbackIsLastResortAndBrandSafe() {
        assertTrue(presenterJoin("ogi.vacademy.io", "admin.example.com", null).contains("admin.example.com"));
        assertFalse(presenterJoin("ogi.vacademy.io", "admin.example.com", null).contains("dash.vacademy.io"));
        assertFalse(presenterJoin("learn.school.com", null, null).contains("logoutURL"));
        assertFalse(presenterJoin("evilvacademy.io", null, null).contains("logoutURL"));
        assertFalse(presenterJoin(null, null, null).contains("logoutURL"));
    }
}
