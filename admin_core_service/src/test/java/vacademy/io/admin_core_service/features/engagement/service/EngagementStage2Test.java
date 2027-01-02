package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.service.LeadSourceFamily;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementPromptVersion;
import vacademy.io.admin_core_service.features.engagement.providers.ProfileDataPointProvider;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementPromptVersionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementTemplateProposalRepository;
import vacademy.io.admin_core_service.features.engagement.spi.DataPointRegistry;
import vacademy.io.admin_core_service.features.engagement.spi.FetchContext;
import vacademy.io.admin_core_service.features.engagement.spi.Subject;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Stage 2 of the engagement plan: how a lead enters the engine and gets its first touch. */
class EngagementStage2Test {

    private static final String INST = "inst-1";
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private static EngagementEngine engine(String id, String audience) {
        EngagementEngine e = new EngagementEngine();
        e.setId(id);
        e.setInstituteId(INST);
        e.setName("Engine " + id);
        e.setStatus("ACTIVE");
        e.setCadenceHours(72);
        e.setAudience(audience);
        e.setChannels("{\"EMAIL\":{\"enabled\":true,\"auto\":true},\"WHATSAPP\":{\"enabled\":true}}");
        e.setQuietHours("{}");
        e.setDataPoints("[]");
        e.setAutoSendKilled(false);
        return e;
    }

    private static EngagementMember member() {
        EngagementMember m = new EngagementMember();
        m.setId("m1");
        m.setEngineId("e1");
        m.setInstituteId(INST);
        m.setUserId("u1");
        m.setAudienceResponseId("ar1");
        m.setStatus("ACTIVE");
        m.setNextActionAt(Instant.now());
        return m;
    }

    private static String queryOf(String method) throws Exception {
        for (var m : EngagementActionRepository.class.getMethods()) {
            if (m.getName().equals(method)) return m.getAnnotation(Query.class).value();
        }
        throw new AssertionError(method);
    }

    // ── P11 / R4: one reading of the source ────────────────────────────────

    @Nested
    @DisplayName("Lead source families")
    class Families {
        @Test
        @DisplayName("vendor ad names are paid ads, inbound")
        void ads() {
            assertEquals(LeadSourceFamily.PAID_AD, LeadSourceFamily.of("META_LEAD_ADS", false));
            assertEquals(LeadSourceFamily.PAID_AD, LeadSourceFamily.of("GOOGLE_LEAD_ADS", false));
            assertEquals(LeadSourceFamily.PAID_AD, LeadSourceFamily.of("facebook ads", false));
            assertTrue(LeadSourceFamily.of("META_LEAD_ADS", true).inbound(), "an ad lead stays inbound");
        }

        @Test
        @DisplayName("the CSV import (AUDIENCE_CAMPAIGN by staff) is an import; the same name from a public form is a form")
        void importVersusForm() {
            assertEquals(LeadSourceFamily.IMPORT, LeadSourceFamily.of("AUDIENCE_CAMPAIGN", true));
            assertEquals(LeadSourceFamily.FORM, LeadSourceFamily.of("AUDIENCE_CAMPAIGN", false));
            assertEquals(LeadSourceFamily.IMPORT, LeadSourceFamily.of(null, true));
            assertEquals(LeadSourceFamily.UNKNOWN, LeadSourceFamily.of("SOMETHING_NEW", false));
            assertEquals(LeadSourceFamily.IMPORT, LeadSourceFamily.of("Old CRM", true));
        }

        @Test
        @DisplayName("front desk, calls, chats, sign-ups and events are inbound; the Lead Agent is cold")
        void others() {
            assertEquals(LeadSourceFamily.WALK_IN, LeadSourceFamily.of("WALK_IN", true));
            assertEquals(LeadSourceFamily.INBOUND_CALL, LeadSourceFamily.of("INBOUND_CALL", false));
            assertEquals(LeadSourceFamily.CHAT, LeadSourceFamily.of("WHATSAPP_FLOW", false));
            assertEquals(LeadSourceFamily.SELF_SIGNUP, LeadSourceFamily.of("SELF_SIGNUP", false));
            assertEquals(LeadSourceFamily.EVENT, LeadSourceFamily.of("LIVE_SESSION", false));
            assertEquals(LeadSourceFamily.FORM, LeadSourceFamily.of("ZOHO_FORMS", false));
            assertEquals(LeadSourceFamily.FORM, LeadSourceFamily.of("Website", true));
            assertEquals(LeadSourceFamily.COLD_PROSPECT, LeadSourceFamily.of("LEAD_AGENT", false));
            assertFalse(LeadSourceFamily.COLD_PROSPECT.inbound());
        }
    }

    // ── B1 ─────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Decisions: B1 first-touch loop, R6 one engine per person, B2 wait cap")
    class Decisions {
        private EngagementBrainClient brain;
        private EngagementActionRepository actions;
        private EngagementMemberRepository members;
        private EngagementCrmActionService crm;
        private EngagementReadDao readDao;
        private EngagementDecisionService service;
        private EngagementMember member;
        private EngagementEngine engine;

        @BeforeEach
        void setUp() {
            DataPointRegistry registry = mock(DataPointRegistry.class);
            ContactResolver contacts = mock(ContactResolver.class);
            PolicyGate gate = mock(PolicyGate.class);
            brain = mock(EngagementBrainClient.class);
            members = mock(EngagementMemberRepository.class);
            actions = mock(EngagementActionRepository.class);
            crm = mock(EngagementCrmActionService.class);
            readDao = mock(EngagementReadDao.class);
            EngagementPromptVersionRepository prompts = mock(EngagementPromptVersionRepository.class);
            service = new EngagementDecisionService(registry, contacts, gate, brain, members, actions, prompts,
                    mock(EngagementTemplateProposalRepository.class));
            ReflectionTestUtils.setField(service, "crmActions", crm);
            ReflectionTestUtils.setField(service, "readDao", readDao);
            ReflectionTestUtils.setField(service, "taskExpireHours", 72);
            ReflectionTestUtils.setField(service, "maxScheduleHours", 168);
            ReflectionTestUtils.setField(service, "defaultFirstN", 5);
            engine = engine("e1", "[{\"type\":\"AUDIENCE\",\"id\":\"list-1\"}]");
            EngagementPromptVersion prompt = new EngagementPromptVersion();
            prompt.setId("p1");
            prompt.setCompiledText("Nurture.");
            when(prompts.findTopByEngineIdAndStatusOrderByVersionDesc("e1", "ACTIVE")).thenReturn(Optional.of(prompt));
            member = member();
            when(members.findById("m1")).thenAnswer(inv -> Optional.of(member));
            when(contacts.resolve(anyList())).thenReturn(List.of(Subject.builder().memberId("m1")
                    .phone("9876543210").email("lead@test.local").build()));
            when(registry.hydrate(any(), anyList(), anyList())).thenReturn(new DataPointRegistry.CohortBundle(List.of(), Map.of()));
            when(gate.optedOutUserIds(anyString(), anyList())).thenReturn(Set.of());
            when(gate.preDecision(any(), any())).thenReturn(PolicyGate.Verdict.PROCEED);
            when(gate.scheduleSend(any(), any(), any())).thenAnswer(inv -> inv.getArgument(1));
            when(gate.scheduleSend(any(), any(), any(), any())).thenAnswer(inv -> inv.getArgument(1));
            when(crm.menu(any())).thenReturn(EngagementBrainClient.ActionMenu.NONE);
            when(brain.decide(any(), anyString(), any(), any(), any(), any())).thenReturn(
                    new EngagementBrainClient.Decision("NO_OP", null, null, null, null, null, "wait", 0, null, null, null, null));
        }

        @Test
        @DisplayName("B1: no touches yet and no expired call: the first touch is an AI call, no LLM")
        void firstTouchCall() {
            when(crm.proposeFirstTouchCall(any(), any(), any(), any(), eq(false))).thenReturn(new EngagementAction());
            service.decideCohort(engine, List.of(member));
            verify(crm).proposeFirstTouchCall(eq(engine), any(), eq("9876543210"), any(), eq(false));
            verify(brain, never()).decide(any(), anyString(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("B1: after one expired first-touch call, no new call: the brain decides, told to send a message")
        void expiredCallFallsBackToAMessage() {
            when(crm.proposeFirstTouchCall(any(), any(), any(), any(), eq(false))).thenReturn(new EngagementAction());
            when(actions.countExpiredAiCalls("m1")).thenReturn(1L);
            service.decideCohort(engine, List.of(member));
            verify(crm, never()).proposeFirstTouchCall(any(), any(), any(), any(), eq(false));
            verify(brain).decide(any(), anyString(), argThat(blocks -> blocks.containsKey("firstTouch")
                    && blocks.get("firstTouch").contains("do not propose another AI call")), any(), any(), any());
        }

        @Test
        @DisplayName("B1: the expired-call count reads only expired AI-call tasks")
        void expiredCallQuery() throws Exception {
            String q = queryOf("countExpiredAiCalls");
            assertTrue(q.contains("action_type = 'SCHEDULE_AI_CALL'") && q.contains("status = 'EXPIRED'")
                    && q.contains("kind = 'TASK'"), q);
        }

        @Test
        @DisplayName("R6: another live engine already reaches the person: no decision, look again in a day")
        void primaryElsewhereWaits() {
            when(readDao.primaryEngineElsewhere(eq(INST), eq("e1"), eq("m1"), eq("u1"), eq("ar1"), any()))
                    .thenReturn("Admissions");
            service.decideCohort(engine, List.of(member));
            verify(members).recordGateSleep(eq("m1"), any(), any(), argThat(at ->
                    at.isAfter(Instant.now().plus(java.time.Duration.ofHours(23)))));
            verify(crm, never()).proposeFirstTouchCall(any(), any(), any(), any(), eq(false));
            verify(brain, never()).decide(any(), anyString(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("R6: this engine is the primary: decides as usual")
        void primaryHereDecides() {
            service.decideCohort(engine, List.of(member));
            verify(brain).decide(any(), anyString(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("B2: a model asking to look again in a year is capped at 7 days")
        void waitCappedAtSevenDays() {
            when(brain.decide(any(), anyString(), any(), any(), any(), any())).thenReturn(
                    new EngagementBrainClient.Decision("NO_OP", null, null, null, null, null, "wait", 0, null, 8760, null, null));
            service.decideCohort(engine, List.of(member));
            verify(members).recordDecision(eq("m1"), any(), any(), anyShort(), any(), argThat(next ->
                    next.isBefore(Instant.now().plus(java.time.Duration.ofDays(7)).plusSeconds(60))
                            && next.isAfter(Instant.now().plus(java.time.Duration.ofDays(6)))));
        }
    }

    // ── B2 ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("B2: a lead-list engine is told to keep leads moving; a learner engine keeps the cautious rule")
    void paceRule() {
        assertTrue(EngagementBrainClient.paceRule(engine("e1", "[{\"type\":\"AUDIENCE\",\"id\":\"l\"}]"))
                .startsWith("Keep every lead moving"));
        assertTrue(EngagementBrainClient.paceRule(engine("e2", "[{\"type\":\"BATCH\",\"id\":\"b\"}]"))
                .contains("when in doubt between acting and waiting, wait"));
        assertEquals(java.time.Duration.ofDays(7), EngagementDecisionService.MAX_WAIT);
        EngagementEngine slow = engine("e3", "[]");
        slow.setCadenceHours(24 * 30);
        assertEquals(24 * 30, EngagementDecisionService.maxWaitHours(slow), "a longer cadence the admin set is kept");
    }

    // ── B5 ─────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("B5: leads join on arrival, moved ones too, first look within minutes")
    class Intake {
        private EngagementEngineRepository engines;
        private EngagementMemberRepository members;
        private EngagementReadDao dao;
        private EngagementEngineService engineService;
        private EngagementIntakeSweepJob job;

        @BeforeEach
        void setUp() {
            engines = mock(EngagementEngineRepository.class);
            members = mock(EngagementMemberRepository.class);
            dao = mock(EngagementReadDao.class);
            engineService = mock(EngagementEngineService.class);
            job = new EngagementIntakeSweepJob(engines, members, dao, engineService);
        }

        private Object[] moved(String id, String list, String eventId) {
            return new Object[]{id, list, INST, "u-" + id, Timestamp.from(Instant.now()), eventId};
        }

        @Test
        @DisplayName("a moved lead joins; one already in an engine that targets its new list does not")
        void movedLeads() {
            when(dao.leadsMovedSince(any(), any(), any(), anyInt()))
                    .thenReturn(List.of(moved("r1", "list-1", "t1"), moved("r2", "list-1", "t2"), moved("r3", "list-1", "t3")));
            // r2 is already a member of e1 (which targets list-1); r3 left another engine.
            when(members.membershipsOfResponses(any())).thenReturn(List.of(
                    new Object[]{"r2", "e1"}, new Object[]{"r3", "e-old"}));
            when(engineService.enrollMovedLead(any(), any(), any(), any())).thenReturn(1);
            int joined = job.sweepMoved(Set.of("list-1"), Map.of("list-1", Set.of("e1")), Instant.now());
            assertEquals(2, joined);
            verify(engineService).enrollMovedLead(INST, "list-1", "r1", "u-r1");
            verify(engineService).enrollMovedLead(INST, "list-1", "r3", "u-r3");
            verify(engineService, never()).enrollMovedLead(INST, "list-1", "r2", "u-r2");
        }

        @Test
        @DisplayName("after a restart the first read looks back a day; a full page resumes after its last event")
        void cursor() {
            List<Object[]> page = new ArrayList<>();
            Timestamp same = Timestamp.from(Instant.now().minusSeconds(30));
            for (int i = 0; i < EngagementIntakeSweepJob.MOVED_PAGE; i++) {
                page.add(new Object[]{"r" + i, "list-1", INST, null, same, "t" + String.format("%05d", i)});
            }
            when(dao.leadsMovedSince(any(), any(), any(), anyInt())).thenReturn(page, List.of());
            Instant now = Instant.now();
            job.sweepMoved(Set.of("list-1"), Map.of("list-1", Set.of("e1")), now);
            verify(dao).leadsMovedSince(any(), argThat(since -> since.isBefore(now.minus(java.time.Duration.ofHours(23)))),
                    eq(""), anyInt());
            job.sweepMoved(Set.of("list-1"), Map.of("list-1", Set.of("e1")), now.plusSeconds(60));
            // Same created_at for the whole bulk move: the next page starts after the last event id.
            verify(dao).leadsMovedSince(any(), eq(same.toInstant()), eq("t00999"), anyInt());
        }

        @Test
        @DisplayName("first look: right away by default; an engine that waits but has no send time looks today, not days later")
        void firstLook() {
            ObjectMapper om = new ObjectMapper();
            Instant now = Instant.now();
            Instant immediate = EngagementEngineService.intakeFirstLook(EngagementSendSchedule.of("{}", om), 72, now);
            assertTrue(immediate.isBefore(now.plus(java.time.Duration.ofMinutes(16))), immediate.toString());
            Instant waits = EngagementEngineService.intakeFirstLook(
                    EngagementSendSchedule.of("{\"firstTouch\":\"SCHEDULED\"}", om), 72, now);
            assertTrue(waits.isBefore(now.plus(java.time.Duration.ofMinutes(16))), "no 72 h jitter: " + waits);
        }
    }

    // ── R3 ─────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("R3: inbound leads go ahead of the cold backlog")
    class Tier {
        private EngagementMemberRepository members;
        private EngagementReadDao dao;
        private EngagementEngineService service;

        @BeforeEach
        void setUp() {
            EngagementEngineRepository engines = mock(EngagementEngineRepository.class);
            members = mock(EngagementMemberRepository.class);
            dao = mock(EngagementReadDao.class);
            service = new EngagementEngineService(engines, members, mock(EngagementPromptVersionRepository.class),
                    mock(EngagementTemplateProposalRepository.class), dao);
            when(engines.findByInstituteIdOrderByCreatedAtDesc(INST))
                    .thenReturn(List.of(engine("e1", "[{\"type\":\"AUDIENCE\",\"id\":\"aud-1\"}]")));
            when(dao.optedOutSubjects(INST)).thenReturn(List.of());
        }

        @Test
        void adLeadFirst() {
            when(dao.leadSourceType("r1")).thenReturn("META_LEAD_ADS");
            assertEquals(1, service.enrollNewLead(INST, "aud-1", "r1", null));
            verify(members).prioritiseNewLead(eq("e1"), eq("r1"), any());
        }

        @Test
        void importAndProspectKeepDefaultTier() {
            when(dao.leadSourceType("r2")).thenReturn("AUDIENCE_CAMPAIGN");
            when(dao.leadAddedByStaff("r2")).thenReturn(true);
            service.enrollNewLead(INST, "aud-1", "r2", null);
            when(dao.leadSourceType("r3")).thenReturn("LEAD_AGENT");
            service.enrollNewLead(INST, "aud-1", "r3", null);
            verify(members, never()).prioritiseNewLead(any(), any(), any());
            verify(members).enrollOrStamp(anyString(), eq("e1"), eq(INST), isNull(), eq("r2"), any(), anyString(), eq(0));
        }
    }

    // ── R4 ─────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("R4: the AI is told where the lead came from")
    class Origin {
        private EngagementReadDao dao;
        private ProfileDataPointProvider profile;

        @BeforeEach
        void setUp() {
            dao = mock(EngagementReadDao.class);
            profile = new ProfileDataPointProvider(dao);
            when(dao.leadCustomFieldsByResponseIds(anyList())).thenReturn(Map.of("r1", Map.of("Course", "NEET")));
        }

        private String line() {
            Subject s = Subject.builder().memberId("m1").userId("u1").audienceResponseId("r1").name("Asha").build();
            return profile.render(profile.fetch(FetchContext.builder().instituteId(INST).build(), List.of(s)).get("m1"));
        }

        @Test
        @DisplayName("a Meta ad lead: INBOUND, with its ad campaign and form answers")
        void inbound() {
            when(dao.leadSourceTypesByResponseIds(anyList())).thenReturn(Map.of("r1", "META_LEAD_ADS"));
            when(dao.leadOriginsByResponseIds(anyList())).thenReturn(Map.of("r1",
                    new String[]{null, "NEET Jan push", "Meta leads"}));
            String line = line();
            assertTrue(line.contains("ORIGIN: INBOUND, they contacted us through an ad form"), line);
            assertTrue(line.contains("(ad campaign: NEET Jan push)"), line);
            assertTrue(line.contains("| form: Course=NEET"), line);
        }

        @Test
        @DisplayName("a CSV import: IMPORTED, and its columns are imported data, never form answers")
        void imported() {
            when(dao.leadSourceTypesByResponseIds(anyList())).thenReturn(Map.of("r1", "AUDIENCE_CAMPAIGN"));
            when(dao.leadOriginsByResponseIds(anyList())).thenReturn(Map.of("r1",
                    new String[]{"admin-1", null, "Old list"}));
            String line = line();
            assertTrue(line.contains("ORIGIN: IMPORTED"), line);
            assertTrue(line.contains("imported data (the institute's list, not their words"), line);
            assertFalse(line.contains("| form:"), line);
            Subject s = Subject.builder().memberId("m1").userId("u1").audienceResponseId("r1").build();
            assertTrue(profile.fetch(FetchContext.builder().instituteId(INST).build(), List.of(s)).get("m1")
                    .has("formAnswers"), "template variables still read formAnswers");
        }

        @Test
        @DisplayName("the brain's rules name the ORIGIN")
        void brainRule() throws Exception {
            String src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(
                    "src/main/java/vacademy/io/admin_core_service/features/engagement/service/EngagementBrainClient.java")));
            assertTrue(src.contains("For one marked IMPORTED or unknown, never thank them for an enquiry"));
        }
    }

    // ── B6 ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("B6: the weekly cap skips sends known not to have landed; the breaker skips AI calls")
    void fairCaps() throws Exception {
        String cap = queryOf("countRecentActionsForSubject");
        assertTrue(cap.contains("a.status = 'FAILED' AND a.credits_refunded_at IS NULL"), cap);
        assertTrue(cap.contains("NOT LIKE 'Not delivered:%'"), cap);
        assertFalse(cap.contains("'SENT', 'DISPATCHING', 'FAILED', 'DONE'"), cap);
        assertTrue(queryOf("countUnbilledSentForInstitute").contains("<> 'AI_CALL'"));
        assertTrue(EngagementDeliveryCheckJob.reason("131049", "x").startsWith("Not delivered:"),
                "the cap matches the text WhatsApp failures are stored with");
    }

    // ── R7 ─────────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("R7: an evening enquiry gets one acknowledgement before 22:30")
    class Acknowledgement {
        private PolicyGate gate;
        private final EngagementEngine engine = engine("e1", "[]");

        @BeforeEach
        void setUp() {
            gate = new PolicyGate(mock(EngagementReadDao.class), mock(EngagementActionRepository.class));
            ReflectionTestUtils.setField(gate, "quietStartHour", 21);
            ReflectionTestUtils.setField(gate, "quietEndHour", 8);
            ReflectionTestUtils.setField(gate, "quietTimezone", "Asia/Kolkata");
            ReflectionTestUtils.setField(gate, "ackGraceMinutes", 90);
        }

        private Instant ist(int h, int m) {
            return ZonedDateTime.of(2026, 12, 24, h, m, 0, 0, IST).toInstant();
        }

        @Test
        void window() {
            assertTrue(gate.acknowledgementAllowedAt(engine, ist(21, 0)));
            assertTrue(gate.acknowledgementAllowedAt(engine, ist(22, 29)));
            assertFalse(gate.acknowledgementAllowedAt(engine, ist(22, 30)));
            assertFalse(gate.acknowledgementAllowedAt(engine, ist(2, 0)));
            engine.setQuietHours("{\"startHour\":20,\"endHour\":9}");
            assertFalse(gate.acknowledgementAllowedAt(engine, ist(21, 15)), "the engine's own quiet hours still hold");
            ReflectionTestUtils.setField(gate, "ackGraceMinutes", 0);
            engine.setQuietHours("{}");
            assertFalse(gate.acknowledgementAllowedAt(engine, ist(21, 15)), "0 turns it off");
        }

        @Test
        void decisionOnlyForFreshInboundMessages() {
            EngagementDecisionService service = new EngagementDecisionService(mock(DataPointRegistry.class),
                    mock(ContactResolver.class), gate, mock(EngagementBrainClient.class),
                    mock(EngagementMemberRepository.class), mock(EngagementActionRepository.class),
                    mock(EngagementPromptVersionRepository.class), mock(EngagementTemplateProposalRepository.class));
            EngagementReadDao dao = mock(EngagementReadDao.class);
            ReflectionTestUtils.setField(service, "readDao", dao);
            Instant at = ist(21, 20);
            when(dao.leadArrival("ar1")).thenReturn(
                    new EngagementReadDao.LeadArrival("META_LEAD_ADS", false, at.minusSeconds(600)));
            EngagementMember m = member();
            assertTrue(service.eveningAcknowledgement(engine, m, PolicyGate.SendTiming.ANYTIME, "WHATSAPP", at, at));
            assertFalse(service.eveningAcknowledgement(engine, m, PolicyGate.SendTiming.ANYTIME, "AI_CALL", at, at),
                    "never a call");
            EngagementActionRepository acts = (EngagementActionRepository) ReflectionTestUtils.getField(service, "actionRepository");
            when(acts.countTouches(m.getId())).thenReturn(1L);
            assertFalse(service.eveningAcknowledgement(engine, m, PolicyGate.SendTiming.ANYTIME, "WHATSAPP", at, at),
                    "only before the first touch");
            when(acts.countTouches(m.getId())).thenReturn(0L);
            assertFalse(service.eveningAcknowledgement(engine, m, PolicyGate.SendTiming.PLANNED, "EMAIL", at, at),
                    "only the first touch");
            assertFalse(service.eveningAcknowledgement(engine, m, PolicyGate.SendTiming.ANYTIME, "EMAIL", at,
                    at.plus(java.time.Duration.ofHours(1))), "the enquiry must be fresh");
            when(dao.leadArrival("ar1")).thenReturn(
                    new EngagementReadDao.LeadArrival("AUDIENCE_CAMPAIGN", true, at.minusSeconds(60)));
            assertFalse(service.eveningAcknowledgement(engine, m, PolicyGate.SendTiming.ANYTIME, "EMAIL", at, at),
                    "an import is not an enquiry");
        }

        @Test
        void dispatchReadsTheMarker() {
            EngagementAction a = new EngagementAction();
            a.setVariablesJson("{\"_ack\":\"1\",\"name\":\"Asha\"}");
            assertTrue(EngagementDispatchJob.isAcknowledgement(a));
            a.setVariablesJson("{\"name\":\"_ack\"}");
            assertFalse(EngagementDispatchJob.isAcknowledgement(a));
        }
    }
}
