package vacademy.io.admin_core_service.features.audience.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.entity.FormWebhookConnector;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiConfig;
import vacademy.io.admin_core_service.features.audience.entity.MetaCapiEventLog;
import vacademy.io.admin_core_service.features.audience.repository.FormWebhookConnectorRepository;
import vacademy.io.admin_core_service.features.audience.repository.MetaCapiConfigRepository;
import vacademy.io.admin_core_service.features.audience.repository.MetaCapiEventLogRepository;

import java.sql.Timestamp;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Guards the Meta Conversions API sender: what an event looks like, that one setup per
 * institute covers all its Meta forms, that one bad event cannot sink a whole batch, and
 * that a refused token stops the institute without burning the pending events.
 */
class MetaCapiSenderServiceTest {

    private static final String FORM = "form-1";
    private static final String FORM_2 = "form-2";
    private static final String GOOD_LEAD_ID = "1234567890123456";

    private MetaCapiConfigRepository configRepo;
    private FormWebhookConnectorRepository connectorRepo;
    private MetaCapiEventLogRepository logRepo;
    private MetaCapiClient client;
    private TokenEncryptionService encryption;
    private MetaCapiSenderService service;

    @BeforeEach
    void setUp() {
        configRepo = mock(MetaCapiConfigRepository.class);
        connectorRepo = mock(FormWebhookConnectorRepository.class);
        logRepo = mock(MetaCapiEventLogRepository.class);
        client = mock(MetaCapiClient.class);
        encryption = new TokenEncryptionService("");
        PlaceholderEmailService placeholder = new PlaceholderEmailService();
        ReflectionTestUtils.setField(placeholder, "placeholderEmailDomain", "vacademy.com");

        service = new MetaCapiSenderService(configRepo, connectorRepo, logRepo, client, encryption, placeholder,
                new ObjectMapper());
        ReflectionTestUtils.setField(service, "maxEventsPerRun", 2000);
        ReflectionTestUtils.setField(service, "maxAttempts", 5);
        ReflectionTestUtils.setField(service, "leadLookbackDays", 45);
        ReflectionTestUtils.setField(service, "leadEventSource", "Vacademy");
    }

    private MetaCapiConfig config(String status, String stageJson) {
        return MetaCapiConfig.builder()
                .id("cfg-1")
                .instituteId("inst-1")
                .enabled(true)
                .datasetId("987654321012345")
                .accessTokenEnc(encryption.encrypt("EAAB-test-token-value-xyz"))
                .stageConfigJson(stageJson)
                .status(status)
                .build();
    }

    private static FormWebhookConnector connector(String id, String formId, boolean excluded) {
        FormWebhookConnector c = new FormWebhookConnector();
        c.setId(id);
        c.setInstituteId("inst-1");
        c.setVendor("META_LEAD_ADS");
        c.setPlatformFormId(formId);
        c.setCapiExcluded(excluded);
        return c;
    }

    private static MetaCapiClient.Result okFor(org.mockito.invocation.InvocationOnMock inv) {
        List<JsonNode> events = inv.getArgument(2);
        return new MetaCapiClient.Result(MetaCapiClient.Kind.OK, events.size(), 200, 0, 0, null, "t");
    }

    private static Object[] row(String responseId, String leadId, String email, String phone, String event, long minutesAgo) {
        return row(FORM, responseId, leadId, email, phone, event, minutesAgo);
    }

    private static Object[] row(String formId, String responseId, String leadId, String email, String phone, String event,
                                long minutesAgo) {
        return new Object[]{responseId, leadId, email, phone, formId, null, event,
                new Timestamp(System.currentTimeMillis() - minutesAgo * 60_000), 0};
    }

    private static MetaCapiSenderService.Candidate cand(String leadId, String email, String phone) {
        return new MetaCapiSenderService.Candidate("r-1", leadId, email, phone, FORM, null,
                MetaCapiSenderService.INITIAL_EVENT_NAME, new Timestamp(System.currentTimeMillis() - 60_000), 0);
    }

    @Nested
    @DisplayName("event payload")
    class Payload {

        @Test
        @DisplayName("a lead with a Meta lead id is matched by lead_id as a number, with the CRM fields Meta requires")
        void leadIdEvent() {
            JsonNode e = service.buildEvent(cand(GOOD_LEAD_ID, "a@b.com", "919999999999")).event();
            assertEquals("CRM_LEAD", e.path("event_name").asText());
            assertEquals("system_generated", e.path("action_source").asText());
            assertEquals("crm", e.path("custom_data").path("event_source").asText());
            assertEquals("Vacademy", e.path("custom_data").path("lead_event_source").asText());
            assertTrue(e.path("user_data").path("lead_id").isNumber());
            assertEquals(Long.parseLong(GOOD_LEAD_ID), e.path("user_data").path("lead_id").asLong());
            // Never both: a lead_id event carries no hashed fallback.
            assertTrue(e.path("user_data").path("em").isMissingNode());
            assertTrue(e.path("event_time").asLong() <= System.currentTimeMillis() / 1000);
        }

        @Test
        @DisplayName("without a lead id, email and phone go hashed (SHA-256), never raw")
        void hashedFallback() {
            JsonNode u = service.buildEvent(cand(null, " A@B.com ", "+91 99999-99999")).event().path("user_data");
            assertEquals(MetaCapiSenderService.sha256("a@b.com"), u.path("em").get(0).asText());
            assertEquals(MetaCapiSenderService.sha256("919999999999"), u.path("ph").get(0).asText());
            assertFalse(u.toString().contains("a@b.com"));
        }

        @Test
        @DisplayName("a malformed lead id falls back to email / phone instead of being sent")
        void badLeadIdNotSent() {
            MetaCapiSenderService.Prepared p = service.buildEvent(cand("123", null, "919999999999"));
            assertEquals(MetaCapiEventLog.MATCH_EMAIL_PHONE, p.matchKey());
            assertTrue(p.event().path("user_data").path("lead_id").isMissingNode());
        }

        @Test
        @DisplayName("a placeholder email and no phone means nothing to match on")
        void nothingToMatch() {
            assertNull(service.buildEvent(cand(null, "lead12345@vacademy.com", null)));
        }

        @Test
        @DisplayName("the raw-lead stage can never be excluded")
        void initialStageNotExcludable() {
            Set<String> keys = service.excludedStatusKeys("{\"excluded_status_keys\":[\"DUPLICATE\",\"CRM_LEAD\"]}");
            assertEquals(Set.of("DUPLICATE"), keys);
        }
    }

    @Nested
    @DisplayName("sending")
    class Sending {

        @BeforeEach
        void oneInstitute() {
            when(configRepo.findByEnabledTrue()).thenReturn(List.of(config("ACTIVE", null)));
            when(connectorRepo.findByInstituteIdAndIsActiveTrue("inst-1"))
                    .thenReturn(List.of(connector("conn-1", FORM, false)));
        }

        @Test
        @DisplayName("one setup covers every Meta form of the institute, and leaves out the forms the admin unticked")
        void oneSetupCoversAllForms() {
            when(connectorRepo.findByInstituteIdAndIsActiveTrue("inst-1")).thenReturn(List.of(
                    connector("conn-1", FORM, false),
                    connector("conn-2", FORM_2, false),
                    connector("conn-3", "form-3", true)));
            when(logRepo.findPendingInitialEvents(any(), eq("CRM_LEAD"), anyInt(), anyInt())).thenReturn(List.of(
                    row(FORM, "r-1", "1111111111111111", null, null, "CRM_LEAD", 50),
                    row(FORM_2, "r-2", "2222222222222222", null, null, "CRM_LEAD", 40)));
            when(logRepo.findPendingStatusEvents(any(), anyInt(), anyInt(), anyInt())).thenReturn(List.of());
            when(client.send(anyString(), anyString(), anyList(), isNull())).thenAnswer(MetaCapiSenderServiceTest::okFor);

            assertEquals(2, service.runOnce());

            @SuppressWarnings("unchecked")
            org.mockito.ArgumentCaptor<Collection<String>> forms = org.mockito.ArgumentCaptor.forClass(Collection.class);
            verify(logRepo).findPendingInitialEvents(forms.capture(), any(), anyInt(), anyInt());
            assertEquals(Set.of(FORM, FORM_2), new HashSet<>(forms.getValue()));
            // One request for both forms, to the one dataset.
            verify(client, times(1)).send(eq("987654321012345"), anyString(), anyList(), isNull());
            // Each log row names the form its lead came from.
            verify(logRepo).upsert(anyString(), eq("inst-1"), eq("conn-1"), eq("r-1"), isNull(), eq("CRM_LEAD"),
                    any(), eq("LEAD_ID"), eq("SENT"), eq(1), isNull(), eq("t"));
            verify(logRepo).upsert(anyString(), eq("inst-1"), eq("conn-2"), eq("r-2"), isNull(), eq("CRM_LEAD"),
                    any(), eq("LEAD_ID"), eq("SENT"), eq(1), isNull(), eq("t"));
            verify(configRepo).markSent("cfg-1");
        }

        @Test
        @DisplayName("an institute whose forms are all unticked sends nothing")
        void allFormsExcluded() {
            when(connectorRepo.findByInstituteIdAndIsActiveTrue("inst-1"))
                    .thenReturn(List.of(connector("conn-1", FORM, true)));

            assertEquals(0, service.runOnce());
            verifyNoInteractions(client);
            verify(logRepo, never()).findPendingInitialEvents(any(), any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("one bad event in a batch: the batch is split, the good ones are SENT, only the bad one FAILS")
        void splitIsolatesBadEvent() {
            when(logRepo.findPendingInitialEvents(any(), eq("CRM_LEAD"), anyInt(), anyInt())).thenReturn(List.of(
                    row("r-1", "1111111111111111", null, null, "CRM_LEAD", 50),
                    row("r-2", "2222222222222222", null, null, "CRM_LEAD", 40),
                    row("r-bad", "9999999999999999", null, null, "CRM_LEAD", 30),
                    row("r-4", "4444444444444444", null, null, "CRM_LEAD", 20)));
            when(logRepo.findPendingStatusEvents(any(), anyInt(), anyInt(), anyInt())).thenReturn(List.of());

            // Meta rejects any batch that contains the bad lead id, as it does for real.
            when(client.send(anyString(), anyString(), anyList(), isNull())).thenAnswer(inv -> {
                List<JsonNode> events = inv.getArgument(2);
                boolean hasBad = events.stream()
                        .anyMatch(e -> e.path("user_data").path("lead_id").asLong() == 9999999999999999L);
                return hasBad
                        ? new MetaCapiClient.Result(MetaCapiClient.Kind.DATA, 0, 400, 100, 2804050, "Invalid lead_id", "t")
                        : new MetaCapiClient.Result(MetaCapiClient.Kind.OK, events.size(), 200, 0, 0, null, "t");
            });

            assertEquals(3, service.runOnce());

            for (String ok : List.of("r-1", "r-2", "r-4")) {
                verify(logRepo).upsert(anyString(), eq("inst-1"), eq("conn-1"), eq(ok), isNull(), eq("CRM_LEAD"),
                        any(), eq("LEAD_ID"), eq("SENT"), eq(1), isNull(), eq("t"));
            }
            verify(logRepo).upsert(anyString(), any(), any(), eq("r-bad"), isNull(), eq("CRM_LEAD"),
                    any(), eq("LEAD_ID"), eq("FAILED"), eq(1), contains("Invalid lead_id"), eq("t"));
            verify(configRepo).markSent("cfg-1");
        }

        @Test
        @DisplayName("a refused token marks the setup TOKEN_INVALID and logs nothing, so the events stay pending")
        void authStopsInstitute() {
            when(logRepo.findPendingInitialEvents(any(), any(), anyInt(), anyInt()))
                    .thenReturn(List.<Object[]>of(row("r-1", GOOD_LEAD_ID, null, null, "CRM_LEAD", 10)));
            when(logRepo.findPendingStatusEvents(any(), anyInt(), anyInt(), anyInt())).thenReturn(List.of());
            when(client.send(anyString(), anyString(), anyList(), isNull())).thenReturn(
                    new MetaCapiClient.Result(MetaCapiClient.Kind.AUTH, 0, 400, 190, 0, "Invalid OAuth access token", "t"));

            assertEquals(0, service.runOnce());

            verify(configRepo).updateStatus(eq("cfg-1"), eq("TOKEN_INVALID"), contains("190"));
            verify(logRepo, never()).upsert(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), any(), any());
            verify(configRepo, never()).markSent(any());
        }

        @Test
        @DisplayName("an excluded status is not sent, while the raw-lead stage still is")
        void excludedStatusSkipped() {
            when(configRepo.findByEnabledTrue())
                    .thenReturn(List.of(config("ACTIVE", "{\"excluded_status_keys\":[\"DUPLICATE\"]}")));
            when(logRepo.findPendingInitialEvents(any(), any(), anyInt(), anyInt()))
                    .thenReturn(List.<Object[]>of(row("r-1", GOOD_LEAD_ID, null, null, "CRM_LEAD", 20)));
            when(logRepo.findPendingStatusEvents(any(), anyInt(), anyInt(), anyInt()))
                    .thenReturn(List.<Object[]>of(row("r-1", GOOD_LEAD_ID, null, null, "DUPLICATE", 10)));
            when(client.send(anyString(), anyString(), anyList(), isNull())).thenAnswer(MetaCapiSenderServiceTest::okFor);

            assertEquals(1, service.runOnce());
            verify(logRepo, never()).upsert(any(), any(), any(), any(), any(), eq("DUPLICATE"), any(), any(), any(),
                    anyInt(), any(), any());
        }

        @Test
        @DisplayName("a setup already marked TOKEN_INVALID is not called until the admin saves new settings")
        void tokenInvalidSetupSkipped() {
            when(configRepo.findByEnabledTrue()).thenReturn(List.of(config("TOKEN_INVALID", null)));

            assertEquals(0, service.runOnce());
            verifyNoInteractions(client);
        }
    }

    @Nested
    @DisplayName("Meta error classification")
    class Classify {
        @Test
        void authErrors() {
            assertEquals(MetaCapiClient.Kind.AUTH, MetaCapiClient.classify(400, 190, 0));
            assertEquals(MetaCapiClient.Kind.AUTH, MetaCapiClient.classify(403, 200, 0));
            assertEquals(MetaCapiClient.Kind.AUTH, MetaCapiClient.classify(400, 100, 33));
        }

        @Test
        void transientErrors() {
            assertEquals(MetaCapiClient.Kind.TRANSIENT, MetaCapiClient.classify(400, 4, 0));
            assertEquals(MetaCapiClient.Kind.TRANSIENT, MetaCapiClient.classify(500, 0, 0));
        }

        @Test
        void dataErrorsSplit() {
            assertEquals(MetaCapiClient.Kind.DATA, MetaCapiClient.classify(400, 100, 2804050));
        }
    }

    @Nested
    @DisplayName("lead id captured at intake")
    class Intake {
        @Test
        void onlyMetaAndOnlyDigits() {
            assertEquals(GOOD_LEAD_ID, AudienceService.metaPlatformLeadId("META_LEAD_ADS",
                    Map.of("platform_lead_id", " " + GOOD_LEAD_ID + " ")));
            assertNull(AudienceService.metaPlatformLeadId("GOOGLE_LEAD_ADS", Map.of("platform_lead_id", GOOD_LEAD_ID)));
            assertNull(AudienceService.metaPlatformLeadId("META_LEAD_ADS", Map.of("platform_lead_id", "")));
            assertNull(AudienceService.metaPlatformLeadId("META_LEAD_ADS", Map.of("platform_lead_id", "m-1")));
            assertNull(AudienceService.metaPlatformLeadId("META_LEAD_ADS", null));
        }
    }
}
