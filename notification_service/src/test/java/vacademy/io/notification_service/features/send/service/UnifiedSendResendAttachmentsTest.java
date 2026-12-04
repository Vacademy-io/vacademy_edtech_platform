package vacademy.io.notification_service.features.send.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.notification_log.service.NotificationLogAttachmentStore.StoredAttachments;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A resend from the student timeline names the original email's log row, and its files go out
 * again. /v1/send is open, so the files may only go back to the address that already received
 * them, in the same institute: anything else would let a log id mail someone's invoice elsewhere.
 */
class UnifiedSendResendAttachmentsTest {

    private static final Map<String, byte[]> FILES = Map.of("invoice.pdf", new byte[] { 1, 2, 3 });
    private static final StoredAttachments STORED =
            new StoredAttachments("Learner@Example.com", "inst-1", FILES);

    @Test
    @DisplayName("the original recipient gets the files again, whatever the case of the address")
    void originalRecipientGetsFiles() {
        assertThat(UnifiedSendService.resentAttachmentsFor(STORED, " learner@example.com", "inst-1"))
                .containsKey("invoice.pdf");
    }

    @Test
    @DisplayName("a different address gets no files")
    void otherAddressGetsNothing() {
        assertThat(UnifiedSendService.resentAttachmentsFor(STORED, "someone@else.com", "inst-1")).isEmpty();
    }

    @Test
    @DisplayName("another institute gets no files")
    void otherInstituteGetsNothing() {
        assertThat(UnifiedSendService.resentAttachmentsFor(STORED, "learner@example.com", "inst-2")).isEmpty();
    }

    @Test
    @DisplayName("nothing kept, or no such row, sends without attachments")
    void nothingKept() {
        assertThat(UnifiedSendService.resentAttachmentsFor(null, "learner@example.com", "inst-1")).isEmpty();
        assertThat(UnifiedSendService.resentAttachmentsFor(
                new StoredAttachments("learner@example.com", "inst-1", Map.of()), "learner@example.com", "inst-1"))
                .isEmpty();
    }
}
