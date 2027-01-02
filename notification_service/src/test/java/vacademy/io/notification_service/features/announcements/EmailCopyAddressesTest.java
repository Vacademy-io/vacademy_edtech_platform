package vacademy.io.notification_service.features.announcements;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.announcements.service.EmailCopyAddresses;
import vacademy.io.notification_service.features.send.dto.EmailCcSettings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The address parts of the e-mail copy block: what an answer without them looks like, and what a
 * save keeps when the request does not carry them.
 */
class EmailCopyAddressesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static EmailCcSettings.TriggerCc trigger(Boolean enabled, List<String> cc) {
        return new EmailCcSettings.TriggerCc(enabled, cc);
    }

    /** A block with every part filled. */
    private static EmailCcSettings filled() {
        Map<String, EmailCcSettings.TriggerCc> triggers = new LinkedHashMap<>();
        triggers.put("LEARNER_ENROLL", trigger(true, new ArrayList<>(List.of("admissions@example.com"))));
        triggers.put("INVOICE", trigger(false, new ArrayList<>(List.of("accounts@example.com", "owner@example.com"))));
        Map<String, String> senders = new LinkedHashMap<>();
        senders.put("INVOICE", "accounts");
        return new EmailCcSettings(true, "CC", new ArrayList<>(List.of("office@example.com")), triggers, senders);
    }

    private JsonNode json(Object value) {
        return mapper.valueToTree(value);
    }

    // ── an answer without the addresses ───────────────────────────────────────

    @Test
    @DisplayName("leaving out empties the three address parts and nothing else")
    void leaveOutTouchesOnlyTheAddressParts() {
        EmailCcSettings block = filled();
        ObjectNode expected = (ObjectNode) json(filled());
        expected.putNull("global_cc");
        expected.putNull("senders");
        ((ObjectNode) expected.get("triggers").get("LEARNER_ENROLL")).putNull("cc");
        ((ObjectNode) expected.get("triggers").get("INVOICE")).putNull("cc");

        // The same block serialised before: every part is there.
        assertThat(json(block).toString()).contains("office@example.com", "admissions@example.com",
                "accounts@example.com", "owner@example.com", "\"INVOICE\":\"accounts\"");

        EmailCopyAddresses.leaveOut(block);

        assertThat(json(block)).isEqualTo(expected);
        assertThat(json(block).toString()).doesNotContain("@example.com").doesNotContain("\"accounts\"");
        assertThat(block.getEnabled()).isTrue();
        assertThat(block.getMode()).isEqualTo("CC");
        assertThat(block.getTriggers().keySet()).containsExactly("LEARNER_ENROLL", "INVOICE");
        assertThat(block.getTriggers().get("LEARNER_ENROLL").getEnabled()).isTrue();
        assertThat(block.getTriggers().get("INVOICE").getEnabled()).isFalse();
    }

    @Test
    @DisplayName("a block left out looks like a block in which the address parts were never filled")
    void leftOutLooksNeverFilled() throws Exception {
        // What the class reads from a stored block that holds the switches only.
        EmailCcSettings neverFilled = mapper.readValue(
                "{\"enabled\":true,\"mode\":\"CC\",\"triggers\":{\"LEARNER_ENROLL\":{\"enabled\":true},"
                        + "\"INVOICE\":{\"enabled\":false}}}", EmailCcSettings.class);
        EmailCcSettings block = filled();

        EmailCopyAddresses.leaveOut(block);

        assertThat(mapper.writeValueAsString(block)).isEqualTo(mapper.writeValueAsString(neverFilled));
    }

    @Test
    @DisplayName("leaving out accepts a missing block, a block without kinds and a kind without a value")
    void leaveOutAcceptsMissingParts() {
        EmailCopyAddresses.leaveOut(null);

        EmailCcSettings noKinds = new EmailCcSettings();
        noKinds.setGlobalCc(new ArrayList<>(List.of("office@example.com")));
        EmailCopyAddresses.leaveOut(noKinds);
        assertThat(noKinds.getGlobalCc()).isNull();
        assertThat(noKinds.getTriggers()).isNull();
        assertThat(noKinds.getEnabled()).isFalse();
        assertThat(noKinds.getMode()).isEqualTo("BCC");

        EmailCcSettings emptyKind = new EmailCcSettings();
        Map<String, EmailCcSettings.TriggerCc> triggers = new LinkedHashMap<>();
        triggers.put("INVOICE", null);
        emptyKind.setTriggers(triggers);
        EmailCopyAddresses.leaveOut(emptyKind);
        assertThat(emptyKind.getTriggers()).containsEntry("INVOICE", null);
    }

    // ── a save that does not carry the addresses ──────────────────────────────

    @Test
    @DisplayName("a part that the request does not carry is taken from the stored block")
    void absentPartsAreKept() {
        EmailCcSettings sent = filled();
        EmailCopyAddresses.leaveOut(sent);
        sent.setEnabled(false);
        sent.setMode("BCC");
        sent.getTriggers().get("INVOICE").setEnabled(true);

        EmailCopyAddresses.keepStored(sent, filled());

        ObjectNode expected = (ObjectNode) json(filled());
        expected.put("enabled", false);
        expected.put("mode", "BCC");
        ((ObjectNode) expected.get("triggers").get("INVOICE")).put("enabled", true);
        // The addresses are the stored ones; the switches are the ones that were sent.
        assertThat(json(sent)).isEqualTo(expected);
    }

    @Test
    @DisplayName("an empty list or map that the request carries clears the stored one")
    void emptyPartsClear() {
        EmailCcSettings sent = filled();
        sent.setGlobalCc(new ArrayList<>());
        sent.setSenders(new LinkedHashMap<>());
        sent.getTriggers().get("LEARNER_ENROLL").setCc(new ArrayList<>());
        sent.getTriggers().get("INVOICE").setCc(new ArrayList<>());

        EmailCopyAddresses.keepStored(sent, filled());

        assertThat(sent.getGlobalCc()).isEmpty();
        assertThat(sent.getSenders()).isEmpty();
        assertThat(sent.getTriggers().get("LEARNER_ENROLL").getCc()).isEmpty();
        assertThat(sent.getTriggers().get("INVOICE").getCc()).isEmpty();
    }

    @Test
    @DisplayName("a part that the request carries replaces the stored one")
    void sentPartsReplace() {
        EmailCcSettings sent = filled();
        sent.setGlobalCc(new ArrayList<>(List.of("new-office@example.com")));
        sent.setSenders(new LinkedHashMap<>(Map.of("LEARNER_ENROLL", "admissions")));
        sent.getTriggers().get("INVOICE").setCc(new ArrayList<>(List.of("new-accounts@example.com")));
        sent.getTriggers().get("LEARNER_ENROLL").setCc(null);

        EmailCopyAddresses.keepStored(sent, filled());

        assertThat(sent.getGlobalCc()).containsExactly("new-office@example.com");
        assertThat(sent.getSenders()).containsOnly(Map.entry("LEARNER_ENROLL", "admissions"));
        assertThat(sent.getTriggers().get("INVOICE").getCc()).containsExactly("new-accounts@example.com");
        // Each part is decided on its own: this one was not carried.
        assertThat(sent.getTriggers().get("LEARNER_ENROLL").getCc()).containsExactly("admissions@example.com");
    }

    @Test
    @DisplayName("the kinds of message are the ones the request carries")
    void kindsAreTheOnesSent() {
        EmailCcSettings sent = filled();
        EmailCopyAddresses.leaveOut(sent);
        sent.getTriggers().remove("INVOICE");
        sent.getTriggers().put("TEAM_INVITE", trigger(true, null));
        sent.getTriggers().put("MEETING_BOOKING", null);

        EmailCopyAddresses.keepStored(sent, filled());

        assertThat(sent.getTriggers().keySet()).containsExactly("LEARNER_ENROLL", "TEAM_INVITE", "MEETING_BOOKING");
        assertThat(sent.getTriggers().get("LEARNER_ENROLL").getCc()).containsExactly("admissions@example.com");
        // A kind that is not stored has nothing to keep.
        assertThat(sent.getTriggers().get("TEAM_INVITE").getCc()).isNull();
        assertThat(sent.getTriggers().get("MEETING_BOOKING")).isNull();
    }

    @Test
    @DisplayName("a request without kinds keeps the two other parts and stays without kinds")
    void requestWithoutKinds() {
        EmailCcSettings sent = new EmailCcSettings();

        EmailCopyAddresses.keepStored(sent, filled());

        assertThat(sent.getGlobalCc()).containsExactly("office@example.com");
        assertThat(sent.getSenders()).containsOnly(Map.entry("INVOICE", "accounts"));
        assertThat(sent.getTriggers()).isNull();
    }

    @Test
    @DisplayName("nothing is kept when the request has no block or nothing is stored")
    void nothingToKeep() {
        EmailCopyAddresses.keepStored(null, filled());

        EmailCcSettings sent = filled();
        EmailCopyAddresses.leaveOut(sent);
        EmailCopyAddresses.keepStored(sent, null);
        assertThat(sent.getGlobalCc()).isNull();
        assertThat(sent.getSenders()).isNull();
        assertThat(sent.getTriggers().get("LEARNER_ENROLL").getCc()).isNull();

        // A stored block without kinds, or with a kind that holds no list.
        EmailCcSettings storedWithoutKinds = new EmailCcSettings();
        EmailCopyAddresses.keepStored(sent, storedWithoutKinds);
        assertThat(sent.getGlobalCc()).isNull();
        assertThat(sent.getTriggers().get("LEARNER_ENROLL").getCc()).isNull();

        EmailCcSettings storedKindWithoutList = new EmailCcSettings();
        storedKindWithoutList.setTriggers(new LinkedHashMap<>(Map.of("LEARNER_ENROLL", trigger(true, null))));
        EmailCopyAddresses.keepStored(sent, storedKindWithoutList);
        assertThat(sent.getTriggers().get("LEARNER_ENROLL").getCc()).isNull();
    }

    @Test
    @DisplayName("a block that was left out and then kept is the stored block again")
    void leftOutThenKeptIsTheStoredBlock() throws Exception {
        EmailCcSettings sent = filled();
        EmailCopyAddresses.leaveOut(sent);
        assertThat(mapper.writeValueAsString(sent)).isNotEqualTo(mapper.writeValueAsString(filled()));

        EmailCopyAddresses.keepStored(sent, filled());

        assertThat(mapper.writeValueAsString(sent)).isEqualTo(mapper.writeValueAsString(filled()));
    }
}
