package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.agent.service.LLMService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAsset;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementPromptVersion;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementPromptVersionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Stage 4 of the engagement plan: replies answered automatically, on email and WhatsApp. */
class EngagementStage4Test {

    private static final String INST = "inst-1";
    private static final ObjectMapper JSON = new ObjectMapper();

    // ── E5: misreads ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("E5: misreads")
    class Misreads {
        @Test
        @DisplayName("a number is not a refusal; a Hindi refusal needs its verb")
        void callRefusal() {
            assertTrue(EngagementReplyResponder.isCallRequest("my no is 9876543210, call me"));
            assertTrue(EngagementReplyResponder.isCallRequest("aapka number nahi lag raha, call karo"));
            assertTrue(EngagementReplyResponder.isCallRequest("phone nahi lag raha, please call me"));
            assertFalse(EngagementReplyResponder.isCallRequest("call mat karo, call me never"));
            assertTrue(EngagementReplyResponder.NO_CALL.matcher("call mat karo").find());
            assertTrue(EngagementReplyResponder.NO_CALL.matcher("phone nahi karna").find());
            assertTrue(EngagementReplyResponder.NO_CALL.matcher("please don't call me").find());
            assertTrue(EngagementReplyResponder.NO_CALL.matcher("no calls please").find());
            assertTrue(EngagementReplyResponder.isCallRequest("No problem, call me at 5"));
            assertTrue(EngagementReplyResponder.isCallRequest("Not sure yet, please call me"));
            assertTrue(EngagementReplyResponder.NO_CALL.matcher("do not call me again").find());
        }

        @Test
        @DisplayName("\"we are\" from a person is not an away message; a real one still is")
        void businessAutoReply() {
            assertFalse(EngagementAutomatedReply.isAutomated("Thanks for your message, we are interested in a demo next week"));
            assertFalse(EngagementAutomatedReply.isAutomated("Thank you for your message. We will discuss with our principal."));
            assertTrue(EngagementAutomatedReply.isAutomated("Thank you for contacting us! We will get back to you shortly."));
            assertTrue(EngagementAutomatedReply.isAutomated("Thanks for your message. We are currently unavailable."));
        }
    }

    // ── F1: money ─────────────────────────────────────────────────────────

    @Nested
    @DisplayName("F1: pricing is answered, money trouble goes to a person")
    class Money {
        @Test
        @DisplayName("a pricing question is not a person's; a refund, a discount or a failed payment is")
        void split() {
            assertFalse(EngagementReplyResponder.NEEDS_A_PERSON.matcher("What are the fees for the NEET batch?").find());
            assertFalse(EngagementReplyResponder.NEEDS_A_PERSON.matcher("price kitna hai?").find());
            assertTrue(EngagementReplyResponder.NEEDS_A_PERSON.matcher("I want a refund").find());
            assertTrue(EngagementReplyResponder.NEEDS_A_PERSON.matcher("can you give a discount?").find());
            assertTrue(EngagementReplyResponder.NEEDS_A_PERSON.matcher("my payment failed twice").find());
            assertTrue(EngagementReplyResponder.NEEDS_A_PERSON.matcher("paise kat gaye but no access").find());
        }

        @Test
        @DisplayName("a quoted price must be in the brief or the price sheet, whatever its format")
        void groundedPrice() {
            String brief = "Plans: Starter ₹4,999 per year; Pro Rs. 12000 per year.";
            assertNull(EngagementReplyResponder.unknownPrice("The Starter plan is Rs 4999/- a year.", brief));
            assertNull(EngagementReplyResponder.unknownPrice("Pro is ₹12,000 per year.", brief));
            assertTrue(EngagementReplyResponder.unknownPrice("It costs ₹5,999 now.", brief).contains("5,999"));
            assertNull(EngagementReplyResponder.unknownPrice("Our batch starts on 12 Jan.", brief), "a date is not a price");
            assertEquals("fee is 7500", EngagementReplyResponder.unknownPrice("The fee is 7500 per year.", brief));
            assertEquals("$499", EngagementReplyResponder.unknownPrice("It is $499.", brief));
            assertNull(EngagementReplyResponder.unknownPrice("It is about 1.5 lakh.", "Full course ₹1,50,000."));
            assertNull(EngagementReplyResponder.unknownPrice("Starter is 5k.", "Starter Rs 5000"));
        }

        @Test
        @DisplayName("an asset's title or description grounds a price too")
        void assetGrounds() {
            EngagementAsset sheet = new EngagementAsset();
            sheet.setTitle("Price list 2027");
            sheet.setDescription("Starter 4999, Pro 12000");
            sheet.setUrl("https://cdn.example.com/prices.pdf");
            String ground = EngagementReplyResponder.groundTruth("Brief without prices.", List.of(sheet));
            assertNull(EngagementReplyResponder.unknownPrice("Starter is ₹4,999.", ground));
        }
    }

    // ── E2 / O2: interest ─────────────────────────────────────────────────

    private static EngagementReplyBrain.ReplyDecision decision(String action, String reply, String label, double confidence) {
        return new EngagementReplyBrain.ReplyDecision(action, reply, "why", null, List.of(), null, null, label, confidence);
    }

    @Test
    @DisplayName("E2/O2: the AI's label decides interest; a stop or dispute never does; the words are the safety net")
    void interest() {
        assertTrue(EngagementReplyResponder.interested("ok", decision("ANSWER", "x", "wants_pricing", 0.9)));
        assertFalse(EngagementReplyResponder.interested("ok thanks", decision("ANSWER", "x", "question", 0.9)));
        assertFalse(EngagementReplyResponder.interested("I want a refund of the fees", decision("ESCALATE", null, "refund_or_legal", 0.9)));
        assertFalse(EngagementReplyResponder.interested("send details", decision("ESCALATE", null, "wrong_person", 0.9)));
        assertTrue(EngagementReplyResponder.interested("please send the brochure", null));
    }

    @Test
    @DisplayName("E8: a holding reply only when a person answers a real message, in their language")
    void holding() {
        assertTrue(EngagementReplyResponder.wantsHoldingReply("Can I join mid-year?", decision("ESCALATE", "d", "question", 0.4)));
        assertFalse(EngagementReplyResponder.wantsHoldingReply("Can I join mid-year?", decision("ANSWER", "d", "question", 0.9)));
        assertFalse(EngagementReplyResponder.wantsHoldingReply("not interested", decision("ESCALATE", null, "not_interested", 0.9)));
        assertFalse(EngagementReplyResponder.wantsHoldingReply("x", decision("ESCALATE", null, "wrong_person", 0.9)));
        assertTrue(EngagementReplyResponder.holdingText("hinglish", true).contains("call karega"));
        assertTrue(EngagementReplyResponder.holdingText("hi", false).contains("धन्यवाद"));
        assertTrue(EngagementReplyResponder.holdingText(null, false).startsWith("Thank you"));
    }

    // ── E6: contact capture ───────────────────────────────────────────────

    @Test
    @DisplayName("F1: an EMI or discount the brief offers may be quoted; one it does not escalates")
    void groundedPromises() {
        EngagementReplyResponder r = new EngagementReplyResponder(null, null, null, null, null, null);
        String brief = "Starter ₹4,999. EMI available on the Pro plan.";
        assertNull(ReflectionTestUtils.invokeMethod(r, "escalationOverride", "what are the payment options?",
                "Starter is ₹4,999; EMI is available on Pro.", brief));
        String why = ReflectionTestUtils.invokeMethod(r, "escalationOverride", "what are the payment options?",
                "We can give a discount too.", brief);
        assertTrue(why != null && why.contains("discount"), why);
    }

    @Test
    @DisplayName("E6: a phone number or email in a reply is found and normalised")
    void contactFound() {
        var f = EngagementLeadContactCapture.find("Please call me on 98765 43210 after 5pm");
        assertEquals("9876543210", f.phone());
        assertEquals("9876543210", EngagementLeadContactCapture.find("my no is +91-98765-43210").phone());
        assertEquals("+447700900123", EngagementLeadContactCapture.find("UK number +44 7700 900123").phone());
        assertEquals("principal@school.in", EngagementLeadContactCapture.find("mail Principal@School.in please").email());
        assertTrue(EngagementLeadContactCapture.find("batch of 2026, room 12345").isEmpty());
        assertTrue(EngagementLeadContactCapture.find("budget 60000-90000 for 75000 80000 students").isEmpty());
        assertEquals("9876543210", EngagementLeadContactCapture.find("call me on 98765-43210").phone());
    }

    // ── D7 / D8: reading replies ──────────────────────────────────────────

    @Test
    @DisplayName("D8: one person's WhatsApp burst is read as one message, earliest time kept; emails untouched")
    void bursts() throws Exception {
        JsonNode in = JSON.readTree("""
                [{"channel":"WHATSAPP","phone":"919876543210","text":"hi","wamid":"w1","receivedAt":"2026-12-28T10:00:00Z"},
                 {"channel":"WHATSAPP","phone":"9876543210","text":"send brochure","wamid":"w3","receivedAt":"2026-12-28T10:02:00Z"},
                 {"channel":"WHATSAPP","phone":"919876543210","text":"fees?","wamid":"w2","receivedAt":"2026-12-28T10:01:00Z"},
                 {"channel":"EMAIL","email":"a@b.in","text":"hello","wamid":"m1"},
                 {"channel":"WHATSAPP","phone":"911111111111","text":"ok","wamid":"x1","receivedAt":"2026-12-28T10:00:00Z"}]""");
        JsonNode out = EngagementReplyJob.burstsCombined(in);
        assertEquals(3, out.size());
        JsonNode burst = null;
        for (JsonNode r : out) if ("w3".equals(r.path("wamid").asText())) burst = r;
        assertEquals("hi\nfees?\nsend brochure", burst.path("text").asText());
        assertEquals(List.of("w1", "w2"), List.of(burst.path("earlierWamids").get(0).asText(), burst.path("earlierWamids").get(1).asText()));
        assertEquals("2026-12-28T10:00:00Z", burst.path("firstReceivedAt").asText());
    }

    @Test
    @DisplayName("D7: an institute whose fetch failed reads from where it failed next time, at most 6 hours back")
    void instituteCursor() {
        EngagementReplyJob job = new EngagementReplyJob(null, null, null);
        Instant now = Instant.parse("2026-12-28T12:00:00Z");
        Instant since = now.minus(Duration.ofMinutes(3));
        @SuppressWarnings("unchecked")
        var failed = (java.util.Map<String, Instant>) ReflectionTestUtils.getField(job, "failedSince");
        assertEquals(since, job.instituteSince(INST, since, now));
        failed.put(INST, now.minus(Duration.ofHours(1)));
        assertEquals(now.minus(Duration.ofHours(1)), job.instituteSince(INST, since, now));
        failed.put(INST, now.minus(Duration.ofDays(2)));
        assertEquals(now.minus(EngagementReplyJob.MAX_CATCH_UP), job.instituteSince(INST, since, now));
    }

    // ── F4 ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("F4: an email answer lists its documents as links")
    void assetLinks() {
        EngagementAsset a = new EngagementAsset();
        a.setTitle("Brochure <2027>");
        a.setUrl("https://cdn.example.com/b.pdf");
        String html = EngagementDispatcher.assetLinksHtml(List.of(a));
        assertTrue(html.contains("<a href=\"https://cdn.example.com/b.pdf\">Brochure &lt;2027&gt;</a>"), html);
        assertEquals("", EngagementDispatcher.assetLinksHtml(List.of()));
    }

    // ── E1/E2: the reply brain ────────────────────────────────────────────

    @Test
    @DisplayName("E1/E2/E3: the email prompt, the conversation and the label reach and come back from the model")
    void replyBrain() {
        LLMService llm = mock(LLMService.class);
        when(llm.generateChatCompletion(any())).thenReturn(LLMService.LLMResponse.builder()
                .content("{\"action\":\"ANSWER\",\"reply\":\"Fees are ₹4,999.\",\"reason\":\"price asked\","
                        + "\"label\":\"wants_pricing\",\"confidence\":0.92}").build());
        EngagementReplyBrain brain = new EngagementReplyBrain(llm);
        EngagementEngine engine = new EngagementEngine();
        engine.setInstituteId(INST);
        engine.setLanguage("en");
        var d = brain.decide(engine, "Fees ₹4,999.", "what is the fee?", List.of(), null,
                new EngagementReplyBrain.ReplyContext("EMAIL", "OUR LAST MESSAGES TO THEM: hello", "Name: Asha"));
        assertEquals("wants_pricing", d.label());
        assertEquals(0.92, d.confidence(), 0.001);
        assertTrue(d.showsInterest());
        verify(llm).generateChatCompletion(argThat(session -> {
            String all = session.getHistory().toString();
            return all.contains("by EMAIL") && all.contains("PRICING QUESTIONS ARE ANSWERED")
                    && all.contains("OUR LAST MESSAGES TO THEM") && all.contains("Name: Asha");
        }));
    }

    // ── E1 / O2 / E8: the email path ──────────────────────────────────────

    @Nested
    @DisplayName("E1: email replies")
    class EmailReplies {
        private EngagementMemberRepository members;
        private EngagementEngineRepository engines;
        private EngagementActionRepository actions;
        private EngagementReplyBrain brain;
        private EngagementDispatcher dispatcher;
        private EngagementReplyMemberQueries replyQueries;
        private EngagementInterestHandover handover;
        private EngagementTeamAlertService alerts;
        private EngagementReplyResponder responder;
        private EngagementEngine engine;

        @BeforeEach
        void setUp() {
            members = mock(EngagementMemberRepository.class);
            engines = mock(EngagementEngineRepository.class);
            actions = mock(EngagementActionRepository.class);
            brain = mock(EngagementReplyBrain.class);
            dispatcher = mock(EngagementDispatcher.class);
            replyQueries = mock(EngagementReplyMemberQueries.class);
            handover = mock(EngagementInterestHandover.class);
            alerts = mock(EngagementTeamAlertService.class);
            EngagementPromptVersionRepository prompts = mock(EngagementPromptVersionRepository.class);
            responder = new EngagementReplyResponder(members, engines, prompts, actions, brain, dispatcher);
            ReflectionTestUtils.setField(responder, "taskExpireHours", 72);
            ReflectionTestUtils.setField(responder, "leaseMinutes", 15);
            ReflectionTestUtils.setField(responder, "replyMemberQueries", replyQueries);
            ReflectionTestUtils.setField(responder, "interestHandover", handover);
            ReflectionTestUtils.setField(responder, "teamAlertService", alerts);
            engine = new EngagementEngine();
            engine.setId("e1");
            engine.setInstituteId(INST);
            engine.setStatus("ACTIVE");
            engine.setLanguage("en");
            engine.setAutoSendKilled(false);
            engine.setCadenceHours(72);
            autoReply(true);
            when(engines.findById("e1")).thenReturn(Optional.of(engine));
            EngagementPromptVersion prompt = new EngagementPromptVersion();
            prompt.setId("p1");
            prompt.setCompiledText("Fees: Starter ₹4,999.");
            when(prompts.findTopByEngineIdAndStatusOrderByVersionDesc("e1", "ACTIVE")).thenReturn(Optional.of(prompt));
            var live = EngagementLeadExitsTest.live("m1", "e1", "u1", "ar1");
            when(replyQueries.findLiveMembersByEmail(INST, "asha@example.com")).thenReturn(List.of(live));
            when(members.claimHandledReply(any(), any(), any())).thenReturn(1);
            EngagementMember m = new EngagementMember();
            m.setId("m1");
            m.setInstituteId(INST);
            m.setAudienceResponseId("ar1");
            when(members.findById("m1")).thenReturn(Optional.of(m));
            when(actions.save(any())).thenAnswer(inv -> {
                EngagementAction a = inv.getArgument(0);
                if (a.getId() == null) a.setId("a-" + System.nanoTime());
                return a;
            });
            when(actions.claimForDispatch(anyString(), eq(INST), any())).thenReturn(1);
            when(actions.findById(anyString())).thenReturn(Optional.empty());
            when(dispatcher.dispatchClaimed(any(), isNull(), anyString())).thenAnswer(inv -> {
                EngagementAction a = inv.getArgument(0);
                a.setStatus("SENT");
                return a;
            });
            when(handover.handOver(any(), anyString(), anyString(), anyString(), anyString(), eq(true))).thenReturn(mock(vacademy.io.admin_core_service.features.audience.service.AudienceService.InterestHandover.class));
        }

        private void autoReply(boolean on) {
            engine.setChannels("{\"EMAIL\":{\"enabled\":true,\"autoReply\":" + on + "},\"interestedListId\":\"list-int\"}");
        }

        private void brainSays(EngagementReplyBrain.ReplyDecision d) {
            when(brain.decide(any(), anyString(), anyString(), anyList(), any(), any())).thenReturn(d);
        }

        private boolean email(String text) {
            return responder.handleEmailReply(INST, "asha@example.com", "Re: NEET batch", text, "<msg-1@mail>", null, null);
        }

        @Test
        @DisplayName("auto-reply on: a pricing question is answered in the thread, then the lead goes to a counsellor")
        void pricingAnsweredThenHandedOver() {
            brainSays(decision("ANSWER", "The Starter plan is ₹4,999 a year.", "wants_pricing", 0.9));
            assertTrue(email("What is the fee for the NEET batch?"));
            verify(dispatcher).dispatchClaimed(argThat(a -> "EMAIL".equals(a.getChannel())
                    && a.getDraftBody().contains("4,999") && a.getVariablesJson().contains("\"_inReplyTo\"")
                    && a.getVariablesJson().contains("\"_label\":\"wants_pricing\"")), isNull(), anyString());
            verify(handover).handOver(eq(engine), eq("m1"), eq("EMAIL"), anyString(), anyString(), eq(true));
        }

        @Test
        @DisplayName("an \"ok thanks\" is answered and stays with the engine: no handover (before, every email reply was handed over)")
        void notInterestNoHandover() {
            brainSays(decision("ANSWER", "You're welcome!", "question", 0.95));
            assertTrue(email("ok thanks"));
            verify(dispatcher).dispatchClaimed(any(), isNull(), anyString());
            verify(handover, never()).handOver(any(), anyString(), anyString(), anyString(), anyString(), eq(true));
        }

        @Test
        @DisplayName("a price the brief does not have is never sent: a person checks the draft, the lead gets a holding reply")
        void inventedPriceEscalates() {
            brainSays(decision("ANSWER", "It costs ₹7,500.", "question", 0.9));
            assertTrue(email("Is there a weekend batch next month?"));
            verify(dispatcher, never()).dispatchClaimed(argThat(a -> a.getDraftBody() != null
                    && a.getDraftBody().contains("7,500")), any(), anyString());
            verify(alerts).notifyEscalated(eq(engine), any(), argThat(a -> a.getDraftBody().contains("7,500")), anyString(), anyString());
            verify(dispatcher).dispatchClaimed(argThat(a -> a.getVariablesJson() != null
                    && a.getVariablesJson().contains("\"_holding\"")), isNull(), anyString());
        }

        @Test
        @DisplayName("auto-reply off, drafts on: nothing is sent, the person's task carries the AI's draft")
        void offLeavesADraft() {
            engine.setChannels("{\"EMAIL\":{\"enabled\":true,\"autoReply\":false,\"draftReplies\":true}}");
            brainSays(decision("ANSWER", "Classes start on 5 Jan.", "question", 0.9));
            assertTrue(email("When do classes start?"));
            verify(dispatcher, never()).dispatchClaimed(any(), any(), anyString());
            verify(actions, atLeastOnce()).save(argThat(a -> "REPLY".equals(a.getKind())
                    && "Classes start on 5 Jan.".equals(a.getDraftBody()) && "OPEN".equals(a.getStatus())));
        }

        @Test
        @DisplayName("D4: a reply from another address reaches the conversation it answers, for a person only")
        void otherAddress() {
            var live = EngagementLeadExitsTest.live("m1", "e1", "u1", "ar1");
            when(replyQueries.findLiveMembersByEmail(INST, "colleague@example.com")).thenReturn(List.of());
            when(replyQueries.findLiveMemberOfAction(INST, "act-9")).thenReturn(List.of(live));
            brainSays(decision("ANSWER", "Happy to help.", "question", 0.9));
            assertTrue(responder.handleEmailReply(INST, "colleague@example.com", "Re: x", "unsubscribe me, send brochure",
                    "<msg-2@mail>", "act-9", null));
            verify(dispatcher, never()).dispatchClaimed(any(), any(), anyString());
            verify(members, never()).optOutMembers(anyList(), any());
            verify(handover, never()).handOver(any(), anyString(), anyString(), anyString(), anyString(), eq(true));
            verify(alerts).notifyEscalated(eq(engine), any(), any(), argThat(r -> r.contains("colleague@example.com")), anyString());
        }

        @Test
        @DisplayName("a colleague proposing a meeting is handed to the counsellor, told to answer the colleague")
        void colleagueInterestHandedOver() {
            var live = EngagementLeadExitsTest.live("m1", "e1", "u1", "ar1");
            when(replyQueries.findLiveMembersByEmail(INST, "president@prayatna.example")).thenReturn(List.of());
            when(replyQueries.findLiveMemberOfAction(INST, "act-9")).thenReturn(List.of(live));
            assertTrue(responder.handleEmailReply(INST, "president@prayatna.example",
                    "Re: A digital layer for your language series",
                    "This is regarding your email to Unsiec Publication. We can schedule a Zoom meeting next week."
                            + " Will 5th Jan 11:30 AM work for you?", "<msg-3@mail>", "act-9", null));
            verify(handover).handOver(eq(engine), eq("m1"), eq("EMAIL"),
                    argThat(why -> why.contains("president@prayatna.example") && why.contains("Answer president@")),
                    anyString(), eq(true));
            verify(members, never()).optOutMembers(anyList(), any());
        }

        @Test
        @DisplayName("a reply to an engine email whose lead no engine holds waits in the inbox and alerts the team")
        void unmatchedReplyIsNeverDropped() {
            when(replyQueries.findLiveMembersByEmail(INST, "someone@other.example")).thenReturn(List.of());
            when(replyQueries.findLiveMemberOfAction(INST, "act-7")).thenReturn(List.of());
            when(replyQueries.findHandedOverLeadByEmail(INST, "someone@other.example")).thenReturn(List.of());
            EngagementAction sent = new EngagementAction();
            sent.setId("act-7");
            sent.setInstituteId(INST);
            sent.setEngineId("e1");
            sent.setMemberId("m1");
            when(actions.findById("act-7")).thenReturn(Optional.of(sent));
            assertTrue(responder.handleEmailReply(INST, "someone@other.example", "Re: x", "Can we talk on Monday?",
                    "<msg-4@mail>", "act-7", null));
            verify(actions).save(argThat(a -> "REPLY".equals(a.getKind()) && "OPEN".equals(a.getStatus())
                    && "m1".equals(a.getMemberId()) && a.getRationale().contains("someone@other.example")));
            verify(alerts).notifyEscalated(eq(engine), any(), any(),
                    argThat(r -> r.contains("someone@other.example")), anyString());
        }

        @Test
        @DisplayName("an email that answers no engine email and no lead stays quiet, as before")
        void unrelatedEmailStaysQuiet() {
            when(replyQueries.findLiveMembersByEmail(INST, "someone@other.example")).thenReturn(List.of());
            when(replyQueries.findHandedOverLeadByEmail(INST, "someone@other.example")).thenReturn(List.of());
            assertFalse(responder.handleEmailReply(INST, "someone@other.example", "Hello", "Can we talk on Monday?",
                    "<msg-5@mail>", null, null));
            verify(alerts, never()).notifyEscalated(any(), any(), any(), anyString(), anyString());
        }

        @Test
        @DisplayName("proposing a meeting counts as interest; a polite no that mentions one does not")
        void meetingWordsAreInterest() {
            assertTrue(EngagementReplyResponder.showsInterest(
                    "We can schedule a Zoom meeting next week. Will 5th Jan 11:30 AM work for you?"));
            assertTrue(EngagementReplyResponder.showsInterest("Let's talk on Monday"));
            assertTrue(EngagementReplyResponder.showsInterest("When are you available? Please call us."));
            assertFalse(EngagementReplyResponder.showsInterest("We are not interested, no meeting please"));
            assertFalse(EngagementReplyResponder.showsInterest("Please unsubscribe me, do not schedule anything"));
        }

        @Test
        @DisplayName("O2: a discount request goes to a counsellor on email too, and is never auto-answered")
        void discountHandedOver() {
            brainSays(decision("ANSWER", "We offer 10% off.", "wants_pricing", 0.9));
            assertTrue(email("Can you give a discount for 20 students?"));
            verify(dispatcher, never()).dispatchClaimed(argThat(a -> a.getDraftBody() != null
                    && a.getDraftBody().contains("10%")), any(), anyString());
            verify(handover).handOver(eq(engine), eq("m1"), eq("EMAIL"), anyString(), anyString(), eq(true));
        }

        @Test
        @DisplayName("an email the AI takes for a machine still waits, quietly, for a person")
        void ignoredEmailStaysVisible() {
            brainSays(new EngagementReplyBrain.ReplyDecision("IGNORE", null, "newsletter", null, List.of(), null, null,
                    "automated", 0.9));
            assertTrue(email("Our monthly update: new courses and events this term"));
            verify(actions).save(argThat(a -> "REPLY".equals(a.getKind()) && "OPEN".equals(a.getStatus())
                    && a.getVariablesJson().contains("_info")));
            verify(alerts, never()).notifyEscalated(any(), any(), any(), anyString(), anyString());
        }

        @Test
        @DisplayName("with neither auto-reply nor drafts, the AI is not asked (no tokens)")
        void noAiWithoutSetting() {
            engine.setChannels("{\"EMAIL\":{\"enabled\":true}}");
            assertTrue(email("When do classes start?"));
            verify(brain, never()).decide(any(), anyString(), anyString(), anyList(), any(), any());
        }
    }

    // ── E8: re-alert ──────────────────────────────────────────────────────

    @Test
    @DisplayName("E8: a reply still unanswered after a day is alerted once more, and marked so")
    void realert() {
        EngagementEngineRepository engines = mock(EngagementEngineRepository.class);
        EngagementMemberRepository members = mock(EngagementMemberRepository.class);
        EngagementActionRepository actions = mock(EngagementActionRepository.class);
        EngagementSweepJob job = new EngagementSweepJob(engines, members, actions, mock(EngagementDecisionService.class),
                mock(EngagementEngineService.class), mock(EngagementCreditGate.class),
                mock(org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor.class));
        EngagementTeamAlertService alerts = mock(EngagementTeamAlertService.class);
        ReflectionTestUtils.setField(job, "teamAlertService", alerts);
        EngagementAction task = new EngagementAction();
        task.setId("t1");
        task.setEngineId("e1");
        task.setMemberId("m1");
        task.setDraftBody("Our next batch starts on 5 Jan.");
        EngagementEngine engine = new EngagementEngine();
        engine.setId("e1");
        when(actions.findUnansweredReplies(any(), any(), any(), eq(200))).thenReturn(List.of(task));
        when(actions.markRealerted(eq("t1"), anyString(), any())).thenReturn(1);
        when(engines.findById("e1")).thenReturn(Optional.of(engine));
        when(members.findById("m1")).thenReturn(Optional.of(new EngagementMember()));
        job.realertUnansweredReplies(Instant.now());
        verify(alerts).notifyEscalated(eq(engine), any(), eq(task), argThat(r -> r.contains("24 hours") && r.contains("draft")), any());
    }
}
