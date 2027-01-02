package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementPromptVersionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementTemplateProposalRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Plan phase 1: the hand-over finished (O3 to O6, X5, X6, S4, S8, P10). */
class EngagementHandoverPhase1Test {

    private static final String INST = "i1";

    private static EngagementEngine engine(String id, String audienceJson, String channels) {
        EngagementEngine e = new EngagementEngine();
        e.setId(id);
        e.setInstituteId(INST);
        e.setStatus("ACTIVE");
        e.setAudience(audienceJson);
        e.setChannels(channels);
        e.setCadenceHours(72);
        return e;
    }

    @Nested
    @DisplayName("D10 / X5: the hand-over ends every membership before the counsellor is assigned")
    class HandedOver {
        private EngagementWakeDao dao;
        private EngagementMemberRepository members;
        private EngagementActionRepository actions;
        private AiCallQueueItemRepository queue;
        private EngagementLeadMoveService move;

        @BeforeEach
        void setUp() {
            dao = mock(EngagementWakeDao.class);
            members = mock(EngagementMemberRepository.class);
            actions = mock(EngagementActionRepository.class);
            queue = mock(AiCallQueueItemRepository.class);
            move = new EngagementLeadMoveService(dao, members, mock(EngagementEngineRepository.class), actions,
                    mock(EngagementEngineService.class));
            ReflectionTestUtils.setField(move, "aiCallQueueRepository", queue);
        }

        @Test
        @DisplayName("every engine lets go, AI-call promises included, and the engines' queued calls are cancelled")
        void everyEngineLetsGo() {
            when(dao.liveMemberIdsOfPerson(INST, "ar1", "u1")).thenReturn(List.of("m-old", "m-learner"));
            when(members.exitMembers(any(), any())).thenReturn(2);

            assertEquals(2, move.handedOver(INST, "ar1", "u1", Instant.now()));

            verify(members).exitMembers(eq(List.of("m-old", "m-learner")), any());
            verify(actions).cancelOpenForMembers(eq(List.of("m-old", "m-learner")), contains("counsellor"), any(), eq(false));
            verify(queue).cancelEngineCallsForLead(eq(INST), eq("ar1"), eq("u1"), contains("counsellor"));
        }

        @Test
        @DisplayName("no membership: the queued engine calls are still cancelled")
        void noMembership() {
            when(dao.liveMemberIdsOfPerson(INST, "ar1", null)).thenReturn(List.of());
            assertEquals(0, move.handedOver(INST, "ar1", null, Instant.now()));
            verify(members, never()).exitMembers(any(), any());
            verify(queue).cancelEngineCallsForLead(eq(INST), eq("ar1"), isNull(), anyString());
        }

        @Test
        @DisplayName("a queue failure does not undo the exits (the dial-time check still stops the call)")
        void queueFailureIsBestEffort() {
            when(dao.liveMemberIdsOfPerson(INST, "ar1", "u1")).thenReturn(List.of("m1"));
            when(members.exitMembers(any(), any())).thenReturn(1);
            when(queue.cancelEngineCallsForLead(any(), any(), any(), any())).thenThrow(new RuntimeException("db"));
            assertEquals(1, move.handedOver(INST, "ar1", "u1", Instant.now()));
        }
    }

    @Nested
    @DisplayName("D10: a lead in an interested-leads list is blocked for every engine")
    class ConsentBlock {
        @Test
        void handedOverRowIsExited() {
            EngagementReadDao readDao = mock(EngagementReadDao.class);
            PolicyGate gate = new PolicyGate(readDao, mock(EngagementActionRepository.class));
            when(readDao.leadConsentRows(eq(INST), anyCollection())).thenReturn(List.of(
                    new Object[] {"r-handed", null, "ACTIVE", null, true},
                    new Object[] {"r-open", null, "ACTIVE", null, false},
                    new Object[] {"r-old-shape", null, "ACTIVE", null}));

            Map<String, PolicyGate.LeadBlock> blocked = gate.blockedLeads(INST, List.of("r-handed", "r-open", "r-old-shape"));

            assertEquals(PolicyGate.LeadBlock.EXITED, blocked.get("r-handed"));
            assertNull(blocked.get("r-open"));
            assertNull(blocked.get("r-old-shape"));
        }

        @Test
        @DisplayName("an opt-out still reads as an opt-out")
        void optOutWins() {
            EngagementReadDao readDao = mock(EngagementReadDao.class);
            PolicyGate gate = new PolicyGate(readDao, mock(EngagementActionRepository.class));
            when(readDao.leadConsentRows(eq(INST), anyCollection())).thenReturn(List.<Object[]>of(
                    new Object[] {"r1", "OPTED_OUT", "ACTIVE", null, true}));
            assertEquals(PolicyGate.LeadBlock.OPTED_OUT, gate.blockedLeads(INST, List.of("r1")).get("r1"));
        }
    }

    @Nested
    @DisplayName("S4: the engine's queued calls are checked when they are dialled")
    class CallGuard {
        @Test
        void reasons() {
            assertNotNull(EngagementCallGuard.reason(PolicyGate.LeadBlock.OPTED_OUT));
            assertNotNull(EngagementCallGuard.reason(PolicyGate.LeadBlock.LOST));
            assertTrue(EngagementCallGuard.reason(PolicyGate.LeadBlock.EXITED).contains("counsellor"));
            // A converted learner may still be served by a learner engine: its own exits decide.
            assertNull(EngagementCallGuard.reason(PolicyGate.LeadBlock.CONVERTED));
            assertNull(EngagementCallGuard.reason(null));
        }

        @Test
        @DisplayName("only the engine's own calls; a lookup failure lets the call go")
        void scope() {
            assertTrue(EngagementCallGuard.isEngineCall("ENGAGEMENT_ENGINE"));
            assertFalse(EngagementCallGuard.isEngineCall("ENGINE_CALLBACK")); // every AI callback, not only the engine's
            assertFalse(EngagementCallGuard.isEngineCall("BULK"));
            assertFalse(EngagementCallGuard.isEngineCall(null));

            PolicyGate gate = mock(PolicyGate.class);
            EngagementCallGuard guard = new EngagementCallGuard(gate);
            when(gate.leadBlock(INST, "r1")).thenReturn(PolicyGate.LeadBlock.EXITED);
            when(gate.leadBlock(INST, "r2")).thenThrow(new RuntimeException("db"));
            assertNotNull(guard.blockReason(INST, "r1"));
            assertNull(guard.blockReason(INST, "r2"));
            assertNull(guard.blockReason(INST, null));
        }
    }

    @Nested
    @DisplayName("X6 / D10: who intake puts in the holdout, and interested lists are never enrolled")
    class Intake {
        private EngagementEngineRepository engines;
        private EngagementMemberRepository members;
        private EngagementReadDao dao;
        private EngagementEngineService service;

        @BeforeEach
        void setUp() {
            engines = mock(EngagementEngineRepository.class);
            members = mock(EngagementMemberRepository.class);
            dao = mock(EngagementReadDao.class);
            service = new EngagementEngineService(engines, members, mock(EngagementPromptVersionRepository.class),
                    mock(EngagementTemplateProposalRepository.class), dao);
            EngagementEngine e = engine("e1", "[{\"type\":\"AUDIENCE\",\"id\":\"aud-1\"}]",
                    "{\"interestedListId\":\"aud-hot\"}");
            e.setHoldoutPct(50);
            when(engines.findByInstituteIdOrderByCreatedAtDesc(INST)).thenReturn(List.of(e));
            when(dao.optedOutSubjects(INST)).thenReturn(List.of());
        }

        @Test
        @DisplayName("an enquiry (form, ad, call) is never held out")
        void inboundNeverHeldOut() {
            when(dao.leadSourceType("r1")).thenReturn("META_LEAD_ADS");
            assertEquals(1, service.enrollNewLead(INST, "aud-1", "r1", null));
            verify(members).enrollOrStamp(anyString(), eq("e1"), eq(INST), isNull(), eq("r1"), any(), anyString(), eq(0));
        }

        @Test
        @DisplayName("a cold Lead Agent prospect keeps the engine's holdout share")
        void coldProspectKeepsHoldout() {
            when(dao.leadSourceType("r2")).thenReturn("LEAD_AGENT");
            service.enrollNewLead(INST, "aud-1", "r2", null);
            verify(members).enrollOrStamp(anyString(), eq("e1"), eq(INST), isNull(), eq("r2"), any(), anyString(), eq(50));
        }

        @Test
        @DisplayName("a lead landing in an engine's interested-leads list joins no engine")
        void interestedListNotEnrolled() {
            assertEquals(0, service.enrollNewLead(INST, "aud-hot", "r3", null));
            verify(members, never()).enrollOrStamp(any(), any(), any(), any(), any(), any(), any(), anyInt());
        }
    }

    @Nested
    @DisplayName("P10: WhatsApp gets a full international number")
    class Phones {
        private final EngagementDispatcher dispatcher = mock(EngagementDispatcher.class, CALLS_REAL_METHODS);

        @Test
        void normalises() {
            assertEquals("919876543210", dispatcher.whatsAppNumber(INST, "98765 43210"));
            assertEquals("919876543210", dispatcher.whatsAppNumber(INST, "098765-43210"));
            assertEquals("0412345678", ContactResolver.usablePhone("0412345678"));
            assertEquals("919876543210", dispatcher.whatsAppNumber(INST, "+91 98765 43210"));
            assertEquals("919876543210", dispatcher.whatsAppNumber(INST, "919876543210"));
            assertEquals("14155550123", dispatcher.whatsAppNumber(INST, "+1 415 555 0123"));
            assertEquals("447700900123", dispatcher.whatsAppNumber(INST, "0044 7700 900123"));
        }

        @Test
        @DisplayName("under 10 digits is not a WhatsApp number")
        void tooShort() {
            assertThrows(RuntimeException.class, () -> dispatcher.whatsAppNumber(INST, "12345"));
            assertThrows(RuntimeException.class, () -> dispatcher.whatsAppNumber(INST, null));
        }

        @Test
        @DisplayName("the engine treats a too-short number as no phone, and falls back to the other record")
        void resolverDropsShortNumbers() {
            assertNull(ContactResolver.usablePhone("12345"));
            assertEquals("98765 43210", ContactResolver.usablePhone("98765 43210"));
            assertNull(ContactResolver.usablePhone(null));
        }
    }

    @Nested
    @DisplayName("S8: alerts go only to people who still work at the institute")
    class Recipients {
        private AuthService auth;
        private EngagementCoordinationDao coordination;
        private EngagementTeamAlertService alerts;
        private NotificationService notifications;

        @BeforeEach
        void setUp() {
            auth = mock(AuthService.class);
            coordination = mock(EngagementCoordinationDao.class);
            notifications = mock(NotificationService.class);
            alerts = new EngagementTeamAlertService(notifications, auth, coordination, mock(ContactResolver.class));
        }

        private EngagementEngine withContacts() {
            EngagementEngine e = engine("e1", "[]", "{}");
            e.setNotifyUserIds("[\"u-left\",\"u-stays\"]");
            e.setCreatedBy("u-creator");
            return e;
        }

        @Test
        void leaversAreSkipped() {
            vacademy.io.admin_core_service.features.engagement.entity.EngagementMember m =
                    new vacademy.io.admin_core_service.features.engagement.entity.EngagementMember();
            m.setAudienceResponseId("ar1");
            when(coordination.leadOwnerUserId(INST, "ar1")).thenReturn("u-owner");
            when(auth.getActiveInstituteRolesOrNull(eq(INST), anyList()))
                    .thenReturn(Map.of("u-stays", List.of("ADMIN"), "u-owner", List.of("COUNSELLOR"), "u-left", List.of()));

            assertEquals(List.of("u-stays", "u-owner"), alerts.recipients(withContacts(), m));
        }

        @Test
        @DisplayName("everyone chosen has left: the creator, if they still have access")
        void creatorWhenAllLeft() {
            vacademy.io.admin_core_service.features.engagement.entity.EngagementMember m =
                    new vacademy.io.admin_core_service.features.engagement.entity.EngagementMember();
            when(auth.getActiveInstituteRolesOrNull(eq(INST), anyList())).thenAnswer(inv -> {
                List<String> ids = inv.getArgument(1);
                return ids.contains("u-creator") ? Map.of("u-creator", List.of("ADMIN")) : Map.of();
            });
            assertEquals(List.of("u-creator"), alerts.recipients(withContacts(), m));
        }

        @Test
        @DisplayName("auth_service down: nobody is dropped")
        void outageKeepsEveryone() {
            when(auth.getActiveInstituteRolesOrNull(eq(INST), anyList())).thenReturn(null);
            assertEquals(List.of("a", "b"), alerts.withAccess(INST, List.of("a", "b")));
        }

        @Test
        @DisplayName("O4: a handed-over lead's message reaches their counsellor")
        void counsellorGetsTheMessage() {
            when(auth.getActiveInstituteRolesOrNull(eq(INST), anyList())).thenReturn(Map.of("u-c", List.of("COUNSELLOR")));
            alerts.notifyCounsellorOfMessage(INST, "ar1", "aud-hot", "u-c", "Pradeep", "9820530065", "WHATSAPP",
                    "Please call me after 6");
            verify(notifications).createSystemAlertAnnouncement(eq(INST), eq(List.of("u-c")), contains("Pradeep"),
                    contains("Please call me after 6"), anyString(), anyString(), anyString(), isNull(),
                    eq("AUDIENCE_RESPONSE"), eq("ar1"));
        }
    }

    @Nested
    @DisplayName("O6: the first-contact watch")
    class Watch {
        @Test
        void contactMinutes() {
            assertEquals(120, EngagementHandoverWatchJob.contactMinutes(null));
            assertEquals(120, EngagementHandoverWatchJob.contactMinutes(engine("e", "[]", "{}")));
            assertEquals(60, EngagementHandoverWatchJob.contactMinutes(engine("e", "[]", "{\"interestedContactMinutes\":60}")));
            assertEquals(240, EngagementHandoverWatchJob.contactMinutes(engine("e", "[]", "{\"interestedContactMinutes\":\"240\"}")));
            assertEquals(120, EngagementHandoverWatchJob.contactMinutes(engine("e", "[]", "{\"interestedContactMinutes\":1}")));
            assertEquals(120, EngagementHandoverWatchJob.contactMinutes(engine("e", "[]", "not json")));
        }

        @Test
        @DisplayName("without lead working hours: Monday to Saturday, due the limit after opening")
        void defaultRule() {
            EngagementHandoverWatchJob job = new EngagementHandoverWatchJob(mock(EngagementActionRepository.class),
                    mock(EngagementEngineRepository.class), mock(EngagementCoordinationDao.class),
                    mock(NotificationService.class), mock(AuthService.class));
            String rule = job.workingHoursRule(INST, 120);
            assertTrue(rule.contains("\"days\":[1,2,3,4,5,6]"), rule);
            assertTrue(rule.contains("\"off\":\"11:00\""), rule);
        }

        @Test
        void ago() {
            Instant now = Instant.parse("2026-12-24T12:00:00Z");
            assertEquals("90 minutes", EngagementHandoverWatchJob.ago(now.minusSeconds(90 * 60), now));
            assertEquals("5 hours", EngagementHandoverWatchJob.ago(now.minusSeconds(5 * 3600), now));
            assertEquals("3 days", EngagementHandoverWatchJob.ago(now.minusSeconds(3 * 86400), now));
        }

        @Test
        @DisplayName("the hand-over note carries what the watch needs")
        void marker() {
            String json = EngagementInterestHandover.markerJson("ar1", "u-c", "EMAIL", Instant.parse("2026-12-24T10:00:00Z"));
            assertTrue(json.contains("\"_handover\":\"1\""), json);
            assertTrue(json.contains("\"leadRowId\":\"ar1\""), json);
            assertTrue(json.contains("\"handedAt\":\"2026-12-24T10:00:00Z\""), json);
        }

        @Test
        @DisplayName("O5: the alert tells the counsellor what the engine last sent")
        void lastSent() {
            EngagementActionRepository actions = mock(EngagementActionRepository.class);
            EngagementInterestHandover handover = new EngagementInterestHandover(actions, mock(EngagementMemberRepository.class));
            EngagementAction draft = new EngagementAction();
            draft.setStatus("OPEN");
            draft.setDraftBody("not sent yet");
            EngagementAction sent = new EngagementAction();
            sent.setStatus("SENT");
            sent.setChannel("EMAIL");
            sent.setSentBody("Hi Pradeep,\n\nhere is our brochure.");
            sent.setDispatchedAt(Instant.parse("2026-12-22T09:00:00Z"));
            when(actions.findTop20ByMemberIdOrderByCreatedAtDesc("m1")).thenReturn(List.of(draft, sent));
            assertEquals("Hi Pradeep, here is our brochure. (EMAIL, 2026-12-22)", handover.lastSentText("m1"));
        }
    }

    @Nested
    @DisplayName("X6 / O4: replies nothing else reads")
    class Replies {
        private EngagementMemberRepository members;
        private EngagementActionRepository actions;
        private vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries replyQueries;
        private EngagementTeamAlertService alerts;
        private EngagementReplyResponder responder;

        @BeforeEach
        void setUp() {
            members = mock(EngagementMemberRepository.class);
            actions = mock(EngagementActionRepository.class);
            replyQueries = mock(vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries.class);
            alerts = mock(EngagementTeamAlertService.class);
            EngagementEngineRepository engines = mock(EngagementEngineRepository.class);
            responder = new EngagementReplyResponder(members, engines,
                    mock(EngagementPromptVersionRepository.class), actions, mock(EngagementReplyBrain.class),
                    mock(EngagementDispatcher.class));
            ReflectionTestUtils.setField(responder, "taskExpireHours", 72);
            ReflectionTestUtils.setField(responder, "leaseMinutes", 15);
            ReflectionTestUtils.setField(responder, "replyMemberQueries", replyQueries);
            ReflectionTestUtils.setField(responder, "teamAlertService", alerts);
            when(members.findAutoReplyCandidates(eq(INST), anyString(), any())).thenReturn(List.of());
            when(members.claimHandledReply(eq(INST), anyString(), any())).thenReturn(1);
            when(engines.findById(anyString())).thenReturn(java.util.Optional.empty());
        }

        private vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries.LiveMember live() {
            var m = mock(vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries.LiveMember.class);
            when(m.getMemberId()).thenReturn("m-hold");
            when(m.getEngineId()).thenReturn("e1");
            return m;
        }

        @Test
        @DisplayName("X6: a holdout member's question becomes a task for a person")
        void holdoutQuestionIsAnswered() {
            var holdout = live();
            when(replyQueries.findLiveHoldoutMembersByPhone(INST, "9100000007")).thenReturn(List.of(holdout));
            when(replyQueries.findLiveMembersByPhone(INST, "9100000007")).thenReturn(List.of(holdout));

            assertTrue(responder.handleReply(INST, "9100000007", "what is the duration of the course?", "w-h1"));

            verify(actions).save(argThat(a -> "REPLY".equals(a.getKind()) && "OPEN".equals(a.getStatus())
                    && "m-hold".equals(a.getMemberId()) && a.getRationale().contains("holdout")));
        }

        @Test
        @DisplayName("O4: a handed-over lead who writes again reaches their counsellor, once")
        void handedOverLeadReachesCounsellor() {
            when(replyQueries.findHandedOverLeadByPhone(INST, "9820530065"))
                    .thenReturn(List.<Object[]>of(new Object[] {"ar1", "aud-hot", "u-c", "Pradeep Bapat"}));

            assertTrue(responder.handleReply(INST, "+91 98205 30065", "Please call me after 6 pm", "w-f1"));

            verify(alerts).notifyCounsellorOfMessage(INST, "ar1", "aud-hot", "u-c", "Pradeep Bapat", "9820530065",
                    "WHATSAPP", "Please call me after 6 pm");
            verifyNoInteractions(actions);
        }

        @Test
        @DisplayName("O4 by email: a handed-over lead's email reaches their counsellor; an opt-out does not")
        void handedOverLeadEmail() {
            when(replyQueries.findLiveMembersByEmail(INST, "japbapat@yahoo.com")).thenReturn(List.of());
            when(replyQueries.findHandedOverLeadByEmail(INST, "japbapat@yahoo.com"))
                    .thenReturn(List.<Object[]>of(new Object[] {"ar1", "aud-hot", "u-c", "Pradeep Bapat"}));

            assertTrue(responder.handleEmailReply(INST, "JapBapat@yahoo.com", "Re: Vacademy", "Any update?", "<m1@x>"));
            verify(alerts).notifyCounsellorOfMessage(eq(INST), eq("ar1"), eq("aud-hot"), eq("u-c"), eq("Pradeep Bapat"),
                    eq("japbapat@yahoo.com"), eq("EMAIL"), eq("Any update?"));

            assertFalse(responder.handleEmailReply(INST, "japbapat@yahoo.com", "Re: Vacademy", "unsubscribe", "<m2@x>"));
        }

        @Test
        @DisplayName("nobody holds the number and it is in no interested list: nothing happens")
        void strangerIsLeftAlone() {
            assertFalse(responder.handleReply(INST, "9100000009", "hello", "w-s1"));
            verifyNoInteractions(actions, alerts);
        }
    }
}
