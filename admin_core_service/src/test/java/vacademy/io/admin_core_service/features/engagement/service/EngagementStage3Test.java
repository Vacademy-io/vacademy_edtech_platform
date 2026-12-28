package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementPromptVersion;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementTemplateProposal;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementPromptVersionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementTemplateProposalRepository;
import vacademy.io.admin_core_service.features.engagement.spi.DataPointProvider;
import vacademy.io.admin_core_service.features.engagement.spi.DataPointRegistry;
import vacademy.io.admin_core_service.features.engagement.spi.Subject;
import vacademy.io.admin_core_service.features.engagement.templates.TemplateVariableSources;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Stage 3 of the engagement plan: the outreach messages themselves. */
class EngagementStage3Test {

    private static final String INST = "inst-1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String s) {
        try {
            return JSON.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ── Q7: language ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("Q7: the language a person writes in")
    class Language {
        @Test
        @DisplayName("Hinglish, Hindi, English, other scripts; too short to tell is null")
        void detect() {
            assertEquals("hinglish", LeadLanguage.detect("details bhejo"));
            assertEquals("hinglish", LeadLanguage.detect("Sir fees kitni hai?"));
            assertEquals("hi", LeadLanguage.detect("कृपया विवरण भेजें"));
            assertEquals("en", LeadLanguage.detect("Please send the course details"));
            assertEquals("ta", LeadLanguage.detect("விவரங்களை அனுப்பவும்"));
            assertEquals("bn", LeadLanguage.detect("বিস্তারিত পাঠান"));
            assertNull(LeadLanguage.detect("ok"));
            assertNull(LeadLanguage.detect("9876543210"));
            assertNull(LeadLanguage.detect("Rahul Sharma"));
            assertEquals("hinglish", LeadLanguage.detect("Main interested hoon"));
        }

        @Test
        @DisplayName("a short reply or a button says nothing about language: it never switches a lead to English")
        void shortRepliesAreNoSignal() {
            for (String s : List.of("Yes", "no", "ok thanks", "Thank you", "Interested", "yes please")) {
                assertNull(LeadLanguage.detect(s), s);
            }
            assertNull(LeadLanguage.detect("مرحبا أريد التفاصيل"), "Arabic script: no language we can name for sure");
        }

        @Test
        @DisplayName("a quoted email below the answer is not read as their words")
        void quotedEmailIgnored() {
            String reply = "haan ji details bhejo\n\nOn Mon, 21 Dec 2026 at 10:00, Admissions <a@b.in> wrote:\n"
                    + "> Please find the course details and the fee structure below.";
            assertEquals("hinglish", LeadLanguage.detect(reply));
        }

        @Test
        @DisplayName("the template language that fits: hi for Hindi and Marathi, none for Tamil")
        void templateLanguage() {
            assertEquals("hi", LeadLanguage.templateLanguage("hi"));
            assertEquals("hi", LeadLanguage.templateLanguage("mr"));
            assertEquals("hinglish", LeadLanguage.templateLanguage("hinglish"));
            assertNull(LeadLanguage.templateLanguage("ta"));
        }

        @Test
        @DisplayName("templates in their language are offered when there are any, all of them otherwise")
        void templatesForLanguage() {
            var en = new EngagementBrainClient.TemplateOption("welcome_en", "Hi {{1}}", List.of("name"), "en");
            var hi = new EngagementBrainClient.TemplateOption("welcome_hi", "नमस्ते {{1}}", List.of("name"), "hi");
            List<EngagementBrainClient.TemplateOption> all = List.of(en, hi);
            assertEquals(List.of(hi), EngagementDecisionService.templatesForLanguage(all, "hi"));
            assertEquals(List.of(en), EngagementDecisionService.templatesForLanguage(all, "en"));
            assertSame(all, EngagementDecisionService.templatesForLanguage(all, "hinglish"), "none in Hinglish: all");
            assertSame(all, EngagementDecisionService.templatesForLanguage(all, "ta"));
            assertSame(all, EngagementDecisionService.templatesForLanguage(all, null));
        }

        @Test
        @DisplayName("the reply brain answers in their language; the engine's only when the reply does not show it")
        void replyLanguage() {
            assertTrue(EngagementReplyBrain.replyLanguage("en", "hinglish").startsWith("in Hinglish"));
            String unknown = EngagementReplyBrain.replyLanguage("hi", null);
            assertTrue(unknown.contains("the language and script the person wrote in") && unknown.contains("Hindi"));
        }
    }

    // ── Q9: time zone ─────────────────────────────────────────────────────

    @Nested
    @DisplayName("Q9/B9: quiet hours in the person's zone, else the institute's")
    class TimeZones {
        @Test
        @DisplayName("the zone of an international number; none for a bare number or a multi-zone country")
        void forPhone() {
            assertEquals(ZoneId.of("Europe/London"), LeadTimeZones.forPhone("+44 7700 900123"));
            assertEquals(ZoneId.of("Asia/Kolkata"), LeadTimeZones.forPhone("919876543210"));
            assertEquals(ZoneId.of("Asia/Dubai"), LeadTimeZones.forPhone("00971 50 123 4567"));
            assertEquals(ZoneId.of("Asia/Kathmandu"), LeadTimeZones.forPhone("+977 9801234567"));
            assertNull(LeadTimeZones.forPhone("9876543210"), "no country code: the institute's zone");
            assertNull(LeadTimeZones.forPhone("09876543210"), "a trunk 0 is not a country code");
            assertNull(LeadTimeZones.forPhone("+1 415 555 0100"), "+1 spans several zones");
            assertNull(LeadTimeZones.forPhone("+61 412 345 678"), "+61 spans several zones");
            assertNull(LeadTimeZones.forPhone(null));
        }

        private PolicyGate gate() {
            PolicyGate gate = new PolicyGate(mock(EngagementReadDao.class), mock(EngagementActionRepository.class));
            ReflectionTestUtils.setField(gate, "quietStartHour", 21);
            ReflectionTestUtils.setField(gate, "quietEndHour", 8);
            ReflectionTestUtils.setField(gate, "quietTimezone", "Asia/Kolkata");
            return gate;
        }

        private EngagementEngine engine() {
            EngagementEngine e = new EngagementEngine();
            e.setId("e1");
            e.setInstituteId(INST);
            e.setQuietHours("{}");
            return e;
        }

        @Test
        @DisplayName("a London lead at 23:00 London waits for 08:00 London, though it is 04:30 in India")
        void londonNight() {
            Instant elevenPmLondon = ZonedDateTime.of(2026, 12, 21, 23, 0, 0, 0, ZoneId.of("Europe/London")).toInstant();
            Instant slot = gate().scheduleSend(engine(), elevenPmLondon, PolicyGate.SendTiming.ANYTIME,
                    ZoneId.of("Europe/London"));
            assertEquals(ZonedDateTime.of(2026, 12, 22, 8, 0, 0, 0, ZoneId.of("Europe/London")).toInstant(), slot);
        }

        @Test
        @DisplayName("a London lead at 15:00 London (20:30 in India) is messaged now")
        void londonAfternoon() {
            Instant threePmLondon = ZonedDateTime.of(2026, 12, 21, 15, 0, 0, 0, ZoneId.of("Europe/London")).toInstant();
            assertEquals(threePmLondon, gate().scheduleSend(engine(), threePmLondon, PolicyGate.SendTiming.ANYTIME,
                    ZoneId.of("Europe/London")));
        }

        @Test
        @DisplayName("B9: with no zone for the lead, the institute's own zone sets the floor")
        void instituteZone() {
            PolicyGate gate = gate();
            InstituteTimezoneService tz = mock(InstituteTimezoneService.class);
            when(tz.getTimezoneId(INST)).thenReturn("Asia/Dubai");
            ReflectionTestUtils.setField(gate, "instituteTimezones", tz);
            assertEquals(ZoneId.of("Asia/Dubai"), gate.floorZone(INST, null));
            Instant tenPmDubai = ZonedDateTime.of(2026, 12, 21, 22, 0, 0, 0, ZoneId.of("Asia/Dubai")).toInstant();
            assertEquals(ZonedDateTime.of(2026, 12, 22, 8, 0, 0, 0, ZoneId.of("Asia/Dubai")).toInstant(),
                    gate.clampToAllowedWindow(engine(), tenPmDubai));
            assertEquals(ZoneId.of("Europe/London"), gate.floorZone(INST, ZoneId.of("Europe/London")),
                    "the lead's own zone wins");
        }

        @Test
        @DisplayName("the brain reads the person's local time")
        void localTimeLine() {
            Instant now = Instant.parse("2026-12-26T16:00:00Z");
            String line = EngagementDecisionService.localTimeLine(now, ZoneId.of("Asia/Kolkata"), false);
            assertTrue(line.contains("Sat 26 Dec 2026, 21:30") && line.contains("at the institute"), line);
            assertNull(EngagementDecisionService.localTimeLine(now, null, false));
        }

        @Test
        @DisplayName("the zone the decision remembered is the one the dispatch job uses")
        void rememberedZone() {
            EngagementMember m = new EngagementMember();
            m.setMemoryJson("{\"tz\":\"Europe/London\"}");
            assertEquals(ZoneId.of("Europe/London"), EngagementDecisionService.rememberedZone(m));
            m.setMemoryJson("{\"tz\":null}");
            assertNull(EngagementDecisionService.rememberedZone(m));
            m.setMemoryJson("{\"tz\":\"Not/AZone\"}");
            assertNull(EngagementDecisionService.rememberedZone(m));
        }
    }

    // ── Q5: template variables ────────────────────────────────────────────

    @Nested
    @DisplayName("Q5: a template variable comes from its declared source first")
    class TemplateVariables {
        private final Map<String, JsonNode> payloads = Map.of("profile",
                json("{\"name\":\"Priya Verma\",\"formAnswers\":{\"City\":\"Pune\"}}"));
        private static final String BRIEF = "Book a demo at https://school.in/demo";

        @Test
        @DisplayName("a variable from the person's data ignores the model's value")
        void declaredSourceWins() {
            assertEquals("Priya", TemplateVariableSources.forSend("name", "Priya ji from Mumbai",
                    Map.of("name", "profile.firstName"), payloads, BRIEF));
            assertNull(TemplateVariableSources.forSend("course", "Made up course",
                    Map.of("course", "form.Course"), payloads, BRIEF), "no data: no value, never the model's");
        }

        @Test
        @DisplayName("an ai variable takes the model's text, never a link")
        void aiVariable() {
            Map<String, String> src = Map.of("line", "ai");
            assertEquals("Your city has a new batch.", TemplateVariableSources.forSend("line",
                    "Your city has a new batch.", src, payloads, BRIEF));
            assertNull(TemplateVariableSources.forSend("line", "See evil.example.com now", src, payloads, BRIEF));
        }

        @Test
        @DisplayName("no declared source: the person's data first, then the model's text, a link only from the brief")
        void undeclared() {
            assertEquals("Pune", TemplateVariableSources.forSend("city", "Mumbai", Map.of(), payloads, BRIEF));
            assertEquals("https://school.in/demo", TemplateVariableSources.forSend("demo_link",
                    "https://school.in/demo", Map.of(), payloads, BRIEF));
            assertNull(TemplateVariableSources.forSend("demo_link", "https://other.in/x", Map.of(), payloads, BRIEF));
            assertNull(TemplateVariableSources.forSend("offer", "Visit https://school.in/demo", Map.of(), payloads, BRIEF),
                    "a link in a text variable");
            assertEquals("a short line", TemplateVariableSources.forSend("offer", "a short line", Map.of(), payloads, BRIEF));
        }

        @Test
        @DisplayName("WhatsApp: the model's values keyed by position still count; the first missing one is named")
        void resolveForWhatsApp() {
            var t = new EngagementBrainClient.TemplateOption("welcome", "Hi {{1}}, {{2}}", List.of("name", "line"), "en",
                    Map.of("name", "profile.name", "line", "ai"));
            Map<String, String> out = new LinkedHashMap<>();
            assertNull(EngagementDecisionService.resolveTemplateVariables(t,
                    Map.of("1", "Dear friend", "2", "A seat is open."), payloads, BRIEF, out));
            assertEquals(Map.of("name", "Priya Verma", "line", "A seat is open."), out);

            Map<String, String> none = new LinkedHashMap<>();
            String why = EngagementDecisionService.resolveTemplateVariables(t, Map.of(), Map.of(), BRIEF, none);
            assertTrue(why.contains("'name'"), why);
        }
    }

    // ── Q4: last sends ────────────────────────────────────────────────────

    @Test
    @DisplayName("Q4: the brain sees our last messages, newest first, short, with whether they replied after")
    void lastSends() {
        EngagementAction a = new EngagementAction();
        a.setChannel("EMAIL");
        a.setDispatchedAt(Instant.parse("2026-12-20T05:00:00Z"));
        a.setVariablesJson("{\"_subject\":\"Your demo slot\"}");
        a.setSentBody("x".repeat(500));
        EngagementAction b = new EngagementAction();
        b.setChannel("WHATSAPP");
        b.setTemplateName("first_touch");
        b.setDispatchedAt(Instant.parse("2026-12-18T05:00:00Z"));
        b.setSentBody("Hi Priya");
        String out = EngagementDecisionService.renderLastSends(List.of(a, b), Instant.parse("2026-12-19T00:00:00Z"));
        assertTrue(out.startsWith("OUR LAST MESSAGES TO THEM"), out);
        assertTrue(out.contains("subject=\"Your demo slot\""), out);
        assertTrue(out.contains("template=first_touch") && out.contains("(they replied after this)"), out);
        assertFalse(out.contains("x".repeat(201)), "bodies are cut to 200 characters");
        assertNull(EngagementDecisionService.renderLastSends(List.of(), null));
    }

    // ── Decisions: Q4, Q6, Q7, Q10 together ───────────────────────────────

    @Nested
    @DisplayName("Decisions: language, last sends, channels that cannot reach them, campaigns")
    class Decisions {
        private EngagementBrainClient brain;
        private EngagementActionRepository actions;
        private EngagementMemberRepository members;
        private EngagementCoordinationService coordination;
        private EngagementDecisionService service;
        private EngagementMember member;
        private EngagementEngine engine;
        private DataPointRegistry registry;
        private DataPointProvider ledger;

        @BeforeEach
        void setUp() {
            registry = mock(DataPointRegistry.class);
            ContactResolver contacts = mock(ContactResolver.class);
            PolicyGate gate = mock(PolicyGate.class);
            brain = mock(EngagementBrainClient.class);
            members = mock(EngagementMemberRepository.class);
            actions = mock(EngagementActionRepository.class);
            coordination = mock(EngagementCoordinationService.class);
            EngagementPromptVersionRepository prompts = mock(EngagementPromptVersionRepository.class);
            service = new EngagementDecisionService(registry, contacts, gate, brain, members, actions, prompts,
                    mock(EngagementTemplateProposalRepository.class));
            ReflectionTestUtils.setField(service, "coordination", coordination);
            ReflectionTestUtils.setField(service, "taskExpireHours", 72);
            ReflectionTestUtils.setField(service, "maxScheduleHours", 168);
            ReflectionTestUtils.setField(service, "defaultFirstN", 5);
            engine = new EngagementEngine();
            engine.setId("e1");
            engine.setInstituteId(INST);
            engine.setName("Engine");
            engine.setStatus("ACTIVE");
            engine.setCadenceHours(72);
            engine.setAudience("[{\"type\":\"AUDIENCE\",\"id\":\"list-1\"}]");
            engine.setChannels("{\"EMAIL\":{\"enabled\":true},\"WHATSAPP\":{\"enabled\":true}}");
            engine.setQuietHours("{}");
            engine.setDataPoints("[]");
            engine.setAutoSendKilled(false);
            EngagementPromptVersion prompt = new EngagementPromptVersion();
            prompt.setId("p1");
            prompt.setCompiledText("Nurture.");
            when(prompts.findTopByEngineIdAndStatusOrderByVersionDesc("e1", "ACTIVE")).thenReturn(Optional.of(prompt));
            member = new EngagementMember();
            member.setId("m1");
            member.setEngineId("e1");
            member.setInstituteId(INST);
            member.setUserId("u1");
            member.setStatus("ACTIVE");
            member.setNextActionAt(Instant.now());
            when(members.findById("m1")).thenAnswer(inv -> Optional.of(member));
            when(contacts.resolve(anyList())).thenReturn(List.of(Subject.builder().memberId("m1")
                    .phone("+44 7700 900123").email("lead@test.local").build()));
            ledger = mock(DataPointProvider.class);
            when(ledger.key()).thenReturn("ledger");
            when(ledger.render(any())).thenReturn("LEDGER");
            ledgerReply(null);
            when(gate.optedOutUserIds(anyString(), anyList())).thenReturn(Set.of());
            when(gate.preDecision(any(), any())).thenReturn(PolicyGate.Verdict.PROCEED);
            when(gate.scheduleSend(any(), any(), any(), any())).thenAnswer(inv -> inv.getArgument(1));
            when(coordination.forCohort(anyString(), anyList(), any(), any())).thenReturn(Map.of());
            when(brain.decide(any(), anyString(), any(), any(), any(), any())).thenReturn(
                    new EngagementBrainClient.Decision("NO_OP", null, null, null, null, null, "wait", 0, null, null, null, null));
        }

        private void ledgerReply(String text) {
            String payload = text == null ? "{\"whatsapp\":{\"lastSentAt\":\"2026-12-20T05:00:00Z\"}}"
                    : "{\"whatsapp\":{\"lastSentAt\":\"2026-12-20T05:00:00Z\",\"lastReplyAt\":\"2026-12-20T06:00:00Z\","
                      + "\"lastReplyText\":\"" + text + "\"}}";
            when(registry.hydrate(any(), anyList(), anyList())).thenReturn(new DataPointRegistry.CohortBundle(
                    List.of(ledger), Map.of("ledger", Map.of("m1", json(payload)))));
        }

        @Test
        @DisplayName("Q7: a Hinglish reply is remembered and the brain is told to write Hinglish")
        void hinglishRemembered() {
            ledgerReply("details bhejo");
            service.decideCohort(engine, List.of(member));
            verify(members).setMemoryFact(eq("m1"), eq("{lang}"), eq("\"hinglish\""), any());
            verify(brain).decide(any(), anyString(), argThat(b -> b.containsKey("leadLanguage")
                    && b.get("leadLanguage").contains("Hinglish")), any(), any(), any());
        }

        @Test
        @DisplayName("Q9: the zone from a +44 number is remembered for the dispatch job")
        void zoneRemembered() {
            service.decideCohort(engine, List.of(member));
            verify(members).setMemoryFact(eq("m1"), eq("{tz}"), eq("\"Europe/London\""), any());
            verify(brain).decide(any(), anyString(), argThat(b -> b.containsKey("localTime")
                    && b.get("localTime").contains("Europe/London")), any(), any(), any());
        }

        @Test
        @DisplayName("Q4: our last sends reach the brain")
        void lastSendsReachTheBrain() {
            EngagementAction sent = new EngagementAction();
            sent.setChannel("EMAIL");
            sent.setDispatchedAt(Instant.parse("2026-12-20T05:00:00Z"));
            sent.setSentBody("Hello Priya, a seat is open.");
            when(actions.findTop5ByMemberIdAndStatusOrderByDispatchedAtDesc("m1", "SENT")).thenReturn(List.of(sent));
            service.decideCohort(engine, List.of(member));
            verify(brain).decide(any(), anyString(), argThat(b -> b.containsKey("ourLastSends")
                    && b.get("ourLastSends").contains("a seat is open")), any(), any(), any());
        }

        @Test
        @DisplayName("Q6: email marked unreachable (unsubscribed) is not offered; WhatsApp still is")
        void unreachableChannelDropped() {
            member.setMemoryJson("{\"unreachable\":{\"EMAIL\":{\"why\":\"unsubscribed\",\"at\":\""
                    + Instant.now().minus(Duration.ofDays(1)) + "\"}}}");
            service.decideCohort(engine, List.of(member));
            verify(brain).decide(any(), anyString(), any(), any(), argThat(ch -> ch.equals(Set.of("WHATSAPP"))), any());
        }

        @Test
        @DisplayName("Q6: a mark older than 30 days is tried again")
        void oldMarkExpires() {
            member.setMemoryJson("{\"unreachable\":{\"EMAIL\":{\"why\":\"unsubscribed\",\"at\":\""
                    + Instant.now().minus(Duration.ofDays(31)) + "\"}}}");
            service.decideCohort(engine, List.of(member));
            verify(brain).decide(any(), anyString(), any(), any(), argThat(ch -> ch.contains("EMAIL")), any());
        }

        @Test
        @DisplayName("Q6: no channel left: no LLM, a note, and a look in 7 days")
        void noChannelLeft() {
            String at = Instant.now().minus(Duration.ofDays(1)).toString();
            member.setMemoryJson("{\"unreachable\":{\"EMAIL\":{\"at\":\"" + at + "\"},\"WHATSAPP\":{\"at\":\"" + at + "\"}}}");
            service.decideCohort(engine, List.of(member));
            verify(brain, never()).decide(any(), anyString(), any(), any(), any(), any());
            verify(actions).save(argThat(a -> EngagementDecisionService.NO_CHANNEL_LEFT_NOTE.equals(a.getRationale())));
        }

        @Test
        @DisplayName("Q10: a campaign reached them 2 hours ago: the engine waits until a day after it, no LLM")
        void campaignToday() {
            Instant campaign = Instant.now().minus(Duration.ofHours(2));
            when(coordination.forCohort(anyString(), anyList(), any(), any())).thenReturn(Map.of("m1",
                    new EngagementCoordinationService.Verdict(false, null, 1, campaign)));
            when(actions.countTouches("m1")).thenReturn(2L);
            service.decideCohort(engine, List.of(member));
            verify(members).recordGateSleep(eq("m1"), any(), any(), eq(campaign.plus(Duration.ofHours(24))));
            verify(brain, never()).decide(any(), anyString(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("Q10: a first touch (a new enquiry) is never delayed by a campaign")
        void firstTouchNotDelayed() {
            when(coordination.forCohort(anyString(), anyList(), any(), any())).thenReturn(Map.of("m1",
                    new EngagementCoordinationService.Verdict(false, null, 1, Instant.now().minus(Duration.ofHours(2)))));
            service.decideCohort(engine, List.of(member));
            verify(brain).decide(any(), anyString(), any(), any(), any(), any());
        }
    }

    @Test
    @DisplayName("Q10: the coordination verdict drops a campaign older than a day")
    void otherSendWindow() throws Exception {
        EngagementCoordinationDao dao = mock(EngagementCoordinationDao.class);
        EngagementCoordinationService coordination = new EngagementCoordinationService(dao);
        when(dao.aiCallCounts(anyString(), anyList(), any())).thenReturn(Map.of());
        when(dao.leadsWithFollowupDue(anyString(), anyList(), any(), any())).thenReturn(Set.of());
        when(dao.doNotAutomate(anyString(), anyList())).thenReturn(Set.of());
        DataPointProvider ledger = mock(DataPointProvider.class);
        when(ledger.key()).thenReturn("ledger");
        Instant now = Instant.parse("2026-12-26T10:00:00Z");
        EngagementMember fresh = new EngagementMember();
        fresh.setId("m1");
        EngagementMember old = new EngagementMember();
        old.setId("m2");
        var bundle = new DataPointRegistry.CohortBundle(List.of(ledger), Map.of("ledger", Map.of(
                "m1", json("{\"contact\":{\"touches\":1,\"lastOtherSentAt\":\"2026-12-26T06:00:00Z\"}}"),
                "m2", json("{\"contact\":{\"touches\":1,\"lastOtherSentAt\":\"2026-12-24T06:00:00Z\"}}"))));
        var verdicts = coordination.forCohort(INST, List.of(fresh, old), bundle, now);
        assertEquals(Instant.parse("2026-12-26T06:00:00Z"), verdicts.get("m1").otherSentAt());
        assertNull(EngagementCoordinationService.of(verdicts, "m2").otherSentAt());
    }

    // ── Q6 / Q8: what a send that did not go means ────────────────────────

    @Nested
    @DisplayName("Q6: a definite \"not sent\" from the provider")
    class NotAccepted {
        private final Instant now = Instant.parse("2026-12-26T10:00:00Z");

        @Test
        @DisplayName("throttled, capped or out of credits: try again later")
        void later() {
            var throttled = EngagementDispatcher.notAccepted("email", "QUEUED", "Rate limited", null, now);
            assertInstanceOf(EngagementDispatcher.SendLaterException.class, throttled);
            assertEquals(now.plus(EngagementDispatcher.THROTTLE_RETRY), ((EngagementDispatcher.SendLaterException) throttled).retryAt);
            assertInstanceOf(EngagementDispatcher.SendLaterException.class,
                    EngagementDispatcher.notAccepted("email", "CAPPED", null, null, now));
            assertInstanceOf(EngagementDispatcher.SendLaterException.class,
                    EngagementDispatcher.notAccepted("email", "BLOCKED_NO_CREDITS", null, "INSUFFICIENT_CREDITS", now));
            assertInstanceOf(EngagementDispatcher.SendLaterException.class,
                    EngagementDispatcher.notAccepted("whatsapp", "FAILED", "(#130429) Rate limit hit", null, now));
        }

        @Test
        @DisplayName("unsubscribed, STOP or a blocked address: that channel cannot reach them")
        void unreachable() {
            var unsub = EngagementDispatcher.notAccepted("email", "SKIPPED_UNSUBSCRIBED", null, null, now);
            assertInstanceOf(EngagementDispatcher.NotReachableException.class, unsub);
            assertEquals("EMAIL", ((EngagementDispatcher.NotReachableException) unsub).channel);
            var stop = EngagementDispatcher.notAccepted("whatsapp", "SKIPPED_OPT_OUT", null, null, now);
            assertEquals("WHATSAPP", ((EngagementDispatcher.NotReachableException) stop).channel);
            assertInstanceOf(EngagementDispatcher.NotReachableException.class,
                    EngagementDispatcher.notAccepted("email", "SKIPPED_BLOCKED", null, null, now));
        }

        @Test
        @DisplayName("Q8: a template counts as stopped only when no version is live and one was paused, retired or replaced")
        void templateStopped() {
            assertFalse(EngagementDispatcher.templateStopped(List.of()), "not the engine's own template (AI-call rules)");
            assertFalse(EngagementDispatcher.templateStopped(List.of("META_APPROVED", "SUPERSEDED")));
            assertTrue(EngagementDispatcher.templateStopped(List.of("META_DISABLED")));
            assertTrue(EngagementDispatcher.templateStopped(List.of("WITHDRAWN")));
            assertFalse(EngagementDispatcher.templateStopped(List.of("META_PENDING")));
        }

        @Test
        @DisplayName("an unknown failure stays unknown (FAILED: it may have gone)")
        void unknown() {
            assertNull(EngagementDispatcher.notAccepted("whatsapp", "FAILED", "(#132000) params mismatch", null, now));
            assertNull(EngagementDispatcher.notAccepted("email", null, "boom", null, now));
        }
    }

    @Nested
    @DisplayName("Q8: a template that stops")
    class TemplateStops {
        @Test
        @DisplayName("retiring a live template cancels its open messages and wakes their people")
        void retireCancels() {
            EngagementTemplateProposalRepository proposals = mock(EngagementTemplateProposalRepository.class);
            EngagementActionRepository actions = mock(EngagementActionRepository.class);
            EngagementMemberRepository members = mock(EngagementMemberRepository.class);
            EngagementTemplateProposalService service = new EngagementTemplateProposalService(proposals,
                    mock(vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository.class),
                    mock(EngagementPromptVersionRepository.class), mock(EngagementTemplateAdvisor.class),
                    mock(vacademy.io.admin_core_service.features.engagement.client.EngagementInternalClients.class));
            ReflectionTestUtils.setField(service, "actionRepository", actions);
            ReflectionTestUtils.setField(service, "memberRepository", members);
            EngagementTemplateProposal p = new EngagementTemplateProposal();
            p.setId("t1");
            p.setEngineId("e1");
            p.setInstituteId(INST);
            p.setName("first_touch");
            when(proposals.withdraw(eq("t1"), eq(INST), any())).thenReturn(0);
            when(proposals.retireLive(eq("t1"), eq(INST), any())).thenReturn(1);
            when(proposals.findByIdAndInstituteId("t1", INST)).thenReturn(Optional.of(p));
            when(actions.membersWithOpenTemplate("e1", "first_touch")).thenReturn(List.of("m1", "m2"));
            service.withdraw("t1", INST);
            verify(actions).expireOpenWithTemplate(eq("e1"), eq("first_touch"), argThat(r -> r.contains("retired")), any());
            verify(members).wake(eq(List.of("m1", "m2")), any(), any(), eq(EngagementWakeService.TEMPLATE_RETIRED),
                    eq(false), eq(false));
        }

        @Test
        @DisplayName("the cancel touches only open WhatsApp messages and drafts on that template")
        void cancelQuery() throws Exception {
            String q = EngagementActionRepository.class.getMethod("expireOpenWithTemplate", String.class, String.class,
                    String.class, Instant.class).getAnnotation(Query.class).value();
            assertTrue(q.contains("status = 'OPEN'") && q.contains("kind IN ('SEND', 'TASK')")
                    && q.contains("channel = 'WHATSAPP'") && q.contains("template_name = :templateName"), q);
        }
    }
}
