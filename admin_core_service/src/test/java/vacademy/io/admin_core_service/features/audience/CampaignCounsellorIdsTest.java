package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.util.CampaignCounsellorIds;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The counsellor account ids in a lead list's own {@code setting_json}: left out of a text, and
 * taken over from the stored text by a save that does not carry them.
 */
class CampaignCounsellorIdsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String OTHER_KEYS =
            "\"postSubmitConfiguration\":{\"enabled\":true,\"successTitle\":\"Thank you\",\"redirectDelaySeconds\":0},"
                    + "\"formAppearance\":{\"headline\":\"Admissions 2027\"},"
                    + "\"contactVerification\":{\"email\":{\"enabled\":true,\"onForm\":true}},"
                    + "\"workflow_setting\":{\"offset_day\":2},"
                    + "\"autoLeadListSource\":{\"type\":\"OPEN_ASSESSMENT\",\"id\":\"test-1\"}";

    private static String withAllocation(String allocationData) {
        return "{" + OTHER_KEYS + ",\"SCHOOL_SETTING\":{\"data\":{\"COUNSELLOR_ALLOCATION_SETTING\":{\"data\":"
                + allocationData + "}}}}";
    }

    private static final String ALLOCATION_WITH_IDS =
            "{\"autoAssignEnabled\":true,\"assignmentStrategy\":\"WEIGHTED_ROUND_ROBIN\","
                    + "\"counsellorIds\":[\"user-a\",\"user-b\"],\"counsellorWeights\":{\"user-a\":3,\"user-b\":2},"
                    + "\"maxActiveLeadsPerCounselor\":40}";
    private static final String ALLOCATION_WITHOUT_IDS =
            "{\"autoAssignEnabled\":true,\"assignmentStrategy\":\"WEIGHTED_ROUND_ROBIN\","
                    + "\"maxActiveLeadsPerCounselor\":40}";

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    private static JsonNode allocation(String settingJson) throws Exception {
        return json(settingJson).path("SCHOOL_SETTING").path("data").path("COUNSELLOR_ALLOCATION_SETTING").path("data");
    }

    @Test
    @DisplayName("without: the two keys are left out and every other key stays")
    void withoutLeavesOutTheTwoKeys() throws Exception {
        String stored = withAllocation(ALLOCATION_WITH_IDS);
        // The same text holds the ids before they are left out.
        assertTrue(allocation(stored).has("counsellorIds"));
        assertTrue(allocation(stored).has("counsellorWeights"));

        String reduced = CampaignCounsellorIds.without(stored);

        assertEquals(json(withAllocation(ALLOCATION_WITHOUT_IDS)), json(reduced));
        assertFalse(reduced.contains("user-a"));
        assertFalse(reduced.contains("user-b"));
    }

    @Test
    @DisplayName("without: a text that holds neither key is returned as the same string")
    void withoutKeepsATextWithNeitherKey() {
        for (String text : Arrays.asList(null, "", " ", "{}", "{" + OTHER_KEYS + "}",
                withAllocation(ALLOCATION_WITHOUT_IDS), "{\"SCHOOL_SETTING\":{\"data\":null}}",
                "{ \"spaced\" : 1.50 , \"list\" : [ 1 , 2 ] }", "[1,2]", "\"text\"", "not json", "{\"open\":")) {
            assertSame(text, CampaignCounsellorIds.without(text), "text: " + text);
        }
    }

    @Test
    @DisplayName("without: numbers of the other keys keep the digits they were written with")
    void withoutKeepsNumbersAsWritten() throws Exception {
        String stored = "{\"ratio\":1.50,\"large\":12345678901234567890,\"small\":1E-7,"
                + "\"SCHOOL_SETTING\":{\"data\":{\"COUNSELLOR_ALLOCATION_SETTING\":{\"data\":{\"counsellorIds\":[\"user-a\"]}}}}}";

        String reduced = CampaignCounsellorIds.without(stored);

        assertEquals("{\"ratio\":1.50,\"large\":12345678901234567890,\"small\":1E-7,"
                + "\"SCHOOL_SETTING\":{\"data\":{\"COUNSELLOR_ALLOCATION_SETTING\":{\"data\":{}}}}}", reduced);
    }

    @Test
    @DisplayName("keepStored: keys the incoming allocation block does not have are taken from the stored text")
    void keepStoredTakesOverMissingKeys() throws Exception {
        String stored = withAllocation(ALLOCATION_WITH_IDS);
        String incoming = withAllocation(ALLOCATION_WITHOUT_IDS).replace("Thank you", "Thanks");

        String saved = CampaignCounsellorIds.keepStored(incoming, stored);

        assertEquals(allocation(stored), allocation(saved));
        // Everything else is what was sent.
        assertEquals("Thanks", json(saved).path("postSubmitConfiguration").path("successTitle").asText());
        // Without the stored text the incoming one is saved as sent.
        assertSame(incoming, CampaignCounsellorIds.keepStored(incoming, null));
        assertFalse(allocation(incoming).has("counsellorIds"));
    }

    @Test
    @DisplayName("keepStored: a key that is sent, with an empty or null value as well, is saved as sent")
    void keepStoredKeepsWhatWasSent() throws Exception {
        String stored = withAllocation(ALLOCATION_WITH_IDS);
        String cleared = withAllocation("{\"autoAssignEnabled\":false,\"counsellorIds\":[],\"counsellorWeights\":{}}");
        String changed = withAllocation("{\"counsellorIds\":[\"user-c\"],\"counsellorWeights\":null}");

        assertSame(cleared, CampaignCounsellorIds.keepStored(cleared, stored));
        assertSame(changed, CampaignCounsellorIds.keepStored(changed, stored));
    }

    @Test
    @DisplayName("keepStored: one missing key is taken over, the other stays as sent")
    void keepStoredPerKey() throws Exception {
        String stored = withAllocation(ALLOCATION_WITH_IDS);
        String incoming = withAllocation("{\"counsellorIds\":[\"user-c\"]}");

        JsonNode saved = allocation(CampaignCounsellorIds.keepStored(incoming, stored));

        assertEquals(json("[\"user-c\"]"), saved.get("counsellorIds"));
        assertEquals(json("{\"user-a\":3,\"user-b\":2}"), saved.get("counsellorWeights"));
    }

    @Test
    @DisplayName("keepStored: a text without an allocation block, or one that cannot be read, is saved as sent")
    void keepStoredLeavesOtherTextsAlone() {
        String stored = withAllocation(ALLOCATION_WITH_IDS);
        for (String incoming : Arrays.asList("{}", "{" + OTHER_KEYS + "}", "{\"SCHOOL_SETTING\":{\"data\":{}}}",
                "[1,2]", "not json", " ")) {
            assertSame(incoming, CampaignCounsellorIds.keepStored(incoming, stored), "incoming: " + incoming);
        }
        assertNull(CampaignCounsellorIds.keepStored(null, stored));
        // A stored text without the keys gives nothing to take over.
        String incoming = withAllocation(ALLOCATION_WITHOUT_IDS);
        for (String other : Arrays.asList(null, "", "{}", "not json", withAllocation(ALLOCATION_WITHOUT_IDS))) {
            assertSame(incoming, CampaignCounsellorIds.keepStored(incoming, other), "stored: " + other);
        }
    }

    @Test
    @DisplayName("a text sent back as it was received without the keys is saved with the stored ones")
    void roundTrip() throws Exception {
        String stored = withAllocation(ALLOCATION_WITH_IDS);

        String saved = CampaignCounsellorIds.keepStored(CampaignCounsellorIds.without(stored), stored);

        assertEquals(json(stored), json(saved));
    }
}
