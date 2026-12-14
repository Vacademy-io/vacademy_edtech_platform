package vacademy.io.admin_core_service.features.engagement.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Who is emailed when an AI callback did not connect: everyone by default, minus a whole role or
 * named people the institute has switched off. A muted person gets neither the email nor the bell.
 */
class AiCallbackAlertMuteTest {

    private AuthService auth;
    private NotificationService notifications;
    private EngagementSettingsService settings;
    private EngagementPointsOfContact poc;

    @BeforeEach
    void setUp() throws Exception {
        auth = mock(AuthService.class);
        notifications = mock(NotificationService.class);
        settings = mock(EngagementSettingsService.class);
        poc = new EngagementPointsOfContact();
        ReflectionTestUtils.setField(poc, "authService", auth);
        ReflectionTestUtils.setField(poc, "notificationService", notifications);
        ReflectionTestUtils.setField(poc, "settingsService", settings);

        // admins a1 and a2; the lead's own counsellor is c1 (not an admin)
        when(auth.requireUsersByInstituteAndRoles(eq("inst"), anyList()))
                .thenReturn(List.of(user("a1"), user("a2")));
        when(auth.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of(user("c1")));
        EntityManager em = mock(EntityManager.class);
        Query q = mock(Query.class);
        when(em.createNativeQuery(anyString())).thenReturn(q);
        when(q.setParameter(anyString(), any())).thenReturn(q);
        when(q.getResultList()).thenReturn(List.of("c1"));
        ReflectionTestUtils.setField(poc, "em", em);
    }

    private static UserDTO user(String id) {
        UserDTO u = new UserDTO();
        u.setId(id);
        u.setEmail(id + "@example.test");
        return u;
    }

    private void emailed(String id, int times) {
        verify(notifications, org.mockito.Mockito.times(times)).sendHtmlEmailViaUnified(eq(id + "@example.test"), any(),
                any(), eq("inst"), any(), any(), any(), any());
    }

    private int send() {
        return poc.alertAiCallback("inst", "lead", "Callback did not connect: X", "<p>x</p>", "AI_CALLBACK", "q1");
    }

    // ---- the setting ----

    @Test
    void nothingSetMeansEveryoneIsTold() {
        AiCallbackAlertSettings s = AiCallbackAlertSettings.from(null);
        assertTrue(s.tells("u", true, false));
        assertTrue(s.tells("u", false, true));
        assertEquals(s, AiCallbackAlertSettings.from(Map.of("dailyItemCap", 3)));
    }

    @Test
    void aMutedUserIsNeverToldWhateverTheirRole() {
        AiCallbackAlertSettings s = AiCallbackAlertSettings.from(
                Map.of("aiCallbackAlerts", Map.of("mutedUserIds", List.of("u"))));
        assertFalse(s.tells("u", true, true));
        assertTrue(s.tells("other", true, false));
    }

    @Test
    void aRoleCanBeSwitchedOff() {
        AiCallbackAlertSettings s = AiCallbackAlertSettings.from(
                Map.of("aiCallbackAlerts", Map.of("roles", List.of("counsellor"))));
        assertFalse(s.tells("u", true, false));
        assertTrue(s.tells("u", false, true));
        // an admin who is also this lead's counsellor still gets it through the counsellor role
        assertTrue(s.tells("u", true, true));
    }

    @Test
    void anEmptyRoleListMeansNobodyAndGarbageIsIgnored() {
        assertFalse(AiCallbackAlertSettings.from(
                Map.of("aiCallbackAlerts", Map.of("roles", List.of()))).tells("u", true, true));
        AiCallbackAlertSettings garbled = AiCallbackAlertSettings.from(
                Map.of("aiCallbackAlerts", Map.of("roles", "ADMIN", "mutedUserIds", 5)));
        assertEquals(Set.of("ADMIN", "COUNSELLOR"), garbled.roles());
        assertTrue(garbled.mutedUserIds().isEmpty());
        assertEquals(Set.of("ADMIN"), AiCallbackAlertSettings.from(
                Map.of("aiCallbackAlerts", Map.of("roles", List.of("ADMIN", "OWNER")))).roles());
    }

    // ---- the alert ----

    @Test
    void byDefaultAdminsAndTheLeadsCounsellorAreAllEmailed() {
        when(settings.aiCallbackAlerts("inst")).thenReturn(AiCallbackAlertSettings.defaults());
        assertEquals(3, send());
        emailed("a1", 1);
        emailed("a2", 1);
        emailed("c1", 1);
    }

    @Test
    void aMutedAdminGetsNoEmailAndNoBell() {
        when(settings.aiCallbackAlerts("inst")).thenReturn(new AiCallbackAlertSettings(
                Set.of("ADMIN", "COUNSELLOR"), Set.of("a1")));
        assertEquals(2, send());
        emailed("a1", 0);
        emailed("a2", 1);
        emailed("c1", 1);
        verify(notifications).createSystemAlertAnnouncement(eq("inst"), eq(List.of("a2", "c1")), any(), any(), any(),
                any(), any(), any(), eq("AI_CALLBACK"), eq("q1"));
    }

    @Test
    void switchingOffTheAdminRoleLeavesOnlyTheCounsellor() {
        when(settings.aiCallbackAlerts("inst")).thenReturn(new AiCallbackAlertSettings(Set.of("COUNSELLOR"), Set.of()));
        assertEquals(1, send());
        emailed("a1", 0);
        emailed("a2", 0);
        emailed("c1", 1);
    }

    @Test
    void whenEveryoneIsLeftOutNothingIsSent() {
        when(settings.aiCallbackAlerts("inst")).thenReturn(new AiCallbackAlertSettings(Set.of(), Set.of()));
        assertEquals(0, send());
        verify(notifications, never()).sendHtmlEmailViaUnified(any(), any(), any(), any(), any(), any(), any(), any());
        verify(notifications, never()).createSystemAlertAnnouncement(any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any());
    }
}
