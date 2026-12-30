package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.spi.Subject;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * O5: an interested lead reaches a person and nobody is left guessing. The counsellor is told the lead is
 * theirs with the time to call in, the team is told who it went to, a lead nobody could take says so, and
 * the journey lists who was emailed.
 */
class EngagementInterestedLeadAnnounceTest {

    private NotificationService notifications;
    private AuthService auth;
    private EngagementCoordinationDao coordination;
    private EngagementTeamAlertService alerts;
    private EngagementEngine engine;
    private EngagementMember lead;

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationService.class);
        auth = mock(AuthService.class);
        coordination = mock(EngagementCoordinationDao.class);
        ContactResolver contacts = mock(ContactResolver.class);
        when(auth.getActiveInstituteRolesOrNull(anyString(), anyList())).thenAnswer(inv -> {
            java.util.Map<String, List<String>> roles = new java.util.HashMap<>();
            for (Object id : (List<?>) inv.getArgument(1)) roles.put(String.valueOf(id), List.of("ADMIN"));
            return roles;
        });
        when(auth.getUsersFromAuthServiceByUserIds(anyList())).thenAnswer(inv -> {
            List<UserDTO> users = new java.util.ArrayList<>();
            for (Object id : (List<?>) inv.getArgument(0)) {
                UserDTO u = new UserDTO();
                u.setId(String.valueOf(id));
                u.setFullName("u-c".equals(id) ? "Nikita" : "u-a".equals(id) ? "Asha" : "Ravi");
                u.setEmail("u-x".equals(id) ? null : id + "@example.test");
                users.add(u);
            }
            return users;
        });
        when(contacts.resolve(anyList())).thenReturn(List.of(Subject.builder().name("Pradeep").phone("9820530065").build()));
        alerts = new EngagementTeamAlertService(notifications, auth, coordination, contacts);
        engine = new EngagementEngine();
        engine.setId("e1");
        engine.setName("Vacademy");
        engine.setInstituteId("inst");
        engine.setCreatedBy("creator");
        engine.setNotifyUserIds("[\"u-a\"]");
        lead = new EngagementMember();
        lead.setAudienceResponseId("ar1");
    }

    @Test
    void theCounsellorHearsTheLeadIsTheirsAndTheTeamHearsWhoItWentTo() {
        when(coordination.leadOwnerUserId("inst", "ar1")).thenReturn("u-c");
        List<String> emailed = alerts.notifyInterestedLead(engine, lead, "ENGAGEMENT_ACTION", "t1", "Interested lead",
                "u-c", "Nikita", 30, "replied by email and showed interest.");
        assertEquals(List.of("Nikita", "Asha"), emailed);
        verify(notifications).sendHtmlEmailViaUnified(eq("u-c@example.test"),
                eq("Interested lead assigned to you: Pradeep"), contains("within 30 minutes"), eq("inst"),
                any(), any(), eq("UTILITY_EMAIL"), eq("ENGAGEMENT_TEAM_ALERT"));
        verify(notifications).sendHtmlEmailViaUnified(eq("u-a@example.test"),
                eq("Interested lead: Pradeep, assigned to Nikita"), contains("9820530065"), eq("inst"),
                any(), any(), eq("UTILITY_EMAIL"), eq("ENGAGEMENT_TEAM_ALERT"));
        verify(notifications).createSystemAlertAnnouncement(eq("inst"), eq(List.of("u-c")),
                eq("Interested lead assigned to you: Pradeep"), anyString(), anyString(), anyString(), eq("ADMIN"),
                any(), eq("ENGAGEMENT_ACTION"), eq("t1"));
    }

    @Test
    void aLeadNobodyCouldTakeIsSaidOutLoud() {
        when(coordination.leadOwnerUserId("inst", "ar1")).thenReturn(null);
        List<String> emailed = alerts.notifyInterestedLead(engine, lead, "AI_CALL_RESULT", "r1", "Demo agreed",
                null, null, 120, "agreed to a demo on the AI call.");
        assertEquals(List.of("Asha"), emailed);
        verify(notifications).sendHtmlEmailViaUnified(eq("u-a@example.test"), eq("Demo agreed NOT assigned: Pradeep"),
                contains("assign a counsellor"), eq("inst"), any(), any(), eq("UTILITY_EMAIL"), eq("ENGAGEMENT_TEAM_ALERT"));
    }

    @Test
    void someoneWithoutAnEmailGetsTheBellAndIsNotCountedAsEmailed() {
        engine.setNotifyUserIds("[\"u-x\"]");
        when(coordination.leadOwnerUserId("inst", "ar1")).thenReturn("u-c");
        List<String> emailed = alerts.notifyInterestedLead(engine, lead, "ENGAGEMENT_ACTION", "t1", "Interested lead",
                "u-c", "Nikita", 60, "x");
        assertEquals(List.of("Nikita"), emailed);
        verify(notifications).createSystemAlertAnnouncement(eq("inst"), eq(List.of("u-x")),
                eq("Interested lead: Pradeep, assigned to Nikita"), anyString(), anyString(), anyString(), eq("ADMIN"),
                any(), anyString(), anyString());
        verify(notifications, never()).sendHtmlEmailViaUnified(eq(null), anyString(), anyString(), anyString(),
                any(), any(), anyString(), anyString());
    }

    @Test
    void theContactLimitReadsLikeAPerson() {
        assertEquals("30 minutes", EngagementTeamAlertService.duration(30));
        assertEquals("1 hour", EngagementTeamAlertService.duration(60));
        assertEquals("2 hours", EngagementTeamAlertService.duration(120));
        assertEquals("90 minutes", EngagementTeamAlertService.duration(90));
        assertEquals("1 day", EngagementTeamAlertService.duration(1440));
    }

    @Test
    void theJourneySaysWhoGotTheLeadAndWhoWasEmailed() {
        String text = EngagementInterestHandover.journeyText("Vacademy",
                new AudienceService.InterestHandover(true, "u-c", "Nikita", "Interested - Vacademy", null),
                "Showed interest on the AI call", List.of("Nikita", "Asha"));
        assertEquals("Showed interest on the AI call. Assigned to Nikita by the engine \"Vacademy\". "
                + "Emailed: Nikita, Asha.", text);
        String none = EngagementInterestHandover.journeyText("Vacademy",
                new AudienceService.InterestHandover(true, null, null, "Interested - Vacademy", null),
                "replied by email", List.of());
        assertTrue(none.contains("Nobody could be assigned"));
        assertTrue(none.contains("No email could be sent"));
    }

    @Test
    void anOutOfTimeReplyBecomesAFollowUpWithWhatTheySaid() {
        String text = EngagementUnansweredReplies.followupText("EMAIL", "Please share your fees", "Our fee is 999");
        assertTrue(text.startsWith("They replied by email and nobody answered in time."));
        assertTrue(text.contains("Their message: Please share your fees"));
        assertTrue(text.contains("Drafted answer: Our fee is 999"));
        assertTrue(EngagementUnansweredReplies.followupText("WHATSAPP", null, null).contains("WhatsApp"));
    }
}
