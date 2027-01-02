package vacademy.io.notification_service.features.announcements.service;

import vacademy.io.notification_service.features.send.dto.EmailCcSettings;

/**
 * The addresses in an institute's e-mail copy block ({@code settings.emailCc}): the list copied
 * on every message ({@code global_cc}), the list of each kind of message
 * ({@code triggers.<kind>.cc}) and the sender picked for each kind ({@code senders}). The
 * switches and the copy type of the block are not addresses and are never touched here.
 */
public final class EmailCopyAddresses {

    private EmailCopyAddresses() {
    }

    /** Leaves the three address parts of the block unfilled; every other part stays as it is. */
    public static void leaveOut(EmailCcSettings block) {
        if (block == null) {
            return;
        }
        block.setGlobalCc(null);
        block.setSenders(null);
        if (block.getTriggers() != null) {
            for (EmailCcSettings.TriggerCc trigger : block.getTriggers().values()) {
                if (trigger != null) {
                    trigger.setCc(null);
                }
            }
        }
    }

    /**
     * For a block that is about to be saved: each address part that {@code sent} does not carry
     * (null) is taken from {@code stored}. A part that is sent, an empty list or map as well,
     * stays as it was sent, and so does a kind of message that {@code stored} does not have.
     */
    public static void keepStored(EmailCcSettings sent, EmailCcSettings stored) {
        if (sent == null || stored == null) {
            return;
        }
        if (sent.getGlobalCc() == null) {
            sent.setGlobalCc(stored.getGlobalCc());
        }
        if (sent.getSenders() == null) {
            sent.setSenders(stored.getSenders());
        }
        if (sent.getTriggers() == null || stored.getTriggers() == null) {
            return;
        }
        sent.getTriggers().forEach((kind, trigger) -> {
            EmailCcSettings.TriggerCc kept = stored.getTriggers().get(kind);
            if (trigger != null && trigger.getCc() == null && kept != null) {
                trigger.setCc(kept.getCc());
            }
        });
    }
}
